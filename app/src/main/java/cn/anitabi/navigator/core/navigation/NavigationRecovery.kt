package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.continueAfterVisitedStops
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.withVisitedStopsFirst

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
    else -> {
        val reached = progress.completedPointIds + listOfNotNull(placeJustReached(progress))
        progress.copy(
            completedPointIds = reached,
            state = if (hasWayLeft(reached) && !isBackAtStart(progress)) NavigationState.PLANNED else NavigationState.COMPLETED,
            dwellingUntilEpochMillis = null,
            offRouteSinceEpochMillis = null,
        )
    }
}

/**
 * The trip for a map app once its way could not be planned here, and how far it is there. It is
 * stopped first: a stay it was in is over with that, and the next place is not taken for that one.
 */
fun TourPlan.continuedInMapApp(progress: NavigationProgress): Pair<TourPlan, NavigationProgress> {
    val stopped = stoppedAt(progress)
    val trip = withVisitedStopsFirst(stopped).forExternalMap()
    return trip to trip.continueAfterVisitedStops(stopped)
}

/** The place the user was just told they are at. It is ticked off a moment later, when the stay begins. */
private fun TourPlan.placeJustReached(progress: NavigationProgress): String? =
    legs.getOrNull(progress.legIndex)?.destinationPointId?.takeIf { progress.state == NavigationState.ARRIVING }

/** Whether the last leg of a round trip is behind the user. The trip is over a moment later. */
private fun TourPlan.isBackAtStart(progress: NavigationProgress): Boolean {
    val leg = legs.getOrNull(progress.legIndex) ?: return false
    val isWalked = progress.state == NavigationState.ARRIVING || progress.state == NavigationState.NEXT_STOP
    return isWalked && leg.destinationPointId == null && progress.legIndex == legs.lastIndex
}

/**
 * Ends a stay whose time has run out by [nowEpochMillis], as it does while the app is closed: the way
 * on that was planned just now leads away from it. Left to the clock the stay would end a second
 * later, and the end of a stay has a transit route planned once more.
 */
internal fun NavigationProgress.withoutPastStay(nowEpochMillis: Long): NavigationProgress {
    val isStayAhead = (dwellingUntilEpochMillis ?: nowEpochMillis) > nowEpochMillis
    if (state != NavigationState.DWELLING || isStayAhead) return this
    return copy(state = NavigationState.NEXT_STOP, dwellingUntilEpochMillis = null)
}

/**
 * The trip at the beginning of a route that was planned again for what is left of it. An arrival told
 * just before was one on the old route, often at a station: taken along it would tick off the place the
 * new one leads to. Whoever really is there arrives again with the next position.
 */
fun NavigationProgress.afterRouteRefresh(hasRemainingLegs: Boolean): NavigationProgress = copy(
    legIndex = if (state in LEG_BEHIND_STATES) -1 else 0,
    stepIndex = 0,
    state = when {
        !hasRemainingLegs -> NavigationState.COMPLETED
        state == NavigationState.ARRIVING -> NavigationState.NAVIGATING
        else -> state
    },
    offRouteSinceEpochMillis = null,
)
