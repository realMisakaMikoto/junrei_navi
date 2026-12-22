package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.isWalkedTransit
import cn.anitabi.navigator.core.model.routeProvider
import cn.anitabi.navigator.core.model.shownMode
import cn.anitabi.navigator.core.routing.routeAttribution
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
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
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.map.firstStopNumber
import cn.anitabi.navigator.ui.navigation.TripStopList
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.math.roundToInt

/** The route preview card: total time and distance on top, then the legs and the stop order. */
internal fun previewLayer(state: PlannerUiState, plan: TourPlan, actions: PlannerActions): LayerSlots = LayerSlots(
    header = { PreviewHeader(plan, actions.onCloseRoute) },
    body = {
        val sections = remember(plan.legs) { groupTransitJourneySections(plan.legs) }
        RoutePreviewDetails(
            state = state,
            plan = plan,
            transitSections = sections,
            onMove = actions.onMove,
            onApplyOrder = actions.onApplyOrder,
            onStartNavigation = actions.onStartNavigation,
            onUseExternalMap = actions.onUseExternalMap,
            onOpenSettings = actions.onOpenSettings,
            onCancel = actions.onCancel,
            modifier = Modifier.fillMaxSize(),
        )
    },
)

@Composable
private fun PreviewHeader(plan: TourPlan, onClose: () -> Unit) {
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
            CommonCopy.duration(plan.wayMinutes()),
            // Caption and figure are read as one heading; alone, the column would be a heading with no words.
            Modifier.weight(1f).padding(top = Space.xs).semantics(mergeDescendants = true) { heading() },
            caption = details,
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

private const val SECONDS_PER_MINUTE = 60

/**
 * Body of the route preview: notices, the transit timeline, the stops and the main action. The
 * stops of a new route can be put in another order; the action then plans it again. Those of a
 * saved trip stay as they are, and the places it has been to are marked.
 */
@Composable
internal fun RoutePreviewDetails(
    state: PlannerUiState,
    plan: TourPlan,
    transitSections: List<TransitJourneySection>,
    onMove: (Int, Int) -> Unit,
    onApplyOrder: () -> Unit,
    onStartNavigation: () -> Unit,
    modifier: Modifier = Modifier,
    onUseExternalMap: () -> Unit = {},
    onOpenSettings: (PlannerProblem) -> Unit = {},
    onCancel: () -> Unit = {},
) {
    val c = LocalAppColors.current
    val externalMap = plan.externalMap
    val showTransitJourney = externalMap == null && plannerTransitPresentation(plan.shownMode).showTransitJourneyDetails
    val canReorder = !state.isSavedTrip && state.draftOrder.size > 1
    val startLocked = state.draftOrder.firstOrNull()?.id == state.startPointId
    val endLocked = state.endPolicy == EndPolicy.FIXED
    val list = rememberLazyListState()
    ScrollToError(state) { list.animateScrollToItem(0) }
    Column(modifier.testTag(TestTags.ROUTE_PREVIEW_DETAILS)) {
        // The rows touch, so the line that joins the stops runs through; each part brings its own air.
        LazyColumn(modifier = Modifier.weight(1f), state = list, contentPadding = PaddingValues(bottom = Space.m)) {
            item(key = "preview:error") {
                PlannerRouteError(state, onUseExternalMap, onOpenSettings, rowMotion().padding(vertical = Space.xs))
            }
            items(state.notices, key = { "preview:notice:$it" }) { Notice(it, rowMotion()) }
            item(key = "preview:summary") {
                when {
                    externalMap != null -> Notice(ExternalMapCopy.preview(externalMap), rowMotion())
                    plan.isWalkedTransit -> Notice(PreviewCopy.WALKED_TRANSIT, rowMotion())
                    plan.mode == TravelMode.TRANSIT -> TransitJourneySummary(plan, rowMotion().padding(top = Space.xs))
                }
            }
            if (externalMap == null && plan.routeProvider == MapProvider.GOOGLE && googleRouteBetaNotice(plan.shownMode) != null) {
                item(key = "preview:beta") { Notice(PlannerCopy.BETA, rowMotion()) }
            }
            if (showTransitJourney) {
                item(key = "preview:journey") {
                    TransitJourneyTimeline(
                        transitSections,
                        plan,
                        rowMotion().padding(top = Space.l),
                        firstNumber = firstStopNumber(plan, state.completedPointIds),
                    )
                }
            }
            item(key = "preview:order") { SectionTitle(if (canReorder) PreviewCopy.ORDER else NavigationCopy.STOPS, rowMotion()) }
            if (!canReorder) item(key = "preview:stops") { TripStopList(state.draftOrder, state.completedPointIds, rowMotion()) }
            if (canReorder) itemsIndexed(state.draftOrder, key = { _, point -> point.id }) { index, point ->
                val locked = (startLocked && index == 0) || (endLocked && index == state.draftOrder.lastIndex)
                ReorderStopRow(
                    point = point,
                    index = index,
                    last = index == state.draftOrder.lastIndex,
                    locked = locked,
                    canMoveUp = !locked && index > 0 && !(startLocked && index == 1),
                    canMoveDown = !locked && index < state.draftOrder.lastIndex &&
                        !(endLocked && index == state.draftOrder.lastIndex - 1),
                    onMove = onMove,
                    modifier = rowMotion(),
                )
            }
            item(key = "preview:source") {
                // Route attribution stays visible under the stop list.
                Column(rowMotion().padding(top = Space.l)) {
                    Text(
                        externalMap?.let(ExternalMapCopy::name) ?: when (plan.routeProvider) {
                            MapProvider.AMAP -> PreviewCopy.AMAP
                            MapProvider.GOOGLE -> PreviewCopy.GOOGLE_MAPS
                            MapProvider.TRANSITOUS -> PreviewCopy.TRANSITOUS
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkMuted,
                    )
                    val attribution = if (plan.isWalkedTransit) plan.routeProvider.routeAttribution() else plan.attribution
                    attribution.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                    }
                }
            }
        }
        PreviewAction(state, onApplyOrder, onStartNavigation, onCancel, Modifier.padding(top = Space.s, bottom = Space.l))
    }
}

/** Starts the trip, or plans it again once the places are in another order. */
@Composable
private fun PreviewAction(
    state: PlannerUiState,
    onApplyOrder: () -> Unit,
    onStartNavigation: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    if (state.isLoading) {
        PlanningInProgress(PreviewCopy.REGENERATING, onCancel, modifier)
        return
    }
    val overLabel = when (state.restoredNavigationState) {
        NavigationState.COMPLETED -> PreviewCopy.FINISHED
        NavigationState.ENDED -> PreviewCopy.ENDED
        else -> null
    }
    InkButton(
        text = overLabel ?: if (state.orderChanged) PreviewCopy.REGENERATE else PreviewCopy.START,
        onClick = if (state.orderChanged) onApplyOrder else onStartNavigation,
        enabled = overLabel == null,
        icon = if (state.orderChanged) Icons.Rounded.Route else null,
        modifier = modifier.fillMaxWidth(),
    )
}
