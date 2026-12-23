package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.hasWayLeft
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import java.io.IOException

/**
 * [plan] with a route from where the user is now through the places that are left. A trip that goes
 * on after the app was closed needs one, because routes are never stored. That can take half a
 * minute, so [say] is told what it waits for.
 */
internal suspend fun planRemainingRoute(
    plan: TourPlan,
    completedPointIds: Set<String>,
    isOffline: () -> Boolean,
    locate: suspend () -> GeoPoint,
    replan: suspend (from: GeoPoint) -> TourPlan,
    say: (String) -> Unit,
): TourPlan {
    say(NavigationMessageCopy.LOCATING)
    // Without a network there will be no route: looking for the position first only puts off saying so.
    if (plan.hasWayLeft(completedPointIds) && isOffline()) throw ApiException.Network(IOException("The phone has no network"))
    val here = locate()
    say(NavigationMessageCopy.PLANNING)
    return replan(here)
}
