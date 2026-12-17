package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.modeLabel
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
            modifier = Modifier.fillMaxSize(),
        )
    },
)

@Composable
private fun PreviewHeader(plan: TourPlan, onClose: () -> Unit) {
    val hasEstimate = plan.externalMap == null && plannerTransitPresentation(plan.mode).showRouteEstimateSummary
    val distance = plan.legs.sumOf { it.distanceMeters }
    SheetHeader(
        title = if (hasEstimate) CommonCopy.duration((plan.estimatedDurationSeconds / 60).roundToInt()) else PlannerCopy.TITLE,
        subtitle = listOfNotNull(
            CommonCopy.distance(distance).takeIf { hasEstimate && distance > 0 },
            modeLabel(plan.shownMode),
        ).joinToString(" · "),
        closeLabel = CommonCopy.BACK,
        onClose = onClose,
    )
}

/**
 * Body of the route preview: notices, the transit timeline, the reorderable stop list and
 * the main action. The action starts navigation, or regenerates the route after a reorder.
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
) {
    val c = LocalAppColors.current
    val externalMap = plan.externalMap
    val showTransitJourney = externalMap == null && plannerTransitPresentation(plan.shownMode).showTransitJourneyDetails
    val startLocked = state.draftOrder.firstOrNull()?.id == state.startPointId
    val endLocked = state.endPolicy == EndPolicy.FIXED
    Column(modifier.testTag(TestTags.ROUTE_PREVIEW_DETAILS)) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = Space.m),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            item {
                when {
                    externalMap != null -> Notice(ExternalMapCopy.preview(externalMap))
                    plan.isWalkedTransit -> Notice(PreviewCopy.WALKED_TRANSIT)
                    plan.mode == TravelMode.TRANSIT -> TransitJourneySummaryCard(plan)
                }
            }
            item { PlannerRouteError(state, onUseExternalMap, Modifier.padding(vertical = Space.xs)) }
            if (externalMap == null && plan.routeProvider == MapProvider.GOOGLE && googleRouteBetaNotice(plan.shownMode) != null) {
                item { Notice(PlannerCopy.BETA) }
            }
            if (showTransitJourney) {
                item { TransitJourneyTimeline(sections = transitSections, plan = plan) }
            }
            item { SectionTitle(PreviewCopy.ORDER) }
            itemsIndexed(state.draftOrder, key = { _, point -> point.id }) { index, point ->
                val locked = (startLocked && index == 0) || (endLocked && index == state.draftOrder.lastIndex)
                ReorderPointCard(
                    point = point,
                    index = index,
                    locked = locked,
                    canMoveUp = !locked && index > 0 && !(startLocked && index == 1),
                    canMoveDown = !locked && index < state.draftOrder.lastIndex &&
                        !(endLocked && index == state.draftOrder.lastIndex - 1),
                    onMove = onMove,
                )
            }
            item {
                // Route attribution stays visible under the stop list.
                Column(Modifier.padding(top = Space.m)) {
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
        val finished = state.restoredNavigationState in setOf(NavigationState.COMPLETED, NavigationState.ENDED)
        val label = when {
            state.restoredNavigationState == NavigationState.COMPLETED -> PreviewCopy.FINISHED
            state.restoredNavigationState == NavigationState.ENDED -> PreviewCopy.ENDED
            state.isLoading -> PreviewCopy.REGENERATING
            state.orderChanged -> PreviewCopy.REGENERATE
            else -> PreviewCopy.START
        }
        InkButton(
            text = label,
            onClick = if (state.orderChanged) onApplyOrder else onStartNavigation,
            enabled = !state.isLoading && !finished,
            icon = if (state.orderChanged) Icons.Rounded.Route else null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Space.s, bottom = Space.l)
                .semantics { if (state.isLoading) liveRegion = LiveRegionMode.Polite },
        )
    }
}
