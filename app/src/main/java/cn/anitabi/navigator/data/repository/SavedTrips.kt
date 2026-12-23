package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan

data class SavedTour(
    val storedTour: StoredTourV2,
    val plan: TourPlan,
    val progress: NavigationProgress?,
    val routeNeedsRefresh: Boolean,
    val routingError: StoredRoutingError? = null,
)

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
