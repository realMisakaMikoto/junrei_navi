package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan

/**
 * How far the user is: the places reached, the one ahead and what they do there. A turn made, a
 * change of trains, a moment off the route or the first position at the start happens on the way and
 * leaves it the same, so whatever was decided for one stage still holds within it.
 */
internal data class TripStage(val placeAhead: String?, val progress: NavigationProgress)

internal fun TourPlan.stageOf(progress: NavigationProgress): TripStage = TripStage(
    placeAhead = wayAhead(progress).lastOrNull()?.destinationPointId,
    progress = progress.copy(
        legIndex = 0,
        stepIndex = 0,
        offRouteSinceEpochMillis = null,
        lastRerouteEpochMillis = null,
        isStartUnseen = false,
    ),
)

/** The legs from the one the user is on to the next place, or back to the start when none is left. */
internal fun TourPlan.wayAhead(progress: NavigationProgress): List<TourLeg> = wayFrom(progress.legIndex)

/**
 * The leg a stopped trip goes on with: the one it was stopped on, or the next one where that led to
 * a place it has reached. The place is not headed for, nor stayed at, a second time.
 */
internal fun TourPlan.legToGoOnWith(progress: NavigationProgress): Int {
    val stoppedOn = progress.legIndex.coerceAtLeast(0)
    val isBehind: (TourLeg) -> Boolean = { it.destinationPointId != null && it.destinationPointId in progress.completedPointIds }
    return stoppedOn + legs.drop(stoppedOn).takeWhile(isBehind).size
}

/**
 * The leg that leads on from [progress]: the one under way, or the next one where the user is at its
 * end already. After the last one there is none at this index.
 */
internal fun TourPlan.legAhead(progress: NavigationProgress): Int = when (progress.state) {
    in LEG_BEHIND_STATES -> progress.legIndex + 1
    NavigationState.PLANNED -> legToGoOnWith(progress)
    else -> progress.legIndex
}

/** As [wayAhead], from the leg at [legIndex]; empty after the last one. */
internal fun TourPlan.wayFrom(legIndex: Int): List<TourLeg> {
    val ahead = legs.drop(legIndex.coerceAtLeast(0))
    val arrival = ahead.indexOfFirst { it.destinationPointId != null }
    return if (arrival < 0) ahead else ahead.take(arrival + 1)
}
