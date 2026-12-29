package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.places.placeKey
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.DiscoverySearchIndex
import cn.anitabi.navigator.ui.navigation.rememberNow
import cn.anitabi.navigator.ui.settings.isLocationSwitchedOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Use the existing fix without requesting permission or changing the discovery map's filters. */
@Composable
internal fun RecordPage(book: Book, journal: Journal, page: Page.Record) {
    val context = LocalContext.current
    fun locationEnabled() = AndroidLocationProvider.hasLocationPermission(context) && isLocationSwitchedOn(context)
    var enabled by remember(LocalWindowInfo.current.isWindowFocused) { mutableStateOf(locationEnabled()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = locationEnabled() }
    val home by book.discovery.state.collectAsStateWithLifecycle()
    val here = home.location?.let { home.nearbyAnchor ?: it }?.takeIf { enabled && !home.isLocationStale }
    val now = rememberNow()
    val days = remember(journal.journeys, now.epochSecond / 60) { journal.today(now) }
    val today = remember(days) { scheduledShots(days) }
    val favorites = remember(journal.favorites) { journal.favorites.map { it.scene } }
    val favoriteIds = remember(favorites) { favorites.mapTo(hashSetOf()) { it.id } }
    val retakes = remember(journal.visits) { journal.visits.retakeIds() }
    var selected by rememberSaveable { mutableStateOf<ShotSource?>(null) }
    val source = if (selected == ShotSource.NEARBY && here == null) ShotSource.FAVORITES
        else selected ?: shotSource(days, here)
    var query by rememberSaveable { mutableStateOf("") }
    val search = query.trim()
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    val downloads by book.app.offlineLibrary.checks.collectAsStateWithLifecycle()
    val index by book.discovery.pickIndex.collectAsStateWithLifecycle()
    val snapshot = home.data.snapshot
    var results by remember(source, search) { mutableStateOf<List<ShotChoice>?>(null) }
    LaunchedEffect(source, search, today, favorites, downloads, snapshot, index, here) {
        if (search.isBlank() && source != ShotSource.NEARBY) {
            results = if (source == ShotSource.TODAY) today else favorites.map { ShotChoice(it) }
            return@LaunchedEffect
        }
        if (search.isNotBlank()) {
            book.discovery.preparePickSearch()
            delay(120)
        }
        results = withContext(Dispatchers.Default) {
            val local = favorites + downloads.flatMap { it.bundle.scenes }
            if (search.isNotBlank()) {
                searchShots(search, if (source == ShotSource.TODAY) today else emptyList(),
                    local + today.map { it.scene }, snapshot, index) { coroutineContext.ensureActive() }
            } else {
                nearbyChoices(local.asSequence(), requireNotNull(here), favoriteIds, snapshot) {
                    coroutineContext.ensureActive()
                }
            }
        }
    }
    // Async rows must exist before LazyColumn restores a scroll position below its header.
    val belowHeader by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    if (results == null && belowHeader) {
        Notice("正在查找镜头…")
        return
    }
    val rows = results.orEmpty()
    fun choose(row: ShotChoice) {
        if (book.active !== page) return
        focus.clearFocus()
        val day = book.store.state.value.recordingDay(row.scene, row.dayId)?.id
        val note = page.attachTo
        if (note == null) {
            selected = source
            book.open(Page.Camera(row.scene, day))
        } else {
            note.site = row.scene
            note.day = day
            book.back()
        }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("journal_list"), state = list, contentPadding = PaddingValues(bottom = Space.xl)) {
        item("picker_controls") {
            ShotTabs(source) {
                enabled = locationEnabled()
                selected = it
                query = ""
                focus.clearFocus()
            }
            PaperField("搜索全部镜头", query, { query = it }, "作品、地点或时间码")
            when {
                search.isNotBlank() -> TextAction("清除搜索", { query = ""; focus.clearFocus() })
                source == ShotSource.FAVORITES && here == null -> Notice("暂无有效定位，先看收藏。也可以搜索其他镜头。")
                source == ShotSource.NEARBY && rows.isNotEmpty() -> Notice("附近机位 · 已收藏的排在前面")
            }
            if (rows.isEmpty()) Notice(when {
                results == null -> "正在查找镜头…"
                search.isNotBlank() -> "没有找到相关镜头，试试其他作品名或地点。"
                source == ShotSource.TODAY -> "今天还没有安排镜头。可以看看附近和收藏。"
                source == ShotSource.NEARBY -> "附近没有找到机位，可以切换到收藏或搜索。"
                else -> "还没有收藏镜头，可以先搜索作品或地点。"
            })
        }
        items(rows, key = { "${it.dayId}/${it.scene.id}" }) { row ->
            SceneRow(row.scene, { choose(row) }, detail = listOfNotNull(
                row.status,
                row.schedule?.let { "${it.trip.title} · 第 ${it.number} 天 · ${it.day.date}" },
                "待补拍".takeIf { row.scene.id in retakes },
                "已收藏".takeIf { row.scene.id in favoriteIds && source != ShotSource.FAVORITES },
                row.meters?.let { CommonCopy.straightDistance(it) },
            ).joinToString(" · ").takeIf(String::isNotBlank))
        }
        if (page.attachTo == null) item("map_pick") {
            OutlineButton("从地图选地点", { book.open(Page.Pick(recording = true)) }, Modifier.fillMaxWidth())
        }
    }
}

/** Search across the full local catalogue even without a fix, network or favourites.
 * Only rows explicitly identified as a stop in Today's tab carry its occurrence. */
internal fun searchShots(
    query: String, today: List<ShotChoice>, local: List<Scene>, snapshot: DiscoverySnapshot?,
    index: DiscoverySearchIndex?, check: () -> Unit = {},
): List<ShotChoice> {
    val term = placeKey(query)
    val ids = index?.pickIds(query, check).orEmpty()
    val time = query.takeIf { ':' in it }
    fun matches(site: Scene): Boolean = site.id in ids ||
        term.isNotBlank() && (term in placeKey(site.name) || term in placeKey(site.workName.orEmpty())) ||
        site.badge?.contains(query, ignoreCase = true) == true
    val scheduled = today.filter { matches(it.scene) }
    val seen = scheduled.mapTo(hashSetOf()) { it.scene.id }
    return buildList {
        addAll(scheduled)
        local.forEach { if (matches(it) && seen.add(it.id)) add(ShotChoice(it)) }
        val works = snapshot?.subjects.orEmpty().associateBy { it.id }
        snapshot?.points?.forEach { point ->
            check()
            val byTime = time != null && point.timecodeSeconds?.let { time in CommonCopy.timecode(it.toInt()) } == true
            if (index != null && point.id !in ids && !byTime) return@forEach
            val site = point.asScene(works[point.subjectId])
            if ((byTime || matches(site)) && seen.add(site.id)) add(ShotChoice(site))
        }
    }
}

@Composable
private fun ShotTabs(source: ShotSource, select: (ShotSource) -> Unit) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth().selectableGroup().clip(Shapes.card).background(c.surfaceMuted).padding(Space.xs)) {
        ShotSource.entries.forEach { tab ->
            val current = tab == source
            val ink = if (current) c.onInk else c.inkMuted
            val icon = when (tab) {
                ShotSource.TODAY -> Icons.Rounded.DateRange
                ShotSource.NEARBY -> Icons.Rounded.MyLocation
                ShotSource.FAVORITES -> Icons.Rounded.Favorite
            }
            Column(Modifier.weight(1f).heightIn(min = 48.dp).clip(Shapes.row)
                .then(if (current) Modifier.background(c.ink) else Modifier)
                .selectable(current, role = Role.Tab, onClick = { select(tab) })
                .padding(vertical = Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, Modifier.size(20.dp), tint = ink)
                Text(tab.label, style = MaterialTheme.typography.bodyMedium, color = ink, textAlign = TextAlign.Center)
            }
        }
    }
}
