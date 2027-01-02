package cn.anitabi.navigator.ui.journal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.journal.FrameFile
import cn.anitabi.navigator.data.journal.BackupCheck
import cn.anitabi.navigator.data.journal.Incoming
import cn.anitabi.navigator.data.journal.Item
import cn.anitabi.navigator.data.journal.Transfer
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.JournalDay
import cn.anitabi.navigator.data.journal.JournalStore
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.Visit
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.data.journal.continuation
import cn.anitabi.navigator.data.journal.returnElapsed
import cn.anitabi.navigator.data.journal.newId
import java.time.Instant
import cn.anitabi.navigator.data.journal.resolveScenes
import cn.anitabi.navigator.data.journal.sceneOf
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.search.SearchViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class Placement { START, STOP, STATION }
internal enum class EditorExit { BACK, CLOSE }

internal sealed class Page(val label: String) {
    val key = newId()
    class Home : Page("手帳")
    class Plans : Page("安排行程")
    class Suggest(val original: JournalDay?, initial: cn.anitabi.navigator.data.journal.OutingRequest) : Page("智能推荐") {
        var request by mutableStateOf(initial)
        var preview by mutableStateOf<cn.anitabi.navigator.data.journal.Suggestion?>(null)
        var checked by mutableStateOf<TourPlan?>(null)
        var busy by mutableStateOf(false)
        var feedback by mutableStateOf<String?>(null)
    }
    class Record(val attachTo: Note? = null) : Page(if (attachTo == null) "对照拍摄" else "关联镜头")
    sealed class Editor(label: String) : Page(label) {
        val attachment = PendingPhoto()
        var changed = false
        var exit by mutableStateOf<EditorExit?>(null)

        fun intercept(request: EditorExit): Boolean {
            if (attachment.busy) return true
            if (!changed && attachment.file == null && !(this is Note && site != null)) return false
            exit = request
            return true
        }
    }
    class Note(val noteId: String? = null) : Editor("记一笔") {
        var site by mutableStateOf<Scene?>(null)
        var day by mutableStateOf<String?>(null)
    }
    class ReadNote(val noteId: String) : Page("手记详情")
    class Album(val work: Long? = null) : Page("巡礼相册") {
        val attachment = PendingPhoto()
    }
    class Footprints : Page("巡礼足迹")
    class Favorites(val dayId: String? = null, val recording: Boolean = false, val browsing: Boolean = false) : Page("收藏的地点") {
        var ids by mutableStateOf(emptyList<String>())
    }
    class NewTrip(val sites: List<Scene>, val fromDraft: Boolean = false) : Page("新建行程")
    class Repeat(val plan: TourPlan) : Page("重走全程")
    class Trip(val id: String, val choosingFor: Day? = null) : Page(if (choosingFor == null) "按天安排" else "选择日期")
    class Day(initialDay: String, batch: List<Scene> = emptyList()) : Page("当天安排") {
        var id by mutableStateOf(initialDay)
        var remaining by mutableStateOf(batch.distinctBy { it.id })
        var chosenIds by mutableStateOf(emptySet<String>())
        var distributing by mutableStateOf(remaining.isNotEmpty())
        fun startPicking(sites: List<Scene>) {
            remaining = sites
            chosenIds = emptySet()
            distributing = true
        }
    }
    class Pick(val dayId: String? = null, val recording: Boolean = false) : Page("从地图选地点") {
        var chosen by mutableStateOf(emptyList<Scene>())
        var camera: DiscoveryCameraPosition? = null
    }
    class Overlap(val scenes: List<Scene>, val dayId: String) : Page("选择机位")
    class DaySetup(val id: String) : Page("出发和返程")
    class Add(val scenes: List<Scene>, val offerDraft: Boolean = false, val fromDraft: Boolean = false) :
        Page(if (fromDraft) "选点草稿" else "加入行程")
    class Pin(val day: String, val role: Placement) : Page(when (role) {
        Placement.START -> "选择出发地"
        Placement.STATION -> "选择返程车站"
        Placement.STOP -> "添加自选地点"
    })
    class Stop(val day: String, val id: String) : Page("调整停靠")
    class ManageStops(val dayId: String) : Page("多选地点") {
        val newDayId = newId()
        var ids by mutableStateOf(emptySet<String>())
        var choosingDate by mutableStateOf(false)
        var target by mutableStateOf<String?>(null)
    }
    class History(val work: Long? = null) : Page("全部记录")
    class View(site: Scene, val day: String? = null, val route: NavigationFrames? = null) : Page("镜头详情") {
        var site by mutableStateOf(site)
    }
    class Write(val site: Scene, val day: String?, val visit: Visit? = null, val route: NavigationFrames? = null) : Editor("记录这次巡礼")
    class Camera(val site: Scene, val day: String?, val route: NavigationFrames? = null) : Page("对照拍摄") {
        val capture = CaptureDraft()
        var selected by mutableStateOf(site)
        var busy by mutableStateOf(false)
        var leaving by mutableStateOf(false)
    }
    class Review(val visitId: String) : Page("巡礼回顾")
    class Photo(val file: FrameFile, val name: String) : Page(name)
    class Offline(val sites: List<Scene> = emptyList(), val title: String = "我的巡礼") : Page("离线地图与资料")
    class Files : Page("私人分享与备份") {
        var check by mutableStateOf<BackupCheck?>(null)
        var busy by mutableStateOf(false)
        var message by mutableStateOf<String?>(null)
    }
    class Share(val journeyId: String) : Page("同行副本") {
        var choices by mutableStateOf(emptySet<Item>())
        var pending by mutableStateOf<Transfer?>(null)
        var busy by mutableStateOf(false)
        var feedback by mutableStateOf<String?>(null)
    }
    class Import(val backup: Boolean) : Page(if (backup) "恢复备份" else "接收同行副本") {
        var staged by mutableStateOf<Incoming?>(null)
        var busy by mutableStateOf(false)
        var message by mutableStateOf<String?>(null)
    }
    class Adjust(val planId: String) : Page("调整余下行程")
}

