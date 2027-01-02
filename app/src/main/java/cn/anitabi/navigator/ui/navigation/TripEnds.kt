package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.model.RouteEndpoints
import cn.anitabi.navigator.core.model.endpoints
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.planner.PlannerUiState

/**
 * What a list of the places of a trip says before the first and after the last of them: where the
 * trip sets out when that is no place to visit, and that it leads [back] there.
 */
internal data class TripEnds(val start: String? = null, val back: String? = null, val endpoints: RouteEndpoints = RouteEndpoints())

/** The ends of a trip on the navigation card, whose title has the same words for the way back. */
internal fun TourPlan.endsOnTheWay(): TripEnds = TripEnds(
    endpoints = schedule.endpoints(),
    start = startInWords(initialStart, selectedPoints, hasSetOut = true),
    back = NavigationCopy.BACK_TO_START.takeIf { endPolicy == EndPolicy.RETURN_TO_START },
)

/** The ends of a saved trip on its own page. */
internal fun StoredTourV2.ends(): TripEnds = TripEnds(
    endpoints = schedule.endpoints(),
    start = startInWords(start, selectedPoints, hasSetOut = !isUnstarted),
    back = PlannerCopy.END_BACK.takeIf { endPolicy == EndPolicy.RETURN_TO_START },
)

/** The ends of a saved trip on the cards that plan it again. */
internal fun PlannerUiState.savedTripEnds(): TripEnds = TripEnds(
    endpoints = schedule.endpoints(),
    start = startInWords(
        savedStart,
        selectedPoints,
        hasSetOut = restoredNavigationState != NavigationState.PLANNED || completedPointIds.isNotEmpty() ||
            // The notice above says the same: the new route does not begin where the user is.
            SavedTripCopy.OLD_START in notices,
    ),
    back = PlannerCopy.END_BACK.takeIf { endPolicy == EndPolicy.RETURN_TO_START },
)

/**
 * Null for a trip that begins at one of its [places]. All of them count, because a route planned
 * again on the way leaves out the ones behind it. A trip from the user's position begins wherever
 * they are, until they set out.
 */
private fun startInWords(start: GeoPoint?, places: List<PilgrimagePoint>, hasSetOut: Boolean): String? = when {
    start == null || places.any { it.coordinate == start } -> null
    hasSetOut -> ExternalMapCopy.STARTED_FROM
    else -> PlannerCopy.START_CURRENT
}
