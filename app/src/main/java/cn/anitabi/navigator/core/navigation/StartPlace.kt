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

/** The start while the user still has to go there, because they set out somewhere else. */
internal fun TourPlan.startAhead(progress: NavigationProgress): PilgrimagePoint? =
    startPlace?.takeIf { progress.isStartAStop && it.id !in progress.completedPointIds }

/** The start that is still ahead although no leg leads there: the way to it is being looked up, or could not be. */
internal fun TourPlan.startLeftOut(progress: NavigationProgress): PilgrimagePoint? =
    startAhead(progress)?.takeIf { start -> legs.none { it.destinationPointId == start.id } }

/** The user is at [start], or was when they set out. It comes before every other place. */
internal fun NavigationProgress.withStartReached(start: PilgrimagePoint): NavigationProgress =
    copy(completedPointIds = setOf(start.id) + completedPointIds, isStartAStop = false)

/** The user set out somewhere else, so [start] is a place to go to like any other. */
internal fun NavigationProgress.withStartAhead(start: PilgrimagePoint): NavigationProgress =
    copy(completedPointIds = completedPointIds - start.id, isStartAStop = true)

/**
 * Whether a route looked up for [askedAt] is still wanted at [current]. One that leads to a start
 * left out is, wherever on the old route the user seems to be by now: that one never led there.
 */
internal fun TourPlan.stillWantsRoute(askedAt: NavigationProgress, current: NavigationProgress): Boolean =
    TransitRefreshPolicy.stillApplies(askedAt, current) ||
        startLeftOut(askedAt) != null && current.state == NavigationState.NAVIGATING &&
        current.completedPointIds == askedAt.completedPointIds

/** As fast as someone gets away from the start while no position is known. */
private fun TravelMode.metersPerSecond(): Double = when (this) {
    TravelMode.WALK -> 2.0
    TravelMode.BIKE -> 6.0
    TravelMode.DRIVE, TravelMode.TRANSIT -> 20.0
}
