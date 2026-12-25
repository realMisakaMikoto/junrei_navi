package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourPlan

/**
 * Tells the card of a trip that waits that the trip was stored anew as [plan]. Its card went on with
 * the old one otherwise: by the old route, or in the app although a map app leads by now.
 */
internal fun showPlannedAnew(plan: TourPlan, progress: NavigationProgress = NavigationProgress(plan.id)) =
    NavigationRuntime.update { navigationRuntimeAfterPlanning(it, plan, progress) }

/**
 * What is shown of [plan] once it is stored anew, [progress] far. Why it could not go on before no
 * longer matters. Another trip on screen stays, and so does one that a service has in hand.
 */
internal fun navigationRuntimeAfterPlanning(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    progress: NavigationProgress,
): NavigationRuntimeState = when {
    previous.plan?.id != plan.id || previous.isInHand -> previous
    plan.externalMap != null -> externalTripBeforeItsService(previous, plan, progress)
    else -> NavigationRuntimeState(plan = plan, progress = progress).withPositionOf(previous)
}