/** Retains the open sheet and unsaved choices through a screen rotation, without retaining an Activity. */
internal class BookPages : ViewModel() {
    val work get() = viewModelScope
    val library = Page.Home()
    val plans = Page.Plans()
    val favorites = Page.Favorites(browsing = true)
    val roots = listOf(favorites, plans, library)
    var feedback by mutableStateOf<BookFeedback?>(null)
    val stack = mutableStateListOf<Page>()
    var pinning by mutableStateOf(false)
    var pin by mutableStateOf<GeoPoint?>(null)
    var onMap by mutableStateOf<Scene?>(null)
    var offline by mutableStateOf<cn.anitabi.navigator.data.offline.OfflineBundle?>(null)
    var goingForward by mutableStateOf(true)
    var message by mutableStateOf<String?>(null)
    var saving by mutableStateOf<Page?>(null)
    val exporting = mutableStateListOf<String>()

    override fun onCleared() {
        stack.forEach { it.clearAttachment() }
    }
}

internal val LocalBook = staticCompositionLocalOf<Book?> { null }

internal class Book(
    val app: AppContainer,
    val pages: BookPages,
    val scope: CoroutineScope,
    val discovery: DiscoveryViewModel,
    val search: SearchViewModel,
    val openPlanner: suspend (PlannerDraft) -> Boolean,
    private val goHome: () -> Unit,
    val openSaved: (String) -> Unit,
    val openSettings: () -> Unit = {},
    val store: JournalStore = app.journal,
) {
    val active get() = pages.stack.lastOrNull()
    val mapPage get() = pages.stack.lastOrNull { it is Page.Day || it is Page.Pick }
    val inJournal get() = pages.stack.any { it in pages.roots || it is Page.Home || it is Page.Day || it is Page.View ||
        it is Page.Add || it is Page.NewTrip || it is Page.Trip }
    val at get() = discovery.state.value.camera?.center
    val here get() = discovery.state.value.location.takeUnless { discovery.state.value.isLocationStale }

    fun selected(): List<Scene> {
        val state = search.state.value
        val selection = state.combinedPilgrimageData ?: return emptyList()
        val data = discovery.state.value
        val works = data.data.snapshot?.subjects.orEmpty().associateBy { it.id }
        return selection.points.filter { it.id in state.selectedPointIds }.map { point ->
            val scene = data.pointsById[point.id]?.let { it.asScene(works[it.subjectId]) } ?: sceneOf(point, selection.anime)
            scene.copy(point = scene.point.copy(coordinate = point.coordinate))
        }
    }

    fun resolve(plan: TourPlan, points: List<PilgrimagePoint> = plan.orderedPoints): List<Scene> {
        val saved = plan.schedule?.dayId?.let(store.state.value::day)?.allSites.orEmpty().associateBy { it.id }
        return discovery.state.value.data.snapshot.resolveScenes(points.map { saved[it.id] ?: sceneOf(it, plan.anime) })
    }

    fun open(page: Page) {
        pages.feedback = null
        if (page is Page.Pin) pages.pin = null
        if (page is Page.Day) {
            val pending = store.state.value.journey(page.id)?.pending.orEmpty()
            page.remaining = (pending + page.remaining).distinctBy { it.id }
        }
        pages.message = null
        pages.goingForward = true
        pages.stack.add(page)
    }

    fun back() {
        if ((active as? Page.Editor)?.intercept(EditorExit.BACK) == true) return
        popPage()
    }

    private fun popPage() {
        pages.feedback = null
        pages.message = null
        val reschedule = active as? Page.ManageStops
        if (reschedule?.choosingDate == true) {
            reschedule.choosingDate = false
            reschedule.target = null
            return
        }
        pages.goingForward = false
        if (pages.stack.isEmpty()) return
        val leaving = pages.stack.removeAt(pages.stack.lastIndex)
        discard(leaving)
    }

    /** Only a completed assignment consumes the temporary picker. Back from the form keeps its checks. */
    fun finishSelection() {
        if (active is Page.Add) {
            back()
            if (active is Page.Pick || (active as? Page.Favorites)?.browsing == false) back()
        }
    }

    private fun discard(page: Page) {
        page.clearAttachment()
        if (page is Page.Import) {
            val data = page.staged ?: return
            page.staged = null
            pages.work.launch(kotlinx.coroutines.Dispatchers.IO) { data.discard() }
        }
    }

    fun close() {
        // Closing from the scene picker must also protect the note below it.
        val editor = pages.stack.filterIsInstance<Page.Editor>().lastOrNull()
        if (editor?.intercept(EditorExit.CLOSE) == true) {
            while (active !== editor) popPage()
            return
        }
        closePages()
    }

    fun discardEdits(page: Page.Editor) {
        if (active !== page || page.attachment.busy) return
        val request = page.exit ?: return
        page.exit = null
        if (request == EditorExit.CLOSE) closePages() else popPage()
    }

    private fun closePages() {
        pages.feedback = null
        pages.message = null
        pages.stack.forEach(::discard)
        pages.stack.clear()
        pages.pinning = false
    }

    fun switchTo(target: Page?) {
        if (active === target) return
        close()
        if (active == null && target != null) open(target)
    }

    fun recordSaved(entry: Visit? = null, message: String = "已存入手帳", closeBook: Boolean = false) {
        if (closeBook) closePages() else popPage()
        if (entry != null) {
            pages.feedback = BookFeedback(message, if (entry.photo == null) "查看记录" else "查看照片") { open(Page.Review(entry.id)) }
        } else if (active !== pages.library) {
            pages.feedback = BookFeedback("已存入手帳", "看手帳") {
                goHome()
                switchTo(pages.library)
            }
        }
    }

    fun edit(change: (Journal) -> Journal) = store.change(change)

    fun addToDay(dayId: String, scenes: List<Scene>, after: () -> Unit) {
        if (store.state.value.day(dayId)?.isPast(Instant.now()) == true) {
            pages.message = "这一天已过，请选择今天或以后的日期。"
            return
        }
        if (dayIsGuided(dayId)) {
            pages.message = "正在导航，请在导航中调整这一天"
            return
        }
        val usingDraft = (active as? Page.Day)?.distributing == true
        var added: DayAddition? = null
        commit({ current ->
            if (dayIsGuided(dayId)) return@commit current
            val (updated, change) = current.assignScenes(dayId, scenes, Instant.now(), usingDraft)
            added = change
            updated
        }) {
            val change = added
            if (change == null) {
                pages.message = "没有新增镜头，请查看当天安排"
            } else {
                val draft = if (usingDraft) consumeDraft(change.added.map { it.scene }) else null
                refreshPending(dayId)
                after()
                offerUndo(change, draft)
            }
        }
    }

    fun queue(dayId: String, scenes: List<Scene>, after: () -> Unit) {
        commit({ current -> current.save(requireNotNull(current.journey(dayId)).queue(scenes)) }, after)
    }

    fun commit(edit: (Journal) -> Journal, then: () -> Unit = ::back) {
        val origin = active ?: return
        if (pages.saving === origin) return
        pages.saving = origin
        pages.work.launch {
            try {
                if (store.update(edit) && active === origin) then()
            } finally {
                if (pages.saving === origin) pages.saving = null
            }
        }
    }

    fun plan(day: JournalDay, title: String) {
        val now = Instant.now()
        if (day.returnElapsed(now) || day.finished == 0 && day.isPast(now)) {
            if (active !is Page.Day) openDay(day.id)
            open(Page.DaySetup(day.id))
            pages.message = if (day.returnElapsed(now)) "最晚回站时间已过，请调整或取消返程限制。" else "日期已过，请重新选择巡礼日期。"
            return
        }
        val original = active
        scope.launch {
            val result = runCatching { openPlanner(day.continuation(now).draft(title, now)) }.getOrDefault(false)
            if (result) close() else if (active === original) pages.message = "未能打开路线，请核对当天地点和出发时间。"
        }
    }

    fun openDay(day: String) {
        goHome()
        open(Page.Day(day))
    }

    fun openBundle(bundle: cn.anitabi.navigator.data.offline.OfflineBundle) {
        close()
        goHome()
        pages.onMap = null
        pages.offline = bundle
        discovery.openHome()
        discovery.showAt(bundle.area.center)
    }

    fun pickOnMap() {
        goHome()
        pages.message = null
        pages.pinning = true
    }

    fun showOnMap(scene: Scene) {
        close()
        goHome()
        pages.offline = null
        pages.onMap = scene
        discovery.openHome()
        discovery.showAt(scene.point.coordinate)
    }
}
