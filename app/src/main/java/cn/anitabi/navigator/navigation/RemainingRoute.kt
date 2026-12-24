package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.afterRouteRefresh
import cn.anitabi.navigator.core.navigation.hasWayLeft
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.data.repository.progressWithStart
import cn.anitabi.navigator.data.repository.unseenStart
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.planner.PlanningClock
import java.io.IOException

/** A trip as guidance takes it up. [unseenStart] is the place it begins at, while nobody was seen there yet. */
internal class TripToGuide(val plan: TourPlan, val progress: NavigationProgress, val unseenStart: PilgrimagePoint? = null)

/**
 * Gets [saved] ready to be guided. When its route is no longer in memory [planRest] looks up the rest
 * of the way. That takes a while, so it is kept only if the trip is still the one that was read.
 * Null when there is nothing to guide: every place is reached, or somebody deleted the trip or
 * planned it anew meanwhile. What is stored of it is what counts then.
 */
internal suspend fun TourRepository.readyToGuide(
    saved: SavedTour,
    planRest: suspend (TourPlan, NavigationProgress) -> TourPlan,
): TripToGuide? {
    if (saved.hasNothingLeft) return null
    val progress = saved.progressWithStart
    if (!saved.routeNeedsRefresh) return TripToGuide(saved.plan, progress, saved.unseenStart)
    val plan = planRest(saved.plan, progress)
    // The new route can come back without a leg, and then it leads nowhere.
    val next = progress.afterRouteRefresh(plan.legs.isNotEmpty())
    return if (saveReplannedIfCurrent(saved, plan, next) && !next.isOver) TripToGuide(plan, next) else null
}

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
