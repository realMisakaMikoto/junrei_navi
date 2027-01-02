package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.namesakeId
import cn.anitabi.navigator.data.repository.TripRecord
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.EmptyNote
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.design.takingNoTapAtFirst
import cn.anitabi.navigator.ui.home.tripCheck
import cn.anitabi.navigator.ui.home.tripGroups
import cn.anitabi.navigator.ui.home.tripsBelow
import cn.anitabi.navigator.ui.trips.title
import cn.anitabi.navigator.ui.trips.tripSummary
import java.time.LocalDate
import java.time.ZoneId

internal fun tripLayer(ctx: LayerContext): LayerSlots {
    val groups = tripGroups(ctx.ui.selection, ctx.discovery.pointsById)
    val check = tripCheck(groups.flatMap { it.points }, ctx.ui.classify)
    return ctx.slotsWithButtons(
        header = { TripHeader(ctx, check.count) },
        buttons = {
            // What the button will do, or why it does nothing, stays next to it however far the list is scrolled.
            val origin = ctx.ui.selection.manualOriginName
            if (origin != null) Notice("起点 · $origin")
            else if (check.count == 1) Notice(TripCopy.ONE_PLACE)
            if (check.mixedRegions) Notice(TripCopy.MIXED_REGIONS, warning = true)
            InkButton(TripCopy.PLAN, ctx.actions.onPlan, Modifier.fillMaxWidth().testTag(TestTags.TRIP_PLAN), enabled = check.canPlan)
        },
        body = { buttons ->
            val d = ctx.discovery
            val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, ctx.actions.onPanelPresentation)
            // Once a place is taken out the next one lies under the finger, and the second of two quick taps would hit that.
            val isMeant = hasSettledOn(ctx.selectedIds)
            LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
                if (check.count == 0) item(key = "empty") { EmptyNote(TripCopy.EMPTY, rowMotion(), TripCopy.FIND, ctx.actions.onOpenSearch) }
                buttonsRow(buttons)
                groups.forEach { group ->
                    val subject = ctx.subjects[group.subjectId]
                    // With one pick, put the work under its name so a tall heading cannot hide the only row.
                    if (check.count > 1) item(key = "group:${group.subjectId}") {
                        GroupHeading("${group.title} · ${group.points.size}", rowMotion(), color = workColor(subject?.color, group.subjectId))
                    }
                    items(group.points, key = { it.id }) { point ->
                        ListRow(
                            title = point.name,
                            subtitle = if (check.count == 1) listOfNotNull(group.title, point.shot).joinToString(" · ") else point.shot,
                            onClick = { if (isMeant) openChosen(ctx, group.anime, point.id) },
                            leading = { Thumb(point.imageUrl) },
                            trailing = {
                                IconAction(
                                    Icons.Rounded.Close,
                                    CommonCopy.REMOVE,
                                    { if (isMeant) ctx.actions.onRemoveSelected(point.id) },
                                )
                            },
                            modifier = rowMotion().testTag(TestTags.pointRow(point.id)),
                        )
                    }
                }
            }
        },
    )
}

/**
 * Shows a chosen place. The map does not have the places of a work found on Bangumi, so the card of
 * the [work] shows those; before the places are there nobody knows which works are on the map.
 */
internal fun openChosen(ctx: LayerContext, work: Anime, pointId: String) = when {
    pointId in ctx.discovery.pointsById -> ctx.actions.onPoint(pointId, false)
    ctx.discovery.data.indexAvailable -> ctx.actions.onBangumiWork(work)
    else -> ctx.toast(ctx.missingTitle)
}

