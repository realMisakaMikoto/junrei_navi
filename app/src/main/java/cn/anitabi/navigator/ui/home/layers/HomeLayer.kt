package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.SearchCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.ChipRow
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.InkMenu
import cn.anitabi.navigator.ui.design.InkMenuItem
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.PlainChip
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.WorkChip
import cn.anitabi.navigator.ui.design.pressScale
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.AreaWork
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeDataStatus
import cn.anitabi.navigator.ui.home.OngoingTrip
import cn.anitabi.navigator.ui.home.areaWorks
import cn.anitabi.navigator.ui.home.citiesToVisit
import cn.anitabi.navigator.ui.journal.suggestOuting
import cn.anitabi.navigator.ui.journal.PlanLink
import cn.anitabi.navigator.ui.home.homeDataStatus
import cn.anitabi.navigator.ui.home.homeNearby
import cn.anitabi.navigator.ui.home.ongoingStatus
import cn.anitabi.navigator.ui.home.recentWorks
import cn.anitabi.navigator.ui.home.workLine
import cn.anitabi.navigator.ui.trips.NextTripRow
import cn.anitabi.navigator.ui.trips.nextTrip
import java.time.Instant

internal fun homeLayer(ctx: LayerContext) = LayerSlots(
    header = { HomeHeader(ctx.actions) },
    body = { HomeBody(ctx) },
)

@Composable
internal fun HomeHeader(actions: HomeActions, discover: (() -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val measured = rememberTextMeasurer().measure(HomeCopy.SEARCH_HINT, MaterialTheme.typography.bodyLarge, softWrap = false)
            val room = maxWidth - Space.l * 2 - Space.s - 20.dp
            val full = with(LocalDensity.current) { measured.size.width.toDp() } <= room
            SearchCapsule(if (full) HomeCopy.SEARCH_HINT else "搜索", actions.onOpenSearch,
                Modifier.fillMaxWidth().testTag(TestTags.HOME_SEARCH), description = HomeCopy.SEARCH_HINT)
        }
        if (discover != null) {
            Spacer(Modifier.width(Space.xs))
            TextAction("发现", discover, Modifier.testTag("home_discover"))
        }
        Spacer(Modifier.width(Space.xs))
        Box {
            IconAction(Icons.Rounded.MoreHoriz, CommonCopy.MORE, { menu = true }, Modifier.testTag(TestTags.HOME_MENU))
            InkMenu(expanded = menu, onDismissRequest = { menu = false }) {
                InkMenuItem(HomeCopy.MENU_TRIPS, { menu = false; actions.onOpenTrips() }, icon = Icons.Rounded.Route)
                InkMenuItem(HomeCopy.MENU_SETTINGS, { menu = false; actions.onSettings() }, icon = Icons.Rounded.Settings)
            }
        }
    }
}

/** Tappable search field look-alike; the real field lives in the search layer. */
@Composable
internal fun SearchCapsule(hint: String, onClick: () -> Unit, modifier: Modifier = Modifier, description: String = hint) {
    val c = LocalAppColors.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(interaction, pressedScale = 0.985f)
            .heightIn(min = Size.searchCapsule)
            .clip(Shapes.pill)
            .background(c.surfaceMuted)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = c.inkMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Space.s))
        val label = if (hint != description) Modifier.clearAndSetSemantics { contentDescription = description } else Modifier
        Text(hint, label.padding(vertical = Space.xs), style = MaterialTheme.typography.bodyLarge, color = c.inkMuted)
    }
}

