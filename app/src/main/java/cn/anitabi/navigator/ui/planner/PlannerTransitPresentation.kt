package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TravelMode

/** Which transit controls the planner shows; every provider now plans transit in the app. */
internal data class PlannerTransitPresentation(
    val showTransitSchedule: Boolean,
    val showTransitFilters: Boolean,
    val showRouteEstimateSummary: Boolean,
    val showTransitJourneyDetails: Boolean,
)

internal fun plannerTransitPresentation(mode: TravelMode): PlannerTransitPresentation {
    val transit = mode == TravelMode.TRANSIT
    return PlannerTransitPresentation(
        showTransitSchedule = transit,
        showTransitFilters = transit,
        showRouteEstimateSummary = true,
        showTransitJourneyDetails = transit,
    )
}
