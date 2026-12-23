package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan

/**
 * How far the user is: the places reached, the one ahead and what they do there. A turn made, a
 * change of trains or a moment off the route happens all the time on the way and leaves it the same,
 * so whatever was decided for one stage still holds within it.
 */
internal data class TripStage(val placeAhead: String?, val progress: NavigationProgress)

internal fun TourPlan.stageOf(progress: NavigationProgress): TripStage = TripStage(
    placeAhead = wayAhead(progress).lastOrNull()?.destinationPointId,
    progress = progress.copy(
        legIndex = 0,
        stepIndex = 0,
        offRouteSinceEpochMillis = null,
        lastRerouteEpochMillis = null,
    ),
)

/** The legs from the one the user is on to the next place, or back to the start when none is left. */
internal fun TourPlan.wayAhead(progress: NavigationProgress): List<TourLeg> = wayFrom(progress.legIndex)

/** As [wayAhead], from the leg at [legIndex]; empty after the last one. */
internal fun TourPlan.wayFrom(legIndex: Int): List<TourLeg> {
    val ahead = legs.drop(legIndex.coerceAtLeast(0))
    val arrival = ahead.indexOfFirst { it.destinationPointId != null }
    return if (arrival < 0) ahead else ahead.take(arrival + 1)
}
