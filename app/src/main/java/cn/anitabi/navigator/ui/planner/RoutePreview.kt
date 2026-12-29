package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.estimateDay
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.isWalkedTransit
import cn.anitabi.navigator.core.model.routeProvider
import cn.anitabi.navigator.core.model.shownMode
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.Figure
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.map.firstStopNumber
import cn.anitabi.navigator.ui.navigation.RouteCredits
import cn.anitabi.navigator.ui.navigation.TripStopList
import cn.anitabi.navigator.ui.navigation.rememberNow
import cn.anitabi.navigator.ui.navigation.savedTripEnds
import cn.anitabi.navigator.ui.navigation.withRideZones
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The route preview card: total time and distance on top, then the legs and the stop order, and the way to set out. */
internal fun previewLayer(state: PlannerUiState, plan: TourPlan, actions: PlannerActions): LayerSlots = LayerSlots(
    header = { PreviewHeader(plan, actions.onCloseRoute) },
    body = { RoutePreviewDetails(state, rememberTimed(plan, state.transitZoneId), actions, Modifier.fillMaxSize()) },
    footer = { PreviewAction(state, rememberTimed(plan, state.transitZoneId), actions) },
)

/** The plan with a zone for every ride: one that comes without would show its times in UTC. */
@Composable
private fun rememberTimed(plan: TourPlan, zoneId: String): TourPlan =
    remember(plan, zoneId) { plan.withRideZones(transitZone(zoneId)) }

