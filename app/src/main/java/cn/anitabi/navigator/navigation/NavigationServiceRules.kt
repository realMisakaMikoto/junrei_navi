package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy

/** Whether a trip that is over and saved may be put away: it is still the one that runs, and nothing newer has begun. */
internal fun shouldFinalizePersistedTerminalNavigation(
    persistedPlan: TourPlan,
    persistedProgress: NavigationProgress,
    expectedGeneration: Long,
    currentGeneration: Long,
    stopping: Boolean,
    currentPlan: TourPlan?,
    currentProgress: NavigationProgress?,
): Boolean =
    persistedProgress.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED) &&
        expectedGeneration == currentGeneration &&
        !stopping &&
        currentPlan == persistedPlan &&
        currentProgress == persistedProgress

/** Comes to the foreground, which Android refuses at times, as in the background. True when it did. */
internal fun tryLocationForegroundPromotion(
    promote: () -> Unit,
    onFailure: (RuntimeException) -> Unit,
): Boolean = try {
    promote()
    true
} catch (exception: RuntimeException) {
    onFailure(exception)
    false
}

/**
 * Whether the user is still without the route that could not be planned again at [failedAt], and has
 * to hear that the old one stays. On a road that ends when they are back on it. A ride has no such
 * moment: there the next part of the way ends it.
 */
internal fun isStillWithoutNewRoute(plan: TourPlan, failedAt: NavigationProgress, now: NavigationProgress): Boolean = when {
    now.isOver || now.completedPointIds != failedAt.completedPointIds -> false
    plan.mode == TravelMode.TRANSIT -> now.partOfTheWay == failedAt.partOfTheWay
    else -> now.offRouteSinceEpochMillis != null
}

/** The leg the user is on, or the next one once they have finished it. */
private val NavigationProgress.partOfTheWay: Int
    get() = if (state == NavigationState.ARRIVING || state == NavigationState.NEXT_STOP) legIndex + 1 else legIndex

/** How a trip is kept when it stops on the way: not under way, with the places reached. Null once it is over. */
internal fun resumableProgressAfterFailure(progress: NavigationProgress?): NavigationProgress? =
    progress?.takeUnless { it.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED) }?.copy(
        state = NavigationState.PLANNED,
        dwellingUntilEpochMillis = null,
        offRouteSinceEpochMillis = null,
    )

internal fun resumableProgressForTourAfterFailure(
    tourId: String,
    engineProgress: NavigationProgress?,
    runtimeProgress: NavigationProgress?,
): NavigationProgress? = resumableProgressAfterFailure(
    engineProgress?.takeIf { it.tourId == tourId }
        ?: runtimeProgress?.takeIf { it.tourId == tourId },
)

/** [message] says why navigation is not under way, so no instruction stands beside it. */
internal fun navigationRuntimeAfterFailure(
    previous: NavigationRuntimeState,
    currentPlan: TourPlan?,
    progress: NavigationProgress?,
    message: String,
    needsLocationPermission: Boolean = false,
): NavigationRuntimeState = previous.copy(
    plan = currentPlan ?: previous.plan,
    progress = if (currentPlan != null) progress else previous.progress,
    instruction = "",
    isRunning = false,
    isRerouting = false,
    isPreparing = false,
    errorMessage = message,
    needsLocationPermission = needsLocationPermission,
)

/** As [navigationRuntimeAfterFailure], for a service that could not even begin. */
internal fun navigationRuntimeAfterForegroundPromotionFailure(
    previous: NavigationRuntimeState,
    message: String,
    needsLocationPermission: Boolean = false,
): NavigationRuntimeState = previous.copy(
    instruction = "",
    isRunning = false,
    isRerouting = false,
    isPreparing = false,
    errorMessage = message,
    needsLocationPermission = needsLocationPermission,
)

/**
 * What is shown of [plan] from the tap that starts it until guidance runs: its places, and in
 * [instruction] what the app is busy with. Without [progress] it is what is known of the trip already.
 */
internal fun navigationRuntimeWhilePreparing(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    progress: NavigationProgress? = null,
    instruction: String = NavigationMessageCopy.PREPARING,
): NavigationRuntimeState = NavigationRuntimeState(
    plan = plan,
    progress = progress ?: previous.progressOf(plan),
    instruction = instruction,
    isPreparing = true,
).withPositionOf(previous)

/** What is shown of [plan] when its service was not started: the trip as it was, and in [message] why it waits. */
internal fun navigationRuntimeAfterRefusedStart(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    message: String,
    progress: NavigationProgress? = null,
    needsLocationPermission: Boolean = false,
): NavigationRuntimeState = NavigationRuntimeState(
    plan = plan,
    progress = progress ?: previous.progressOf(plan),
    errorMessage = message,
    needsLocationPermission = needsLocationPermission,
).withPositionOf(previous)

/**
 * The trip that "结束" means: the one the service holds, or else the one on screen, which can have
 * failed before a service had it. Null when there is none, and when a map app guides the one shown.
 */
internal fun tripToStop(heldTourId: String?, shown: TourPlan?, rememberedTourId: String?): String? = when {
    heldTourId != null -> heldTourId
    shown != null -> shown.id.takeIf { shown.externalMap == null }
    else -> rememberedTourId
}

/** What is shown once the service that had the trip with [tourId] is gone. Another trip is in other hands. */
internal fun navigationRuntimeAfterServiceEnded(previous: NavigationRuntimeState, tourId: String?): NavigationRuntimeState =
    if (previous.showsOtherTripThan(tourId)) previous
    else previous.copy(isRunning = false, isRerouting = false, isPreparing = false)

internal fun NavigationRuntimeState.showsOtherTripThan(tourId: String?): Boolean = plan != null && plan.id != tourId

private fun NavigationRuntimeState.progressOf(plan: TourPlan): NavigationProgress? = progress?.takeIf { it.tourId == plan.id }

internal suspend fun completeNavigationCleanup(
    expectedGeneration: Long,
    currentGeneration: () -> Long,
    persistRollback: suspend () -> Unit,
    stopService: () -> Unit,
) {
    try {
        persistRollback()
    } finally {
        if (expectedGeneration == currentGeneration()) stopService()
    }
}
