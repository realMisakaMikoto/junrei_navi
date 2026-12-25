package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.startPlace
import cn.anitabi.navigator.core.routing.TourOptimizer

/** Whoever is this close to the start has set out there: it can be a station or a park. */
private const val START_RADIUS_METERS = 150.0

/**
 * Whether a user seen at [here] is at [start], or was there [blindMillis] earlier, when a position
 * was last known. A trip that begins underground gets its first position some way off.
 */
internal fun canHaveSetOutAt(
    start: GeoPoint,
    here: GeoPoint,
    accuracyMeters: Double,
    mode: TravelMode,
    blindMillis: Long = 0L,
): Boolean {
    val travelledMeters = mode.metersPerSecond() * blindMillis / 1_000.0
    return TourOptimizer.haversineMeters(start, here) <= START_RADIUS_METERS + accuracyMeters + travelledMeters
}

/**
 * The start while it only counts as reached. Once another place is reached no position tells any
 * more where the user set out.
 */
internal fun TourPlan.startUnseen(progress: NavigationProgress): PilgrimagePoint? =
    startPlace?.takeIf { progress.isStartUnseen && progress.completedPointIds == setOf(it.id) }

/**
 * This route, planned on the way of [old], with a start in its order that nobody was seen at yet:
 * the next position can still tell that the user has to go there.
 */
internal fun TourPlan.withUnseenStartOf(old: TourPlan, progress: NavigationProgress): TourPlan {
    val start = old.startUnseen(progress) ?: return this
    return copy(orderedPoints = listOf(start) + orderedPoints.filterNot { it.id == start.id })
}

/** The start while the user still has to go there, because they set out somewhere else. */
internal fun TourPlan.startAhead(progress: NavigationProgress): PilgrimagePoint? =
    startPlace?.takeIf { progress.isStartAStop && it.id !in progress.completedPointIds }

/** The start that is still ahead although no leg leads there: the way to it is being looked up, or could not be. */
internal fun TourPlan.startLeftOut(progress: NavigationProgress): PilgrimagePoint? =
    startAhead(progress)?.takeIf { start -> legs.none { it.destinationPointId == start.id } }

/** The start left out, once the user is at the end of the route: it is the one place that is still to come. */
internal fun TourPlan.startComingLast(progress: NavigationProgress): PilgrimagePoint? =
    startLeftOut(progress)?.takeIf { legAhead(progress) > legs.lastIndex }

/** The user goes on from there, but the route is at its end: the way to the start has to be looked up. */
internal fun TourPlan.isRouteUsedUp(progress: NavigationProgress): Boolean =
    progress.state != NavigationState.DWELLING && startComingLast(progress) != null

/** The user is at [start], or was when they set out. It comes before every other place. */
internal fun NavigationProgress.withStartReached(start: PilgrimagePoint): NavigationProgress =
    copy(completedPointIds = setOf(start.id) + completedPointIds, isStartAStop = false, isStartUnseen = false)

/** The user set out somewhere else, so [start] is a place to go to like any other. */
internal fun NavigationProgress.withStartAhead(start: PilgrimagePoint): NavigationProgress =
    copy(completedPointIds = completedPointIds - start.id, isStartAStop = true, isStartUnseen = false)

/**
 * Whether the route of [newPlan], looked up for [askedAt], is still wanted at [current]. One that leads
 * to a start left out is, wherever on the old route the user seems to be by now: that one never led there.
 */
internal fun TourPlan.stillWantsRoute(
    newPlan: TourPlan,
    askedAt: NavigationProgress,
    current: NavigationProgress,
    nowEpochMillis: Long = System.currentTimeMillis(),
): Boolean =
    TransitRefreshPolicy.stillApplies(askedAt, current) ||
        TransitRefreshPolicy.isWaitingForNewRide(this, newPlan, askedAt, current, nowEpochMillis) ||
        startLeftOut(askedAt) != null && current.state == NavigationState.NAVIGATING &&
        current.completedPointIds == askedAt.completedPointIds

/** As fast as someone gets away from the start while no position is known. */
private fun TravelMode.metersPerSecond(): Double = when (this) {
    TravelMode.WALK -> 2.0
    TravelMode.BIKE -> 6.0
    TravelMode.DRIVE, TravelMode.TRANSIT -> 20.0
}
