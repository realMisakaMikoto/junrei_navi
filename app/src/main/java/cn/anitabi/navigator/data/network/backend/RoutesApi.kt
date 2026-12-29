package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.AmapReason
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.QueryPause
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import kotlinx.serialization.Serializable

/**
 * Where travel times and routes come from: the official server, the user's own server or, with the
 * user's keys, each provider itself. The shapes below are the server's v3 answers, and the direct
 * clients in `data.network.direct` fill in the same ones. Every shape is in WGS-84.
 */
interface RoutesApi {
    /**
     * With [firstIsOriginOnly] nothing is asked about getting back to the first coordinate, so its
     * column may be missing from the answer. Only the official server is told; the others ignore it.
     */
    suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String? = null,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        firstIsOriginOnly: Boolean = false,
    ): BackendMatrixResponse

    suspend fun route(
        mode: TravelMode,
        locations: List<GeoPoint>,
        departureTime: String? = null,
        arrivalTime: String? = null,
        transitRoutingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
        transitTravelModes: Set<TransitTravelMode> = emptySet(),
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        walkFallbackProvider: MapProvider? = null,
    ): BackendRouteResponse
}

interface BackendProviderMetadata {
    val provider: MapProvider
    val coordinateSystem: CoordinateSystem
    val regionDataVersion: String
}

data class BackendMatrixResponse(
    val elements: List<BackendMatrixElement>,
    override val provider: MapProvider,
    override val coordinateSystem: CoordinateSystem,
    override val regionDataVersion: String,
) : BackendProviderMetadata

@Serializable
data class BackendMatrixElement(
    val originIndex: Int,
    val destinationIndex: Int,
    val status: String,
    val distanceMeters: Double? = null,
    val durationSeconds: Double? = null,
)

data class BackendRouteResponse(
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String? = null,
    val legs: List<BackendRouteLeg> = emptyList(),
    override val provider: MapProvider,
    override val coordinateSystem: CoordinateSystem,
    override val regionDataVersion: String,
    /** The route is a walk given in place of the transit that was asked for. */
    val walkFallback: Boolean = false,
    /** Phone-only, one per pair of requested locations, independent of transfers and turns. */
    val amapReasons: List<AmapReason> = emptyList(),
    val baiduPause: QueryPause? = null,
) : BackendProviderMetadata

@Serializable
data class BackendRouteLeg(
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String? = null,
    val steps: List<BackendRouteStep> = emptyList(),
)

@Serializable
data class BackendRouteStep(
    val travelMode: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String? = null,
    val instruction: String? = null,
    val maneuver: String? = null,
    val transit: BackendTransitDetails? = null,
)

@Serializable
data class BackendTransitDetails(
    val departureStop: String? = null,
    val arrivalStop: String? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val departureTimeZone: String? = null,
    val arrivalTimeZone: String? = null,
    val lineName: String? = null,
    val lineShortName: String? = null,
    val lineColor: String? = null,
    val lineTextColor: String? = null,
    val headsign: String? = null,
    val vehicleName: String? = null,
    val vehicleType: String? = null,
    val stopCount: Int? = null,
    val scheduledDepartureTime: String? = null,
    val scheduledArrivalTime: String? = null,
    val realtime: Boolean = false,
    val departurePlatform: String? = null,
    val arrivalPlatform: String? = null,
    val departureEntrance: String? = null,
    val arrivalExit: String? = null,
    val service: String? = null,
    val stops: List<BackendTransitStop> = emptyList(),
    val notices: List<BackendTransitNotice> = emptyList(),
    val laterDepartures: List<String> = emptyList(),
    val firstDeparture: String? = null,
    val lastDeparture: String? = null,
)

@Serializable
data class BackendTransitStop(
    val name: String,
    val arrivalTime: String? = null,
    val departureTime: String? = null,
    val scheduledArrivalTime: String? = null,
    val scheduledDepartureTime: String? = null,
    val platform: String? = null,
    val coordinate: GeoPoint? = null,
)

@Serializable
data class BackendTransitNotice(
    val title: String,
    val text: String? = null,
    val updatedAt: String? = null,
    val affectsRide: Boolean? = null,
    val presentation: String? = null,
    val summary: String? = null,
)
