package cn.anitabi.navigator.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A trip is stored with the names and pictures known when its route arrives. What its places get
 * later in the draft follows here, so that nobody is led to "名字还没加载". [isInHand] tells whether
 * somebody is setting out on a trip.
 */
internal fun observeTripLooks(
    drafts: PlannerDraftRepository,
    trips: TourRepository,
    scope: CoroutineScope,
    isInHand: (String) -> Boolean,
): Job = scope.launch {
    drafts.state
        .map { it.draft?.run { generatedTourId?.let { tripId -> tripId to selectedPoints } } }
        .distinctUntilChanged()
        .filterNotNull()
        .collect { (tripId, places) ->
            try {
                trips.supplementLooks(tripId, places, isInHand)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // With a full storage the trip stays as it was planned, which is enough to walk it.
            }
        }
}