@Composable
private fun PreviewHeader(plan: TourPlan, onClose: () -> Unit) {
    if (plan.shownMode == TravelMode.TRANSIT && plan.externalMap == null) {
        Row(Modifier.fillMaxWidth().padding(bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            TransitStrip(plan, Modifier.weight(1f))
            IconAction(Icons.Rounded.Close, CommonCopy.BACK, onClose, Modifier.testTag(TestTags.SHEET_CLOSE))
        }
        return
    }
    val hasEstimate = plan.externalMap == null && plannerTransitPresentation(plan.mode).showRouteEstimateSummary
    val distance = plan.legs.sumOf { it.distanceMeters }
    val details = listOfNotNull(
        modeLabel(plan.shownMode),
        CommonCopy.distance(distance).takeIf { hasEstimate && distance > 0 },
    ).joinToString(" · ")
    if (!hasEstimate) {
        SheetHeader(PlannerCopy.TITLE, subtitle = details, closeLabel = CommonCopy.BACK, onClose = onClose)
        return
    }
    // How long the whole route takes is the one thing this card is opened for, so it is the title.
    Row(Modifier.fillMaxWidth().padding(bottom = Space.s), verticalAlignment = Alignment.Top) {
        Figure(
            plan.totalDurationText(),
            // Caption and figure are read as one heading; alone, the column would be a heading with no words.
            Modifier.weight(1f).padding(top = Space.xs).semantics(mergeDescendants = true) { heading() },
            caption = "总用时 · $details",
        )
        IconAction(Icons.Rounded.Close, CommonCopy.BACK, onClose, Modifier.testTag(TestTags.SHEET_CLOSE))
    }
}

/**
 * How long the way takes. With a timetable that is from leaving to arriving, as the card shows
 * them; the estimate also counts the stay at the last place, when the way is over.
 */
internal fun TourPlan.wayMinutes(): Int {
    val byTimetable = if (mode != TravelMode.TRANSIT) null else runCatching {
        Duration.between(OffsetDateTime.parse(departureTime), OffsetDateTime.parse(arrivalTime)).seconds
    }.getOrNull()?.takeIf { it > 0 }
    return ((byTimetable?.toDouble() ?: estimatedDurationSeconds) / SECONDS_PER_MINUTE).roundToInt()
}

internal fun TourPlan.totalDurationText(): String {
    val time = estimateDay(java.time.Instant.EPOCH)
    return if (time.reliable) time.seconds.minutesText() else "时间待确认"
}

private const val SECONDS_PER_MINUTE = 60

/**
 * Body of the route preview: notices, the transit timeline and the stops. The stops of a new route
 * can be put in another order. Those of a saved trip stay as they are, and the places it has been
 * to are marked.
 */
@Composable
internal fun RoutePreviewDetails(state: PlannerUiState, plan: TourPlan, actions: PlannerActions, modifier: Modifier = Modifier) {
    val externalMap = plan.externalMap
    val showTransitJourney = externalMap == null && plannerTransitPresentation(plan.shownMode).showTransitJourneyDetails
    val transitSections = remember(plan.legs) { groupTransitJourneySections(plan.legs) }
    val canReorder = !state.isSavedTrip && state.draftOrder.size > 1
    val firstNumber = firstStopNumber(plan, state.completedPointIds)
    val origin = state.manualOrigin?.name ?: when {
        state.replansFromHere || !state.isSavedTrip -> PlannerCopy.START_CURRENT
        else -> state.savedTripEnds().start ?: GuidanceCopy.START
    }
    val amap = remember(plan, firstNumber, origin, state.orderChanged) {
        if (state.orderChanged) emptyList()
        else plan.amapSections(transitSections, firstNumber, origin)
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val order = rememberStopOrder(state, list, actions.onMove)
    ScrollToError(state) { list.animateScrollToItem(0) }
    // The rows touch, so the line that joins the stops runs through; each part brings its own air.
    LazyColumn(modifier.testTag(TestTags.ROUTE_PREVIEW_DETAILS), state = list, contentPadding = PaddingValues(bottom = Space.m)) {
        item(key = "preview:error") {
            PlannerRouteError(state, actions.onUseExternalMap, actions.onOpenSettings, rowMotion().padding(vertical = Space.xs))
        }
        if (amap.isNotEmpty()) item(key = "preview:amap") { AmapDetails(amap, rowMotion()) }
        items(state.notices, key = { "preview:notice:$it" }) { Notice(it, rowMotion()) }
        if (externalMap == null && plan.legs.isNotEmpty()) item(key = "preview:day") {
            DayTotals(plan, rowMotion(), state.transitZoneId)
        }
        item(key = "preview:summary") {
            when {
                externalMap != null -> Notice(ExternalMapCopy.preview(externalMap), rowMotion())
                plan.isWalkedTransit -> Notice(PreviewCopy.WALKED_TRANSIT, rowMotion())
                plan.mode == TravelMode.TRANSIT -> TransitJourneySummary(plan, rowMotion().padding(top = Space.xs))
            }
        }
        if (externalMap == null && plan.routeProvider == MapProvider.GOOGLE && isGoogleRouteInBeta(plan.shownMode)) {
            item(key = "preview:beta") { Notice(PlannerCopy.BETA, rowMotion()) }
        }
        if (showTransitJourney) {
            item(key = "preview:journey") {
                TransitJourneyTimeline(
                    transitSections,
                    plan,
                    rowMotion().padding(top = Space.xs),
                    firstNumber = firstNumber,
                    manualOrigin = state.manualOrigin?.name,
                )
            }
            item(key = "preview:breakdown") { TransitBreakdown(plan) }
        }
        item(key = "preview:order") { SectionTitle(if (canReorder) PreviewCopy.ORDER else NavigationCopy.STOPS, rowMotion()) }
        item(key = "preview:offline") {
            cn.anitabi.navigator.ui.journal.LocalBook.current?.let { book ->
                cn.anitabi.navigator.ui.design.TextAction("下载行程地图与参考图", {
                    book.open(cn.anitabi.navigator.ui.journal.Page.Offline(book.resolve(plan), plan.schedule?.title ?: plan.anime.name))
                }, Modifier.fillMaxWidth())
            }
        }
        if (state.isSavedTrip) {
            item(key = "preview:stops") { TripStopList(state.draftOrder, state.completedPointIds, state.savedTripEnds(), rowMotion()) }
        } else {
            stopOrder(state, order)
        }
        // Route attribution stays visible under the stop list.
        item(key = "preview:source") { RouteCredits(plan, rowMotion().padding(top = Space.l)) }
        if (amap.isNotEmpty()) item(key = "preview:amap-link") {
            TextAction(PreviewCopy.AMAP_DETAILS, { scope.launch { list.scrollToItem(0) } }, rowMotion())
        }
    }
}

/** Starts the trip, or plans it again once the places are in another order or its first ride has left. */
@Composable
private fun PreviewAction(state: PlannerUiState, plan: TourPlan, actions: PlannerActions) {
    if (state.isLoading) {
        PlanningInProgress(PreviewCopy.REGENERATING, actions.onCancel)
        return
    }
    val overLabel = when (state.restoredNavigationState) {
        NavigationState.COMPLETED -> PreviewCopy.FINISHED
        NavigationState.ENDED -> PreviewCopy.ENDED
        else -> null
    }
    // Read anew as soon as the user is back: rides leave while the phone is locked, too.
    val now = rememberNow(LocalWindowInfo.current.isWindowFocused)
    val missed = plan.missedRide(now).takeUnless { overLabel != null || state.orderChanged }
    // The ride may leave just as the finger comes down to set out.
    val isMeant = hasSettledOn(missed != null)
    val wide = Modifier.fillMaxWidth()
    Column {
        missed?.times(now)?.departure?.let { departure ->
            Notice(PreviewCopy.rideGone(departure), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, warning = true)
        }
        when {
            overLabel != null -> InkButton(overLabel, onClick = {}, modifier = wide, enabled = false)
            state.orderChanged -> InkButton(PreviewCopy.REGENERATE, actions.onApplyOrder, wide, icon = Icons.Rounded.Route)
            missed != null -> InkButton(PreviewCopy.GENERATE_AGAIN, { if (isMeant) actions.onGenerateAgain() }, wide, icon = Icons.Rounded.Route)
            plan.shownMode == TravelMode.TRANSIT && plan.externalMap == null -> {
                val c = LocalAppColors.current
                Row(wide, verticalAlignment = Alignment.CenterVertically) {
                    val fill = if (c.isDark) Color(0xFF86DAD5) else Color(0xFF006B67)
                    CompositionLocalProvider(LocalAppColors provides c.copy(ink = fill, onInk = c.surface)) {
                        InkButton(PreviewCopy.START, { if (isMeant) actions.onStartNavigation() },
                            Modifier.weight(1f), icon = Icons.Rounded.Navigation)
                    }
                    Column(Modifier.weight(1f).padding(start = Space.m), horizontalAlignment = Alignment.End) {
                        Text("总计 " + plan.totalDurationText(), color = c.ink, style = MaterialTheme.typography.titleMedium)
                        plan.completionLabel(now, state.transitZoneId)?.let { MutedLine(it) }
                    }
                }
            }
            else -> InkButton(PreviewCopy.START, { if (isMeant) actions.onStartNavigation() }, wide)
        }
    }
}
