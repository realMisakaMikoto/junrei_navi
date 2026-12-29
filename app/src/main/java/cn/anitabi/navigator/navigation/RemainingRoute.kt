package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.offRouteThresholdMeters
import cn.anitabi.navigator.core.navigation.stageOf
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.core.navigation.TransitRefreshPolicy
import cn.anitabi.navigator.core.navigation.afterRouteRefresh
import cn.anitabi.navigator.core.navigation.hasWayLeft
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.isRouteUsedUp
import cn.anitabi.navigator.core.navigation.withoutPastStay
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.data.repository.progressWithStart
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.planner.PlanningClock
import cn.anitabi.navigator.ui.planner.storing
import java.io.IOException
import kotlinx.coroutines.CancellationException

/** A trip as guidance takes it up. [hasOldTimes] says that its rides are gone and no others could be found. */
internal class TripToGuide(
    val plan: TourPlan,
    val progress: NavigationProgress,
    val hasOldTimes: Boolean = false,
)

/**
 * Gets [saved] ready to be guided. When its route is no longer in memory or leads nowhere any more
 * while its start is still ahead, or when its train has left since it was stopped, [planRest] looks
 * up the rest of the way. That takes a while, so it is kept only if the trip is still the one that
 * was read. [hasOldTimes] says that the route it has was already guided without its times. Null when
 * there is nothing to guide: every place is reached, or somebody deleted the trip or planned it anew
 * meanwhile. What is stored counts then.
 */
internal suspend fun TourRepository.readyToGuide(
    saved: SavedTour,
    now: () -> Long = System::currentTimeMillis,
    hasOldTimes: Boolean = false,
    planRest: suspend (TourPlan, NavigationProgress) -> TourPlan,
): TripToGuide? {
    if (saved.hasNothingLeft) return null
    val isRideGone = saved.isStoppedWithoutRide(now())
    val needsRoute = saved.routeNeedsRefresh || saved.plan.isRouteUsedUp(saved.progressWithStart)
    if (!needsRoute && !isRideGone) return saved.asItIs(hasOldTimes)
    val progress = saved.copy(routeNeedsRefresh = true).progressWithStart
    val plan = try {
        planRest(saved.plan, progress)
    } catch (exception: CancellationException) {
        throw exception
    } catch (exception: Exception) {
        // The old route still leads there, and following it needs no network.
        return if (isRideGone) saved.asItIs(hasOldTimes = true) else throw exception
    }
    // The new route can come back without a leg, and then it leads nowhere.
    val next = progress.afterRouteRefresh(plan.legs.isNotEmpty()).withoutPastStay(now())
    val isKept = storing { saveReplannedIfCurrent(saved, plan, next) }
    return if (isKept && !next.isOver) TripToGuide(plan, next) else null
}

private fun SavedTour.asItIs(hasOldTimes: Boolean) = TripToGuide(plan, progressWithStart, hasOldTimes)

/**
 * Whether the trip has its route, but no longer the ride it was to go on with. Under way that is
 * for guidance to see: a train can be late, and the user on the way to it.
 */
private fun SavedTour.isStoppedWithoutRide(nowEpochMillis: Long): Boolean =
    !routeNeedsRefresh && progressWithStart.state == NavigationState.PLANNED &&
        TransitRefreshPolicy.isRideGone(plan, progressWithStart, nowEpochMillis)

/**
 * [plan] with a route from where the user is now through the places that are left, in the order they
 * have, leaving now by [clock]. A trip that goes on after the app was closed needs one, because routes
 * are never stored. That can take half a minute, so [say] is told what it waits for.
 */
internal suspend fun planRemainingRoute(
    plan: TourPlan,
    completedPointIds: Set<String>,
    planner: TourPlanner,
    clock: PlanningClock,
    isOffline: () -> Boolean,
    locate: suspend () -> GeoPoint,
    say: (String) -> Unit,
): TourPlan {
    say(NavigationMessageCopy.LOCATING)
    // Without a network there will be no route: looking for the position first only puts off saying so.
    if (plan.hasWayLeft(completedPointIds) && isOffline()) throw ApiException.Network(IOException("The phone has no network"))
    val here = locate()
    say(NavigationMessageCopy.PLANNING)
    return planner.replanRemaining(plan, here, completedPointIds, clock.nowAt(plan.selectedPoints), keepOrder = true)
}

/** A route requested before a long verification is usable only from the same trip and stage. */
internal fun NavigationRuntimeState.canResumeRoute(
    original: NavigationRuntimeState,
    askedAt: NavigationProgress,
    origin: GeoPoint,
    fromTransfer: Boolean,
): Boolean {
    val trip = plan ?: return false
    val current = progress ?: return false
    if (!isRunning || trip.id != original.plan?.id || current.legIndex != askedAt.legIndex ||
        trip.stageOf(current) != trip.stageOf(askedAt) || boarding != original.boarding
    ) return false
    // A future transfer has a fixed station as its origin even while the bus is moving.
    if (fromTransfer) return true
    val fix = currentLocation ?: return false
    val mode = trip.legs.getOrNull(current.legIndex)?.mode ?: trip.mode
    val tolerance = (if (mode == TravelMode.TRANSIT) TravelMode.WALK else mode).offRouteThresholdMeters()
    return !isLocationStale && !isLocationLost && TourOptimizer.haversineMeters(fix, origin) <= tolerance
}
