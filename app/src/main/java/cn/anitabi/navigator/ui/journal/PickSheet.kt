package cn.anitabi.navigator.ui.journal

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.places.placeKey
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMap
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPoint
import cn.anitabi.navigator.ui.discovery.subjectColor
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.home.OpenForTyping
import cn.anitabi.navigator.ui.home.homeMapPadding
import cn.anitabi.navigator.ui.home.isKeyboardUp
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A temporary map selection. Home's filters, camera, visible IDs and planner selection stay untouched. */
@Composable
internal fun PickSheet(
    book: Book, journal: Journal, page: Page.Pick, ui: HomeUi, wide: Boolean,
    mapContent: (@Composable (Modifier) -> Unit)?, error: String?,
) {
    val d = ui.discovery
    val downloads by book.app.offlineLibrary.checks.collectAsStateWithLifecycle()
    val extra = remember(downloads, d.pointsById) {
        downloads.flatMap { it.bundle.scenes }.filterNot { it.id in d.pointsById }.associateBy { it.id }
    }
    val points = remember(d.mapPoints, extra) {
        if (extra.isEmpty()) d.mapPoints else d.mapPoints + extra.values.map { site ->
            val work = site.work?.subjectId ?: -1L
            DiscoveryMapPoint(site.id, work, site.point.coordinate, site.name, subjectColor(site.color, work),
                site.point.imageUrl, site.work?.imageUrl, site.workName)
        }
    }
    val works = remember(d.data.snapshot?.subjects) { d.data.snapshot?.subjects.orEmpty().associateBy { it.id } }
    val day = page.dayId?.let(journal::day)
    val start = remember(page.key) {
        val nearby = day?.let { journal.journey(it.id)?.pickCenter(it) }
        page.camera ?: nearby?.let { DiscoveryCameraPosition(it, 15f) } ?: d.camera
    }
    val existing = remember(day) { day?.allSites.orEmpty().mapTo(hashSetOf()) { it.id } }
    val chosen = remember(page.chosen) { page.chosen.mapTo(linkedSetOf()) { it.id } }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun finishTyping() {
        keyboard?.hide()
        focus.clearFocus(force = true)
    }
    var detent by rememberSaveable(page.key) { mutableStateOf(PanelDetent.HALF) }
    var query by rememberSaveable(page.key) { mutableStateOf("") }
    var visible by remember { mutableStateOf<Set<String>?>(null) }
    var hits by remember { mutableStateOf(emptyList<String>()) }
    var failed by remember { mutableStateOf(false) }
    var showSelected by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf<DiscoveryCameraCommand?>(null) }
    val search = query.trim()
    val index by book.discovery.pickIndex.collectAsStateWithLifecycle()
    val matches by produceState<List<String>?>(null, search, points, extra, index, d.data.indexAvailable) {
        value = null
        if (search.isEmpty()) return@produceState
        book.discovery.preparePickSearch()
        if (d.data.indexAvailable && index == null) return@produceState
        delay(120)
        value = withContext(Dispatchers.Default) {
            val term = placeKey(search)
            val ids = index?.pickIds(search) { coroutineContext.ensureActive() }.orEmpty()
            points.mapNotNull { point ->
                if (point.id in ids || point.id in extra && term.isNotEmpty() &&
                    (term in placeKey(point.title) || term in placeKey(point.subjectTitle.orEmpty()))) point.id else null
            }
        }
    }
    val results = remember(showSelected, chosen, hits, search, matches, visible, points) {
        when {
            showSelected -> chosen.toList()
            hits.isNotEmpty() -> hits
            search.isNotBlank() -> matches.orEmpty()
            visible != null -> visible.orEmpty().toList()
            else -> points.take(50).map { it.id }
        }
    }
    fun highlight(ids: List<String>) {
        finishTyping()
        showSelected = false
        hits = ids
        detent = PanelDetent.HALF
    }
    fun lookup(id: String): Scene? = extra[id] ?: d.pointsById[id]?.let { it.asScene(works[it.subjectId]) }
    val selected = page.chosen.map { site ->
        val point = d.pointsById[site.id]
        if (point == null) site else site.withDetails(point, works[point.subjectId])
    }
    val typing = !wide && isKeyboardUp()
    OpenForTyping(isTyping = typing, onDetent = { detent = it })
    SheetScaffold(
        detent = detent, onDetentChange = { detent = it }, mediumRatio = .59f, wide = wide, layerKey = page.key,
        modifier = Modifier.testTag("journal_picker"), leastBody = if (isLargeText()) 276.dp else 216.dp,
        background = { insets ->
            val density = LocalDensity.current
            val padding = homeMapPadding(insets, WindowInsets.statusBars.getTop(density), density)
            val modifier = Modifier.fillMaxSize().testTag("journal_pick_map")
            if (mapContent != null) mapContent(modifier)
            else if (!failed) DiscoveryMap(
                dataVersion = "pick:${d.mapDataVersion}:${extra.hashCode()}",
                points = points, selectedIds = chosen, focusedPointId = hits.singleOrNull(),
                imagesEnabled = ui.imagesEnabled, darkTheme = ui.darkTheme,
                scenePreviews = ui.scenePreviews, padding = padding,
                creditBottom = insets.liveBottom,
                startCamera = start, cameraCommand = command,
                onCameraCommandApplied = { sequence, _ -> if (command?.sequence == sequence) command = null },
                onVisibleIdsChanged = { visible = it },
                onPointClick = { highlight(listOf(it)) }, onOverlapClick = { highlight(it) },
                onSubjectClick = { id ->
                    val ids = points.filter { it.subjectId == id }.map { it.id }
                    highlight(ids)
                    command = DiscoveryCameraCommand.FitAll(System.nanoTime(), ids.toSet())
                    scope.launch { book.app.discoveryRepository.ensureSubjectDetails(id) }
                },
                onNeedDetails = { id -> scope.launch { book.app.discoveryRepository.ensureSubjectDetails(id) } },
                onCameraChanged = { page.camera = it },
                onManualMove = { command = null; hits = emptyList(); finishTyping() },
                onUnavailable = { failed = true; detent = PanelDetent.EXPANDED }, modifier = modifier,
            )
        },
        header = {
            JournalHeader(when {
                page.recording -> "选择记录地点"
                day != null -> "添加到 ${day.date}"
                else -> page.label
            }, book, modifier = Modifier.formTitleFocus())
        },
        body = {
            error?.let { Notice(it, warning = true) }
            if (failed) NoticeAction("地图暂时不可用，仍可搜索地点", "重试", { failed = false })
            PaperField("搜索地点", query, {
                query = it
                hits = emptyList()
                showSelected = false
            }, "作品、地点或城市")
            // Leave room for a tappable result even with a selection and the keyboard on a short screen.
            if (!typing) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    showSelected -> "已选地点"
                    hits.isNotEmpty() -> "地图选中 · ${hits.size} 个地点"
                    search.isNotEmpty() && matches == null -> "正在搜索…"
                    search.isNotEmpty() && !d.data.snapshot.let { it?.detailsCurrent == true } -> "已匹配 ${results.size} 个镜头 · 资料未齐"
                    search.isNotEmpty() -> "搜索结果 · ${results.size} 个镜头"
                    else -> "点地图或从列表选择"
                }, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = LocalAppColors.current.inkMuted)
                if (showSelected || hits.isNotEmpty() || search.isNotBlank()) {
                    TextAction("显示全部", { showSelected = false; hits = emptyList(); query = "" })
                } else if (chosen.isNotEmpty()) TextAction("已选 ${chosen.size}", { showSelected = true })
            }
            Box(Modifier.weight(1f)) {
                key(hits, search, showSelected) {
                    BookList {
                        if (results.isEmpty() && (search.isEmpty() || matches != null)) item {
                            Notice(if (search.isNotEmpty()) "没有匹配的地点" else "这里没有地点，试试搜索作品或移动地图")
                        }
                        items(results, key = { it }) { id ->
                            val scene = lookup(id) ?: selected.find { it.id == id } ?: return@items
                            val on = id in chosen
                            val ready = hasSettledOn(on)
                            fun toggle() {
                                if (!ready) return
                                finishTyping()
                                page.chosen = if (on) page.chosen.filterNot { it.id == id } else page.chosen + scene
                                if (!on && search.isNotEmpty()) command = DiscoveryCameraCommand.Focus(System.nanoTime(), id)
                                if (page.chosen.isEmpty()) showSelected = false
                            }
                            SceneRow(scene, {
                                finishTyping()
                                book.open(Page.View(scene, page.dayId))
                            }, d.areas?.byId?.get(scene.id), trailing = if (page.recording) null else ({
                                PickAction(on, { toggle() }, Modifier.testTag("journal_pick_$id"), available = id !in existing)
                            }))
                        }
                    }
                }
            }
        },
        footer = if (selected.isEmpty() || typing) null else ({
            PlanButton(if (day != null) "添加 ${selected.size} 个地点到 ${day.date}" else "放入草稿 · ${selected.size} 个地点", {
                if (day != null) book.addToDay(day.id, selected, book::back)
                else book.collectSites(selected)
            }, Modifier.fillMaxWidth().testTag("journal_pick_done"), icon = Icons.AutoMirrored.Rounded.PlaylistAdd)
        }),
    )
}
