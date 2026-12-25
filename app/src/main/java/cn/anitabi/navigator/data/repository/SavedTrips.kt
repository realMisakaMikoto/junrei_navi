package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.tickedOffStartId
import cn.anitabi.navigator.data.images.withMissingLooksOf
import cn.anitabi.navigator.data.images.withoutLooks

data class SavedTour(
    val storedTour: StoredTourV2,
    val plan: TourPlan,
    val progress: NavigationProgress?,
    val routeNeedsRefresh: Boolean,
    val routingError: StoredRoutingError? = null,
)

/**
 * How far the trip is when it goes on. With guidance in this app the place it begins at counts as
 * reached from the first moment, which older records and a trip not begun yet do not say; as long as
 * nobody was seen there a position can take that back. It is that one place: another one at the very
 * same spot is still ahead.
 */
internal val SavedTour.progressWithStart: NavigationProgress
    get() {
        val known = progress ?: NavigationProgress(tourId = plan.id)
        val startId = storedTour.tickedOffStartId ?: return known
        if (known.leavesOpen(startId)) {
            if (!routeNeedsRefresh) return known.copy(completedPointIds = setOf(startId), isStartUnseen = true)
            // A way that is still to be planned begins where the user is, so it can lead to the start first.
            return known.copy(completedPointIds = emptySet(), isStartAStop = true, isStartUnseen = false)
        }
        // Planned again on the way, a trip names the next place at that spot instead.
        val isCounted = storedTour.selectedPoints.any { it.coordinate == storedTour.start && it.id in known.completedPointIds }
        return if (isCounted) known else known.copy(completedPointIds = setOf(startId) + known.completedPointIds)
    }

/** Whether nobody has set out yet, or no position has told so far that they were at the start. */
private fun NavigationProgress.leavesOpen(startId: String): Boolean =
    (state == NavigationState.PLANNED && completedPointIds.isEmpty()) || (isStartUnseen && completedPointIds == setOf(startId))

/** The trip without the names and pictures of its places: they may come at any time, and nothing of the way depends on them. */
internal fun SavedTour.withoutLooks(): SavedTour = copy(
    storedTour = storedTour.copy(selectedPoints = storedTour.selectedPoints.map { it.withoutLooks() }),
    plan = plan.copy(
        selectedPoints = plan.selectedPoints.map { it.withoutLooks() },
        orderedPoints = plan.orderedPoints.map { it.withoutLooks() },
    ),
)

/** The route with the names and pictures that the [known] places have and its own lack. */
internal fun TourPlan.withMissingLooksOf(known: List<PilgrimagePoint>): TourPlan =
    copy(selectedPoints = selectedPoints.withMissingLooksOf(known), orderedPoints = orderedPoints.withMissingLooksOf(known))

/** A saved trip and when it was last saved. */
data class TripRecord(val tour: SavedTour, val savedAtEpochMillis: Long)

/** The trips that can be read, and how many more are stored that cannot. */
data class SavedTrips(val records: List<TripRecord> = emptyList(), val unreadable: Int = 0)

/** Why no map can be told for a saved trip. */
enum class StoredRoutingError {
    REGION_UNRESOLVED,
    MIXED_MAP_PROVIDERS,
    MIXED_TRANSIT_REGIONS,
    REGION_DATA_OUTDATED;

    companion object {
        fun fromCode(code: String): StoredRoutingError =
            entries.firstOrNull { it.name == code } ?: REGION_UNRESOLVED
    }
}

class ConcurrentTourUpdateException : IllegalStateException("The saved trip has changed meanwhile")

/** A trip as it is stored after a write. */
internal data class ProgressCommitResult(
    val plan: TourPlan,
    val progress: NavigationProgress,
)

/** How far the trip is that a service has in hand; its record follows a moment later. */
internal data class RuntimeProgressStamp(
    val tourId: String,
    val progress: NavigationProgress,
    val version: Long,
)
