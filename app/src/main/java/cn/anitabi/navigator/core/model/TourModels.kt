package cn.anitabi.navigator.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer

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

/** Why the official client used AMap for a particular route. Never keep provider responses or URLs. */
@Serializable
enum class AmapReason {
    NO_ROUTE, TIMEOUT, CONNECTION, UNAVAILABLE, INVALID_ROUTE, REFUSED, COOLDOWN, DAILY_LIMIT,
    USER_CHOICE, DISABLED, LESS_WALKING, FEWER_TRANSFERS, SAME_REQUEST, DNS, SECURE_CONNECTION;

    val relatesToPause get() = this == REFUSED || this == COOLDOWN || this == DAILY_LIMIT
}

/** Only the reason and the first allowed local retry time. No provider payload or location. */
@Serializable
data class QueryPause(val cause: Cause, val untilMillis: Long) {
    @Serializable
    enum class Cause { REFUSED, FAILURES, DAILY_LIMIT, UNKNOWN }
}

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
    val amapReason: AmapReason? = null,
    val baiduPause: QueryPause? = null,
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
    val coordinate: GeoPoint? = null,
)

/** Trips of v0.2.0 and before were stored with the names of the stops alone. */
internal object RideStopOrName : JsonTransformingSerializer<RideStop>(RideStop.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonPrimitive) JsonObject(mapOf("name" to element)) else element
}

/** A warning shown inside a line's details does not, on its own, describe this train. */
@Serializable
enum class NoticePresentation { INFORMATION, RIDE_WARNING, GOOGLE_WARNING, GOOGLE_INFO }

@Serializable
data class RideNotice(
    val title: String,
    val text: String? = null,
    val updatedAt: String? = null,
    val presentation: NoticePresentation = NoticePresentation.INFORMATION,
    val summary: String? = null,
    // Strict v0.6.1 archives contain this key even for a defaulted true. Never use it to announce a warning.
    @SerialName("affectsRide") private val legacyAffectsRide: Boolean? = null,
) {
    val fromGoogleMaps: Boolean get() = presentation == NoticePresentation.GOOGLE_WARNING || presentation == NoticePresentation.GOOGLE_INFO
    val warnsAboutRide: Boolean get() = presentation == NoticePresentation.RIDE_WARNING
    val unverifiedLegacyWarning: Boolean get() = legacyAffectsRide == true && presentation == NoticePresentation.INFORMATION
}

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
    /**
     * By the timetable; [departureTime] and [arrivalTime] are when the ride is expected. Without
     * those it [isExample]: nobody has to take that train, so guidance does not go by it.
     */
    val scheduledDepartureTime: String? = null,
    val scheduledArrivalTime: String? = null,
    val departureTimeZone: String? = null,
    val arrivalTimeZone: String? = null,
    val departurePlatform: String? = null,
    val arrivalPlatform: String? = null,
    /** The entrance to go in by, and the exit to come out of. */
    val departureEntrance: String? = null,
    val arrivalExit: String? = null,
    val intermediateStops: List<@Serializable(with = RideStopOrName::class) RideStop> = emptyList(),
    val notices: List<RideNotice> = emptyList(),
    /** When the next rides of the same line leave, for somebody who misses this one. */
    val laterDepartures: List<String> = emptyList(),
    /** Somebody follows the ride on its way, so its times say whether it is late. */
    val realtime: Boolean = false,
    val cancelled: Boolean = false,
    /** When the first and the last ride of a day leave the first stop, as "05:12". */
    val firstDeparture: String? = null,
    val lastDeparture: String? = null,
) {
    /** One train out of many for the same way, which the user chooses and books for themselves. */
    val isExample: Boolean get() = departureTime == null && scheduledDepartureTime != null
}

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
    val schedule: DaySchedule? = null,
) {
    fun stayAt(pointId: String?): Int = schedule?.stay(pointId, dwellMinutes) ?: dwellMinutes
}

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
