package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.ExternalTripState

/**
 * What is shown of [plan], a trip in a map app, when it stands at [trip]. How far the next place is
 * counts from the last position, so an old one tells nothing: the user may be anywhere by now.
 */
internal fun externalTripRuntime(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    trip: ExternalTripState,
    isRunning: Boolean,
    errorMessage: String? = null,
): NavigationRuntimeState {
    val distance = trip.targetDistanceMeters.takeUnless { previous.isLocationStale }
    val shown = NavigationRuntimeState(
        plan = plan,
        progress = trip.progress,
        instruction = externalTripInstruction(plan, trip.progress, distance),
        remainingDistanceMeters = distance ?: 0.0,
        currentTargetDistanceMeters = distance,
        isRunning = isRunning,
        errorMessage = errorMessage,
        // What is still said asks for the same as before.
        needs = previous.needs.takeIf { errorMessage != null && errorMessage == previous.errorMessage },
    ).withPositionOf(previous)
    return if (trip.progress.isPaused) shown.withPositionUnwatched() else shown
}

/**
 * What is shown of [plan] from the tap that opens it in a map app until its service has read it.
 * Without [progress] it is what is known of the trip already. One that is in hand stays as it is.
 */
internal fun externalTripBeforeItsService(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    progress: NavigationProgress? = null,
): NavigationRuntimeState {
    if (previous.isInHand && previous.plan?.id == plan.id) return previous
    val known = progress ?: previous.progressOf(plan) ?: NavigationProgress(plan.id)
    return externalTripRuntime(previous.asTakenOverBy(plan), plan, ExternalTripState(known), isRunning = false)
}
