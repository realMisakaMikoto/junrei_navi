package cn.anitabi.navigator.navigation

import android.content.Context
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.repository.ProgressCommitResult

/**
 * Lets go of [trip], which was deleted: the service that waits with it or still looks up its way
 * stops, and neither the app nor the notification after a restart of the phone offers to go on with it.
 */
internal fun forgetTrip(context: Context, trip: TourPlan) {
    if (isHeldByService(trip.id, NavigationRuntime.state.value, ActiveNavigationStore.get(context))) ServiceGuidance(context).stop(trip)
    if (ActiveNavigationStore.clear(context, expectedTourId = trip.id)) NavigationRestoreReceiver.cancelRestoreEntry(context)
}

/** Shows the trip with [tourId] as it was stored when it [ended]. Nothing offers to go on with it by itself any more. */
internal fun showEndedTrip(context: Context, tourId: String, ended: ProgressCommitResult?) {
    ActiveNavigationStore.clear(context, tourId)
    NavigationRestoreReceiver.cancelRestoreEntry(context)
    NavigationRuntime.update { navigationRuntimeAfterStop(it, tourId, ended) }
}

/**
 * Whether the service of its kind, if one is there, has the trip with [tourId]: it is the one [shown],
 * or before any is shown the one [rememberedTourId] tells. Another trip under way is left alone.
 */
internal fun isHeldByService(tourId: String, shown: NavigationRuntimeState, rememberedTourId: String?): Boolean =
    (shown.plan?.id ?: rememberedTourId) == tourId
