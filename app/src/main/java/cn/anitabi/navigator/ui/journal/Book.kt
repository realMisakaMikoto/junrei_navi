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
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.journal.FrameFile
import cn.anitabi.navigator.data.journal.BackupCheck
import cn.anitabi.navigator.data.journal.Incoming
import cn.anitabi.navigator.data.journal.Item
import cn.anitabi.navigator.data.journal.Transfer
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.JournalDay
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.Visit
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.data.journal.newId
import cn.anitabi.navigator.data.journal.resolveScenes
import cn.anitabi.navigator.data.journal.sceneOf
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.search.SearchViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class Placement { START, STOP, STATION }

internal sealed class Page(val label: String) {
    val key = newId()
    class Home : Page("我的巡礼手帳")
    class Favorites : Page("收藏和愿望清单")
    class NewTrip(val sites: List<Scene>) : Page("安排巡礼")
    class Trip(val id: String) : Page("多日行程")
    class Day(val id: String) : Page("当天安排")
    class DaySetup(val id: String) : Page("出发和返程")
    class Add(val scenes: List<Scene>) : Page("加入哪一天")
    class Pin(val day: String, val role: Placement) : Page(when (role) {
        Placement.START -> "选择出发地"
        Placement.STATION -> "选择返程车站"
        Placement.STOP -> "添加自选地点"
    })
    class Stop(val day: String, val id: String) : Page("调整停靠")
    class History(val work: Long? = null) : Page("巡礼记录")
    class View(val site: Scene, val day: String? = null) : Page("镜头手帳")
    class Write(val site: Scene, val day: String?, val visit: Visit? = null) : Page("记录这次巡礼")
    class Camera(val site: Scene, val day: String?) : Page("对照拍摄") {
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
    val stack = mutableStateListOf<Page>()
    var pinning by mutableStateOf(false)
    var pin by mutableStateOf<GeoPoint?>(null)
    var onMap by mutableStateOf<Scene?>(null)
    var goingForward by mutableStateOf(true)
    var message by mutableStateOf<String?>(null)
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
) {
    val store get() = app.journal
    val active get() = pages.stack.lastOrNull()
    val at get() = discovery.state.value.camera?.center
    val here get() = discovery.state.value.location.takeUnless { discovery.state.value.isLocationStale }

    fun selected(): List<Scene> {
        val state = search.state.value
        val selection = state.combinedPilgrimageData ?: return emptyList()
        val data = discovery.state.value
        val works = data.data.snapshot?.subjects.orEmpty().associateBy { it.id }
        return selection.points.filter { it.id in state.selectedPointIds }.map { point ->
            data.pointsById[point.id]?.let { it.asScene(works[it.subjectId]) } ?: sceneOf(point, selection.anime)
        }
    }

    fun resolve(plan: TourPlan): List<Scene> = discovery.state.value.data.snapshot.resolveScenes(
        plan.orderedPoints.map { point -> store.state.value.day(plan.schedule?.dayId.orEmpty())?.allSites
            ?.find { it.id == point.id } ?: sceneOf(point, plan.anime) },
    )

    fun open(page: Page) {
        if (page is Page.Pin) pages.pin = null
        pages.message = null
        pages.goingForward = true
        pages.stack.add(page)
    }

    fun back() {
        pages.message = null
        pages.goingForward = false
        if (pages.stack.isNotEmpty()) discard(pages.stack.removeAt(pages.stack.lastIndex))
    }

    private fun discard(page: Page) {
        if (page is Page.Import) {
            val data = page.staged ?: return
            page.staged = null
            pages.work.launch(kotlinx.coroutines.Dispatchers.IO) { data.discard() }
        }
    }

    fun close() {
        pages.message = null
        pages.stack.forEach(::discard)
        pages.stack.clear()
        pages.pinning = false
    }

    fun edit(change: (Journal) -> Journal) = store.change(change)

    fun commit(edit: (Journal) -> Journal, then: () -> Unit = ::back) {
        val origin = active
        scope.launch { if (store.update(edit) && active === origin) then() }
    }

    fun plan(day: JournalDay, title: String) {
        val original = active
        scope.launch {
            val result = runCatching { openPlanner(day.draft(title)) }.getOrDefault(false)
            if (result) close() else if (active === original) pages.message = "未能打开路线，请核对当天地点和出发时间。"
        }
    }

    fun pickOnMap() {
        goHome()
        discovery.openHome()
        pages.pinning = true
    }

    fun showOnMap(scene: Scene) {
        close()
        goHome()
        pages.onMap = scene
        discovery.openHome()
        discovery.showAt(scene.point.coordinate)
    }
}
