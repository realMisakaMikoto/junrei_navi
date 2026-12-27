package cn.anitabi.navigator.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TravelMode {
    DRIVE,
    BIKE,
    WALK,
    TRANSIT,
}

@Serializable
enum class RouteObjective {
    FASTEST,
    SHORTEST,
}

@Serializable
enum class EndPolicy {
    OPEN,
    FIXED,
    RETURN_TO_START,
}

@Serializable
enum class TransitTimeMode {
    NOW,
    DEPART_AT,
    ARRIVE_BY,
}

@Serializable
enum class TransitRoutingPreference {
    RECOMMENDED,
    LESS_WALKING,
    FEWER_TRANSFERS,
}

@Serializable
enum class TransitTravelMode {
    BUS,
    SUBWAY,
    TRAIN,
    LIGHT_RAIL,
}

@Serializable
enum class NavigationState {
    PLANNED,
    NAVIGATING,
    ARRIVING,
    DWELLING,
    NEXT_STOP,
    COMPLETED,
    ENDED;

    fun canTransitionTo(next: NavigationState): Boolean = next in allowedTransitions.getValue(this)

    companion object {
        private val allowedTransitions = mapOf(
            PLANNED to setOf(NAVIGATING, ENDED),
            NAVIGATING to setOf(ARRIVING, ENDED),
            ARRIVING to setOf(DWELLING, NEXT_STOP, COMPLETED, ENDED),
            DWELLING to setOf(NEXT_STOP, COMPLETED, ENDED),
            NEXT_STOP to setOf(NAVIGATING, COMPLETED, ENDED),
            COMPLETED to emptySet(),
            ENDED to emptySet(),
        )
    }
}

@Serializable
data class Anime(
    val subjectId: Long,
    val name: String,
    val nameCn: String? = null,
    val imageUrl: String? = null,
)

@Serializable
data class PilgrimagePoint(
    val id: String,
    val name: String,
    val coordinate: GeoPoint,
    val imageUrl: String? = null,
    val origin: String? = null,
    val originUrl: String? = null,
    val visited: Boolean = false,
)

@Serializable
data class RouteStep(
    val instruction: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val coordinate: GeoPoint? = null,
    /** The turn [instruction] is about, where the route service names it in a way that is known. */
    val turn: TurnKind? = null,
)

@Serializable
data class TourLeg(
    val from: GeoPoint,
    val to: GeoPoint,
    val mode: TravelMode,
    val geometry: List<GeoPoint>,
    val steps: List<RouteStep>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val source: String,
    val provider: MapProvider = MapProvider.GOOGLE,
    val coordinateSystem: CoordinateSystem = CoordinateSystem.WGS84,
    val transit: TransitLegDetails? = null,
    val destinationPointId: String? = null,
)

/** A stop where a ride only halts on its way. Its times are the expected ones, the planned ones stand beside them. */
@Serializable
data class RideStop(
    val name: String,
    val arrivalTime: String? = null,
    val departureTime: String? = null,
    val scheduledArrivalTime: String? = null,
    val scheduledDepartureTime: String? = null,
    val platform: String? = null,
)

/** What the railway says about its line at the moment, such as that a part of it does not run. */
@Serializable
data class RideNotice(val title: String, val text: String? = null, val updatedAt: String? = null)

@Serializable
data class TransitLegDetails(
    val vehicleMode: String,
    val line: String? = null,
    /** The colours on the signs of the line, as `#rrggbb`; null where nobody knows them. */
    val lineColor: String? = null,
    val lineTextColor: String? = null,
    val direction: String? = null,
    /** The kind of train, as 新快速: on the same line some stop where others do not. */
    val service: String? = null,
    val departureStop: String? = null,
    val arrivalStop: String? = null,
    val stopCount: Int? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    /** By the timetable; [departureTime] and [arrivalTime] are when the ride is expected. */
    val scheduledDepartureTime: String? = null,
    val scheduledArrivalTime: String? = null,
    val departureTimeZone: String? = null,
    val arrivalTimeZone: String? = null,
    val departurePlatform: String? = null,
    val arrivalPlatform: String? = null,
    /** The entrance to go in by, and the exit to come out of. */
    val departureEntrance: String? = null,
    val arrivalExit: String? = null,
    val intermediateStops: List<RideStop> = emptyList(),
    val notices: List<RideNotice> = emptyList(),
    /** When the next rides of the same line leave, for somebody who misses this one. */
    val laterDepartures: List<String> = emptyList(),
    /** Somebody follows the ride on its way, so its times say whether it is late. */
    val realtime: Boolean = false,
    val cancelled: Boolean = false,
)

@Serializable
data class TourPlan(
    val id: String,
    val anime: Anime,
    val selectedPoints: List<PilgrimagePoint>,
    val orderedPoints: List<PilgrimagePoint>,
    val legs: List<TourLeg>,
    val mode: TravelMode,
    val objective: RouteObjective,
    val endPolicy: EndPolicy,
    val estimatedDurationSeconds: Double,
    val attribution: List<String>,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val transitTimeMode: TransitTimeMode = TransitTimeMode.DEPART_AT,
    val transitAnchorTime: String? = null,
    val transitRoutingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    val transitTravelModes: Set<TransitTravelMode> = emptySet(),
    val dwellMinutes: Int = 15,
    val initialStart: GeoPoint? = null,
    val state: NavigationState = NavigationState.PLANNED,
    val mapProvider: MapProvider = MapProvider.GOOGLE,
    val coordinateSystem: CoordinateSystem = CoordinateSystem.WGS84,
    val regionDataVersion: String? = null,
    /** Set when a map app guides this trip leg by leg; null when the app plans and guides it. */
    val externalMap: ExternalMapApp? = null,
    /** The user put the places in this order, so nothing sorts those that are left once more. */
    val isOrderByHand: Boolean = false,
)

@Serializable
data class NavigationProgress(
    val tourId: String,
    val legIndex: Int = 0,
    val stepIndex: Int = 0,
    val completedPointIds: Set<String> = emptySet(),
    val state: NavigationState = NavigationState.PLANNED,
    val dwellingUntilEpochMillis: Long? = null,
    val offRouteSinceEpochMillis: Long? = null,
    val lastRerouteEpochMillis: Long? = null,
    val isPaused: Boolean = false,
    val pausedAtEpochMillis: Long? = null,
    /**
     * The user set out somewhere else than at the place the trip begins at. The way leads there as
     * to any other place, and it counts as reached once they get there.
     */
    val isStartAStop: Boolean = false,
    /**
     * The place the trip begins at counts as reached, but no position has told yet whether the user
     * was there. One from far away takes it back.
     */
    val isStartUnseen: Boolean = false,
)