@Composable
private fun TripHeader(ctx: LayerContext, count: Int) {
    val selection = ctx.ui.selection
    val title = TripCopy.title(selection.linkedRoute)
    var confirm by rememberSaveable { mutableStateOf(false) }
    SheetHeader(
        title = title,
        subtitle = count.takeIf { it > 0 }?.let { TripCopy.count(it, selection.personalCount) },
        closeLabel = CommonCopy.CLOSE,
        onClose = ctx.actions.onBack,
        actions = {
            if (count > 0) {
                cn.anitabi.navigator.ui.journal.TripActions()
                TextAction(TripCopy.CLEAR, { confirm = true }, Modifier.testTag(TestTags.TRIP_CLEAR))
            }
        },
    )
    if (confirm) InkDialog(
        onDismissRequest = { confirm = false },
        title = { Text(if (selection.linkedRoute) "清空地图上的当天路线？" else TripCopy.CLEAR_TITLE) },
        text = { Text(TripCopy.clearBody(count, selection.personalCount, selection.linkedRoute)) },
        confirmButton = { DialogAction(TripCopy.CLEAR, { confirm = false; ctx.actions.onClearTrip() }, warning = true) },
        dismissButton = { DialogAction(CommonCopy.CANCEL, { confirm = false }) },
    )
}

internal fun tripsLayer(ctx: LayerContext): LayerSlots = LayerSlots(
    header = { SheetHeader(TripsCopy.TITLE, closeLabel = CommonCopy.CLOSE, onClose = ctx.actions.onBack) },
    body = { TripsBody(ctx) },
)

@Composable
private fun TripsBody(ctx: LayerContext) {
    val d = ctx.discovery
    val actions = ctx.actions
    val saved = ctx.ui.saved
    val draftCount = ctx.ui.placesInNoTrip
    val hasNothing = saved.trips.isEmpty() && saved.unreadable == 0 && draftCount == 0 && ctx.ui.ongoing == null
    val today = remember(saved) { LocalDate.now() }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    // It comes up where the menu that opened it was, and the menu's taps are not the card's to know.
    val list = Modifier.fillMaxSize().takingNoTapAtFirst().testTag(TestTags.SHEET_LIST)
    LazyColumn(list, state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        ctx.ui.ongoing?.let { trip -> item(key = "ongoing") { OngoingRow(trip, actions.onResumeNavigation, rowMotion()) } }
        if (draftCount > 0) item(key = "draft") {
            RowGroup(rowMotion().padding(top = Space.xs, bottom = Space.xs)) {
                ListRow(
                    title = TripsCopy.DRAFT,
                    subtitle = TripCopy.count(draftCount, ctx.ui.selection.personalCount.coerceAtMost(draftCount)),
                    onClick = actions.onOpenTrip,
                    trailing = { TextAction(TripsCopy.CONTINUE, actions.onOpenTrip) },
                )
            }
        }
        items(tripsBelow(ctx.ui.ongoing, saved.trips), key = { "saved:" + it.tour.storedTour.id }) { record ->
            // The trip keeps the cover known when it was planned. One that came later is known by its work.
            val cover = record.tour.storedTour.run { displayAnime.imageUrl ?: namesakeId()?.let(ctx.subjects::get)?.anime?.imageUrl }
            SavedTripRow(record, cover, today, rowMotion()) { actions.onSavedTrip(record.tour.storedTour.id) }
        }
        if (saved.unreadable > 0) item(key = "unreadable") { Notice(TripsCopy.unreadable(saved.unreadable), rowMotion()) }
        when {
            saved.loading && saved.trips.isEmpty() -> item(key = "status") { Notice(CommonCopy.LOADING, rowMotion()) }
            saved.failed -> item(key = "status") {
                NoticeAction(TripsCopy.FAILED, CommonCopy.RETRY, actions.onRetrySavedTrips, rowMotion(), warning = true)
            }
            saved.loaded && hasNothing -> item(key = "status") {
                EmptyNote(TripsCopy.EMPTY, rowMotion(), TripCopy.FIND, actions.onOpenSearch)
            }
        }
    }
}

@Composable
private fun SavedTripRow(record: TripRecord, cover: String?, today: LocalDate, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ListRow(
        title = record.tour.title,
        subtitle = tripSummary(record, today, ZoneId.systemDefault()),
        onClick = onClick,
        leading = { Thumb(cover) },
        trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = LocalAppColors.current.inkFaint) },
        modifier = modifier,
    )
}

internal fun modeLabel(mode: TravelMode): String = when (mode) {
    TravelMode.DRIVE -> PlannerCopy.DRIVE
    TravelMode.BIKE -> PlannerCopy.BIKE
    TravelMode.WALK -> PlannerCopy.WALK
    TravelMode.TRANSIT -> PlannerCopy.TRANSIT
}