@Composable
private fun HomeBody(ctx: LayerContext) {
    val d = ctx.discovery
    val actions = ctx.actions
    val area = remember(d.areaIds, d.pointsById, ctx.subjects) { areaWorks(d.areaIds, d.pointsById, ctx.subjects) }
    val recent = remember(d.recentSubjectIds, ctx.subjects) { recentWorks(d.recentSubjectIds, ctx.subjects) }
    val book = cn.anitabi.navigator.ui.journal.LocalBook.current
    val cities = remember(d.data.snapshot?.subjects, d.areas) {
        d.areas?.cities?.take(cn.anitabi.navigator.ui.home.HOME_CITY_LIMIT)
            ?.map { cn.anitabi.navigator.ui.home.HomeCity(it.name, it.workCount, it.pointIds) }
            ?: citiesToVisit(d.data.snapshot?.subjects.orEmpty())
    }
    val nearby = homeNearby(d)
    val photos = remember(d.areaIds, d.pointsById, nearby, book != null, ctx.ui.scenePreviews) {
        if (book != null && ctx.ui.scenePreviews) areaPhotos(d, nearby) else emptyList()
    }
    val next = remember(ctx.ui.saved.trips) { nextTrip(ctx.ui.saved.trips, Instant.now()) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        ctx.ui.ongoing?.let { trip -> item(key = "ongoing") { OngoingRow(trip, actions.onResumeNavigation, rowMotion()) } }
        if (ctx.ui.ongoing == null && next != null) item(key = "next") {
            NextTripRow(next, { actions.onSavedTrip(next.tour.storedTour.id) }, rowMotion())
        }
        dataStatus(homeDataStatus(d.data), actions.onRefresh)
        if (photos.isNotEmpty()) item(key = "area-photos") {
            PhotoStrip(photos, ctx.subjects, actions.onPoint, rowMotion())
        }
        if (book != null && ctx.ui.ongoing == null) item(key = "suggest") {
            PlanLink("智能推荐", "按作品、地点和时间安排巡礼", Icons.Rounded.AutoAwesome,
                { book.suggestOuting() }, rowMotion().testTag("home_suggest"), featured = true)
        }
        areaSection(area, actions.onSubject)
        if (nearby != null) nearbySection(ctx, nearby)
        if (recent.isNotEmpty()) {
            item(key = "recent-title") { SectionTitle(HomeCopy.RECENT, rowMotion()) }
            items(recent, key = { "recent:" + it.id }) { subject ->
                WorkRow(subject, workLine(subject, subject.id in d.data.snapshot?.currentSubjectIds.orEmpty()), rowMotion()) { actions.onSubject(subject.id) }
            }
        }
        // A city is a place to take the map to, so there is none to offer while the map is not there.
        if (cities.isNotEmpty() && !d.listMode) {
            item(key = "cities-title") { SectionTitle(HomeCopy.CITIES, rowMotion()) }
            item(key = "cities") {
                ChipRow(rowMotion()) { cities.forEach { city -> PlainChip(city.name, { actions.onCity(city.toDiscoveryCity()) }, count = city.workCount) } }
            }
        }
        item(key = "trips") {
            ListRow(
                title = HomeCopy.TRIPS,
                onClick = actions.onOpenTrips,
                subtitle = ctx.ui.saved.trips.takeIf { it.isNotEmpty() }?.let { CommonCopy.trips(it.size) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LocalAppColors.current.inkFaint) },
                modifier = rowMotion().padding(top = Space.m).testTag(TestTags.HOME_TRIPS),
            )
        }
    }
}

/** The works in view, those with the most places first. */
private fun LazyListScope.areaSection(works: List<AreaWork>, onSubject: (Long) -> Unit) {
    if (works.isEmpty()) return
    item(key = "area-title") { SectionTitle(HomeCopy.AREA, rowMotion()) }
    item(key = "area") {
        // With another work in front it is another area, and a row left at its end would hide that work.
        key(works.first().subject.id) {
            ChipRow(rowMotion()) {
                works.forEach { work ->
                    WorkChip(
                        work.subject.name, workColor(work.subject.color, work.subject.id), { onSubject(work.subject.id) },
                        Modifier.testTag(TestTags.workChip(work.subject.id)), count = work.count,
                    )
                }
            }
        }
    }
}

/** The one row about the places as a whole, while there is something to say about them. */
internal fun LazyListScope.dataStatus(status: HomeDataStatus, onRefresh: () -> Unit) {
    if (status == HomeDataStatus.READY) return
    item(key = "status") {
        when (status) {
            HomeDataStatus.LOADING -> Notice(CommonCopy.LOADING, rowMotion())
            HomeDataStatus.FAILED -> NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, onRefresh, rowMotion(), warning = true)
            HomeDataStatus.OFFLINE -> NoticeAction(HomeCopy.OFFLINE, CommonCopy.RETRY, onRefresh, rowMotion())
            HomeDataStatus.PARTIAL -> Notice(HomeCopy.PARTIAL, rowMotion())
            HomeDataStatus.INCOMPLETE -> NoticeAction(SearchCopy.INCOMPLETE, CommonCopy.RETRY, onRefresh, rowMotion())
            HomeDataStatus.STALE -> NoticeAction(HomeCopy.STALE, CommonCopy.RETRY, onRefresh, rowMotion())
            HomeDataStatus.READY -> Unit
        }
    }
}

/**
 * The trip in hand, on its own block so it is the first thing seen. In large text the way back
 * goes below the trip's name, which would otherwise be left with a few characters a line.
 */
@Composable
internal fun OngoingRow(trip: OngoingTrip, onResume: () -> Unit, modifier: Modifier = Modifier) {
    val isBelow = isLargeText()
    RowGroup(modifier.padding(top = Space.xs, bottom = Space.xs)) {
        ListRow(
            title = trip.title,
            onClick = onResume,
            subtitle = ongoingStatus(trip),
            trailing = if (isBelow) null else ({ TextAction(HomeCopy.BACK_TO_NAV, onResume) }),
        )
        // The action keeps room around its own words, and with that they start where the name does.
        if (isBelow) TextAction(HomeCopy.BACK_TO_NAV, onResume, Modifier.padding(start = Space.xxs, bottom = Space.xxs))
    }
}
