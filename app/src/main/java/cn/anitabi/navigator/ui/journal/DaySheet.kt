package cn.anitabi.navigator.ui.journal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMap
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import java.time.LocalDate

internal val DayStop.statusLabel get() = when (status) {
    StopStatus.REACHED -> "已到访"
    StopStatus.SKIPPED -> "已跳过"
    StopStatus.PLANNED -> if (required) "必去" else "可选"
}

/** The home map yields its only map slot. No day coordinates reach the discovery camera or route draft. */
@Composable
internal fun JournalMap(
    book: Book, page: Page, ui: HomeUi, wide: Boolean, mapContent: (@Composable (Modifier) -> Unit)?,
) {
    val journal by book.store.state.collectAsStateWithLifecycle()
    val error by book.store.error.collectAsStateWithLifecycle()
    var detent by rememberSaveable(page.key) { mutableStateOf(PanelDetent.HALF) }
    val dayPage = page as? Page.Day
    val day = dayPage?.let { journal.day(it.id) }
    val trip = dayPage?.let { journal.journey(it.id) }
    val pick = page as? Page.Pick
    fun back() {
        if (dayPage?.distributing == true) dayPage.distributing = false else book.back()
    }
    BackHandler(book.active === page) { back() }
    if (pick != null) {
        PickSheet(book, journal, pick, ui, wide, mapContent, error ?: book.pages.message)
        return
    }
    if (dayPage == null || day == null || trip == null) {
        LaunchedEffect(page) { if (book.active === page) book.back() }
        return
    }
    if (book.pages.pinning) {
        // Only this temporary map moves while the user chooses a hotel, station or starting point.
        val center = book.pages.pin ?: trip.pickCenter(day)
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val bars = WindowInsets.safeDrawing
        val safe = DiscoveryMapPadding(bars.getLeft(density, direction), bars.getTop(density),
            bars.getRight(density, direction), bars.getBottom(density))
        val modifier = Modifier.fillMaxSize().testTag("journal_pin_map")
        if (mapContent != null) mapContent(modifier) else DiscoveryMap(
            dataVersion = "pin", points = emptyList(), selectedIds = emptySet(), focusedPointId = null,
            imagesEnabled = false, darkTheme = ui.darkTheme, padding = safe,
            startCamera = center?.let { DiscoveryCameraPosition(it, 15f) } ?: ui.discovery.camera,
            cameraCommand = null, onCameraChanged = {}, onManualMove = {},
            onVisibleIdsChanged = {}, onPointClick = {}, onOverlapClick = {},
            onPickCoordinate = { book.pages.pin = it; book.pages.pinning = false },
            onUnavailable = {
                book.pages.pinning = false
                book.pages.message = "地图暂时不可用，可以填写经纬度或重试"
            }, modifier = modifier,
        )
        return
    }
    val stops = remember(day.stops) { day.stops.map { it.scene.point } }
    val content = remember(stops) { RouteMapContent(stops) }
    val center = if (stops.isEmpty()) {
        day.start?.point?.coordinate ?: dayPage.remaining.firstOrNull()?.point?.coordinate ?: trip.pickCenter(day)
            ?: ui.discovery.camera?.center
    } else null
    LaunchedEffect(day.id, dayPage.distributing) {
        if (detent == PanelDetent.COLLAPSED || !dayPage.distributing) detent = PanelDetent.HALF
    }
    SheetScaffold(
        detent = detent,
        onDetentChange = { detent = it },
        mediumRatio = .58f, wide = wide, leastBody = if (dayPage.distributing) 196.dp else 104.dp,
        modifier = Modifier.testTag("journal_card"),
        layerKey = dayPage.key,
        background = { insets ->
            val modifier = Modifier.fillMaxSize().testTag("journal_day_map")
            if (mapContent != null) mapContent(modifier) else RouteMap(
                content = content, modifier = modifier, padding = insets.mapPadding, emptyCenter = center,
                stopOverlay = { map ->
                    DayMarkers(map, day.stops) { scenes ->
                        if (book.active === dayPage && dayPage.id == day.id) {
                            book.open(if (scenes.size == 1) Page.View(scenes.first(), day.id) else Page.Overlap(scenes, day.id))
                        }
                    }
                },
            )
        },
        header = {
            JournalHeader(if (dayPage.distributing && !dayIsGuided(day.id)) "分配地点" else trip.title, book,
                dates = if (trip.days.size <= 3) null else ({ book.open(Page.Trip(trip.id, dayPage)) })) { back() }
            DayChooser(dayPage, trip)
        },
        body = {
            (error ?: book.pages.message)?.let { Notice(it, warning = true) }
            if (book.active === page) BookFeedbackRow(book)
            key(day.id, dayPage.distributing) { DayPage(book, journal, dayPage, onMap = true) }
        },
    )
}

