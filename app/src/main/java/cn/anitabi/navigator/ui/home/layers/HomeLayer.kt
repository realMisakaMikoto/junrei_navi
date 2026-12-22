package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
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
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.HOME_NEARBY_LIMIT
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeDataStatus
import cn.anitabi.navigator.ui.home.OngoingTrip
import cn.anitabi.navigator.ui.home.areaWorks
import cn.anitabi.navigator.ui.home.homeCities
import cn.anitabi.navigator.ui.home.homeDataStatus
import cn.anitabi.navigator.ui.home.recentWorks
import cn.anitabi.navigator.ui.trips.NextTripRow
import cn.anitabi.navigator.ui.trips.nextTrip
import java.time.Instant

internal fun homeLayer(ctx: LayerContext) = LayerSlots(
    header = { HomeHeader(ctx.actions) },
    body = { HomeBody(ctx) },
)

@Composable
private fun HomeHeader(actions: HomeActions) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        SearchCapsule(HomeCopy.SEARCH_HINT, actions.onOpenSearch, Modifier.weight(1f).testTag(TestTags.HOME_SEARCH))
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
internal fun SearchCapsule(hint: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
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
        Text(hint, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HomeBody(ctx: LayerContext) {
    val d = ctx.discovery
    val actions = ctx.actions
    val area = remember(d.visibleIds, d.pointsById, ctx.subjects) { areaWorks(d.visibleIds, d.pointsById, ctx.subjects) }
    val recent = remember(d.recentSubjectIds, ctx.subjects) { recentWorks(d.recentSubjectIds, ctx.subjects) }
    val cities = remember(d.data.snapshot?.subjects) { homeCities(d.data.snapshot?.subjects.orEmpty()) }
    val nearbyLoading = d.nearbyKey != null && d.shownNearby == null
    val nearby = d.shownNearby?.entries.orEmpty().take(HOME_NEARBY_LIMIT).mapNotNull { entry ->
        d.pointsById[entry.pointId]?.let { it to entry.distanceMeters }
    }
    val status = homeDataStatus(d.data)
    val next = remember(ctx.ui.saved.trips) { nextTrip(ctx.ui.saved.trips, Instant.now()) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        ctx.ui.ongoing?.let { trip -> item(key = "ongoing") { OngoingRow(trip, actions.onResumeNavigation, rowMotion()) } }
        if (ctx.ui.ongoing == null && next != null) item(key = "next") {
            NextTripRow(next, { actions.onSavedTrip(next.tour.storedTour.id) }, rowMotion())
        }
        when (status) {
            HomeDataStatus.LOADING -> item(key = "status") { Notice(CommonCopy.LOADING, rowMotion()) }
            HomeDataStatus.FAILED -> item(key = "status") {
                NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, actions.onRefresh, rowMotion(), warning = true)
            }
            HomeDataStatus.OFFLINE -> item(key = "status") { Notice(HomeCopy.OFFLINE, rowMotion()) }
            HomeDataStatus.PARTIAL -> item(key = "status") { Notice(HomeCopy.PARTIAL, rowMotion()) }
            HomeDataStatus.READY -> Unit
        }
        if (area.isNotEmpty()) {
            item(key = "area-title") { SectionTitle(HomeCopy.AREA, rowMotion()) }
            item(key = "area") {
                ChipRow(rowMotion()) {
                    area.forEach { work ->
                        WorkChip(
                            work.subject.name, workColor(work.subject.color, work.subject.id), { actions.onSubject(work.subject.id) },
                            Modifier.testTag(TestTags.workChip(work.subject.id)), count = work.count,
                        )
                    }
                }
            }
        }
        if (d.location == null) {
            item(key = "nearby-title") { SectionTitle(HomeCopy.NEARBY, rowMotion()) }
            item(key = "nearby-off") { NoticeAction(HomeCopy.NEARBY_OFF, HomeCopy.NEARBY_ON, actions.onLocate, rowMotion()) }
        } else if (nearbyLoading || nearby.isNotEmpty()) {
            item(key = "nearby-title") { SectionTitle(HomeCopy.NEARBY, rowMotion()) }
            if (nearbyLoading) item(key = "nearby-loading") { Notice(CommonCopy.LOADING, rowMotion()) }
            else items(nearby, key = { "nearby:" + it.first.id }) { (point, meters) ->
                val subject = ctx.subjects[point.subjectId]
                SpotRow(
                    id = point.id,
                    title = point.displayName,
                    subtitle = listOfNotNull(CommonCopy.straightDistance(meters), subject?.name).joinToString(" · "),
                    imageUrl = point.imageUrl,
                    selected = point.id in ctx.selectedIds,
                    color = workColor(subject?.color, point.subjectId),
                    onOpen = { actions.onPoint(point.id, false) },
                    onToggle = { actions.onTogglePoint(point) },
                    modifier = rowMotion(),
                )
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent-title") { SectionTitle(HomeCopy.RECENT, rowMotion()) }
            items(recent, key = { "recent:" + it.id }) { subject ->
                WorkRow(subject, listOfNotNull(subject.city, CommonCopy.points(subject.pointIds.size)).joinToString(" · "), rowMotion()) {
                    actions.onSubject(subject.id)
                }
            }
        }
        if (cities.isNotEmpty()) {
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

/** The trip under way, on its own block so it is the first thing seen. */
@Composable
internal fun OngoingRow(trip: OngoingTrip, onResume: () -> Unit, modifier: Modifier = Modifier) {
    RowGroup(modifier.padding(top = Space.xs, bottom = Space.xs)) {
        ListRow(
            title = trip.title,
            onClick = onResume,
            subtitle = listOf(HomeCopy.ONGOING, TripsCopy.progress(trip.done, trip.total)).joinToString(" · "),
            trailing = { TextAction(HomeCopy.BACK_TO_NAV, onResume) },
        )
    }
}
