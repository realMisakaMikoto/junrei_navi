package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Deletes a saved trip and all that still points at it, so that nothing offers to go on with it.
 * False, and nothing is deleted, while the trip is under way. [forgetActive] drops the note of
 * which trip to go on with after a restart.
 */
internal suspend fun removeTrip(
    tourId: String,
    repository: TourRepository,
    drafts: PlannerDraftRepository,
    forgetActive: (String) -> Unit,
): Boolean = withContext(NonCancellable) {
    val shown = NavigationRuntime.state.value
    if (shown.plan?.id == tourId && shown.isRunning || !repository.delete(tourId)) return@withContext false
    forgetActive(tourId)
    NavigationRuntime.update { if (it.plan?.id == tourId) NavigationRuntimeState() else it }
    drafts.forgetTour(tourId)
    true
}