@Composable
internal fun DayChooser(page: Page.Day, trip: Journey) {
    val chosen = trip.days.indexOfFirst { it.id == page.id }.coerceAtLeast(0)
    val position = rememberLazyListState(initialFirstVisibleItemIndex = (chosen - 1).coerceAtLeast(0))
    LaunchedEffect(chosen) {
        if (position.layoutInfo.visibleItemsInfo.none { it.index == chosen && it.offset >= 0 &&
                it.offset + it.size <= position.layoutInfo.viewportEndOffset }) {
            position.scrollToItem(chosen)
        }
    }
    val c = LocalAppColors.current
    val large = isLargeText()
    val repeated = remember(trip.days) { trip.days.groupingBy { it.date }.eachCount().filterValues { it > 1 }.keys }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = Space.s)) {
        val count = if (trip.days.size == 2) 2 else 3
        val width = ((maxWidth - Space.s * (count - 1)) / count).coerceAtLeast(if (large) 152.dp else 96.dp)
        LazyRow(Modifier.selectableGroup().testTag("journal_dates"), state = position,
            horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            itemsIndexed(trip.days, key = { _, d -> d.id }) { index, d ->
                val selected = page.id == d.id
                val date = LocalDate.parse(d.date)
                Column(
                    Modifier.width(width).heightIn(min = Size.touch).clip(Shapes.row)
                        .background(if (selected) c.ink else c.surfaceMuted)
                        .selectable(selected, role = Role.Tab) { page.id = d.id }
                        .semantics { contentDescription = "第 ${index + 1} 天，${d.date}，${d.stops.size} 个地点" }
                        .testTag("journal_date_$index").padding(vertical = Space.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("${date.monthValue} 月 ${date.dayOfMonth} 日", color = if (selected) c.onInk else c.ink,
                        style = MaterialTheme.typography.labelLarge)
                    val countLabel = if (d.date in repeated) "第 ${index + 1} 天 · ${d.stops.size} 处" else "${d.stops.size} 个地点"
                    Text(countLabel, color = if (selected) c.onInk else c.inkMuted,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
internal fun DistributePage(book: Book, page: Page.Day, day: JournalDay, trip: Journey, onMap: Boolean) {
    var confirmRemoval by remember(page) { mutableStateOf(false) }
    if (confirmRemoval) InkDialog(
        onDismissRequest = { confirmRemoval = false },
        title = { Text("移除 ${page.remaining.size} 个待安排地点？") },
        text = { Text("已经安排的地点和收藏会保留。") },
        confirmButton = { DialogAction("移除", {
            confirmRemoval = false
            book.commit({ it.save(requireNotNull(it.journey(day.id)).copy(pending = emptyList())) }) {
                page.assigned(page.remaining)
            }
        }, warning = true) },
        dismissButton = { DialogAction("取消", { confirmRemoval = false }) },
    )
    val choices = remember(day.stops, page.remaining) { day.unassigned(page.remaining) }
    val ids = page.chosenIds
    val selection = choices.filter { it.id in ids }
    val all = choices.isNotEmpty() && selection.size == choices.size
    Column {
        if (!onMap) DayChooser(page, trip)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${page.remaining.size} 个待安排", Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall, color = LocalAppColors.current.ink)
            TextAction(if (all) "取消全选" else "全选", { page.chosenIds = if (all) emptySet() else choices.map { it.id }.toSet() },
                enabled = choices.isNotEmpty())
        }
        Box(Modifier.weight(1f)) {
            BookList {
                items(page.remaining, key = { it.id }) { site ->
                    val available = site in choices
                    val selected = available && site.id in ids
                    val ready = hasSettledOn(selected)
                    SceneRow(site, { book.open(Page.View(site, day.id)) }, trailing = {
                        TextAction(when {
                            !available -> "已添加"
                            selected -> "已选"
                            else -> "选取"
                        }, {
                            if (available && ready) page.chosenIds = if (selected) ids - site.id else ids + site.id
                        }, Modifier.testTag("journal_check_${site.id}"), enabled = available)
                    })
                }
                item {
                    TextAction("稍后再分配", { page.distributing = false }, Modifier.fillMaxWidth())
                    TextAction("移除未分配的地点", { confirmRemoval = true }, Modifier.fillMaxWidth())
                }
            }
        }
        val past = day.isPast(java.time.Instant.now())
        InkButton(when {
            past -> "日期已过，请切换到今天或以后"
            selection.isEmpty() -> "请选择要添加的地点"
            else -> "添加 ${selection.size} 个地点到 ${day.date}"
        }, {
            book.addToDay(day.id, selection) { page.assigned(selection) }
        }, Modifier.fillMaxWidth().testTag("journal_assign").padding(vertical = Space.s), enabled = !past && selection.isNotEmpty())
    }
}
