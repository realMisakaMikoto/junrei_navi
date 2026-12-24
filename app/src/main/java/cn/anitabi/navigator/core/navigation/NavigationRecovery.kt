package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan

/** Stored in one of these, a trip is taken up again by itself when the app is next opened. */
val UNDER_WAY_STATES: Set<NavigationState> = setOf(
    NavigationState.NAVIGATING,
    NavigationState.ARRIVING,
    NavigationState.DWELLING,
    NavigationState.NEXT_STOP,
)

/** The user is at the end of the leg under way in these, and the next one is ahead. */
val LEG_BEHIND_STATES: Set<NavigationState> = setOf(NavigationState.DWELLING, NavigationState.NEXT_STOP)

/** Whether the trip still leads anywhere: to a place that was not reached yet, or back to where it began. */
fun TourPlan.hasWayLeft(completedPointIds: Set<String>): Boolean =
    endPolicy == EndPolicy.RETURN_TO_START || orderedPoints.any { it.id !in completedPointIds }

/**
 * How the trip is kept when it stops at [progress], whoever stops it: planned as before with the
 * places reached, so that it can go on later. A trip that leads nowhere any more is over.
 */
fun TourPlan.stoppedAt(progress: NavigationProgress): NavigationProgress = when {
    progress.isOver -> progress
    externalMap != null -> ExternalMapEngine(this).end(ExternalTripState(progress)).progress
    else -> progress.copy(
        state = if (hasWayLeft(progress.completedPointIds)) NavigationState.PLANNED else NavigationState.COMPLETED,
        dwellingUntilEpochMillis = null,
        offRouteSinceEpochMillis = null,
    )
}

fun NavigationProgress.afterRouteRefresh(hasRemainingLegs: Boolean): NavigationProgress = copy(
    legIndex = when (state) {
        NavigationState.DWELLING, NavigationState.NEXT_STOP -> -1
        else -> 0
    },
    stepIndex = 0,
    state = if (hasRemainingLegs) state else NavigationState.COMPLETED,
    offRouteSinceEpochMillis = null,
)
