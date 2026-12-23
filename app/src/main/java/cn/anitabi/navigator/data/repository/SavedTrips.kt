package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.startPlace
import cn.anitabi.navigator.core.model.tickedOffStartId

data class SavedTour(
    val storedTour: StoredTourV2,
    val plan: TourPlan,
    val progress: NavigationProgress?,
    val routeNeedsRefresh: Boolean,
    val routingError: StoredRoutingError? = null,
)

/**
 * How far the trip is when it goes on. With guidance in this app the place it begins at counts as
 * reached from the first moment, which older records and a trip not begun yet do not say; a position
 * can take that back, see [unseenStart]. It is that one place: another one at the very same spot is
 * still ahead.
 */
internal val SavedTour.progressWithStart: NavigationProgress
    get() {
        val known = progress ?: NavigationProgress(tourId = plan.id)
        val startId = storedTour.tickedOffStartId ?: return known
        // Its way is still to be planned, from where the user is, so that can lead to the start first.
        if (routeNeedsRefresh && hasNotBegun) return known.copy(isStartAStop = true)
        // Planned again on the way, a trip names the next place at that spot instead.
        val isCounted = storedTour.selectedPoints.any { it.coordinate == storedTour.start && it.id in known.completedPointIds }
        return if (isCounted) known else known.copy(completedPointIds = setOf(startId) + known.completedPointIds)
    }

/**
 * The place a trip begins at that nobody has set out on yet. The route runs from there, but only the
 * first good position tells whether the user is there too.
 */
internal val SavedTour.unseenStart: PilgrimagePoint?
    get() = plan.startPlace?.takeIf { hasNotBegun && !routeNeedsRefresh && it.id == storedTour.tickedOffStartId }

private val SavedTour.hasNotBegun: Boolean
    get() = progress?.let { it.state == NavigationState.PLANNED && it.completedPointIds.isEmpty() } ?: true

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
