package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch

/**
 * A trip is stored with the names and pictures known when its route arrives. What its places get
 * later in the draft follows here, so that nobody is led to "名字还没加载". The draft names a trip only
 * until its next change, and names can take longer than that: every trip made from it since the app
 * was opened gets them. [isInHand] tells whether somebody is setting out on a trip. One that is ended or
 * fails before its first place gets them then: [tripInHand] changes when it is let go, its progress is no
 * longer noted, and it is written when it is stored as stopped, whichever comes last.
 */
internal fun observeTripLooks(
    drafts: PlannerDraftRepository,
    trips: TourRepository,
    scope: CoroutineScope,
    tripInHand: Flow<String?>,
    isInHand: (String) -> Boolean,
): Job = scope.launch {
    val looks = drafts.state
        .scan(LooksOfTrips()) { known, state -> state.draft?.let(known::following) ?: known }
        .distinctUntilChanged()
    combine(looks, tripInHand, trips.tripNoted, trips.persistedChanges) { known, _, _, _ -> known }
        .collect { (tripIds, places) ->
            for (tripId in tripIds) {
                try {
                    trips.supplementLooks(tripId, places, isInHand)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // With a full storage the trip stays as it was planned, which is enough to walk it.
                }
            }
        }
}

/** The trips made from the draft so far, and its [places] as they are known by now. */
private data class LooksOfTrips(val tripIds: Set<String> = emptySet(), val places: List<PilgrimagePoint> = emptyList()) {
    fun following(draft: PlannerDraft) = LooksOfTrips(tripIds + listOfNotNull(draft.generatedTourId), draft.selectedPoints)
}
