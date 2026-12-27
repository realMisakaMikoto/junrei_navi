package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendMatrixResponse
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.data.network.backend.RoutesApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks the provider the caller chose, straight from this phone. The caller decides which one covers
 * the places; nothing here looks at where they are.
 */
internal class DirectRoutesApi(
    private val google: GoogleRoutesClient,
    private val amap: AmapClient,
    private val transitous: TransitousClient,
    private val regionDataVersion: () -> String?,
    /** Keys and counts are read from disk and long shapes are decoded, so nothing runs on the caller's thread. */
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RoutesApi {
    override suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String?,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        firstIsOriginOnly: Boolean,
    ): BackendMatrixResponse {
        require(mode != TravelMode.TRANSIT) { "Transit has no matrix request" }
        require(coordinates.size in 2..MAX_MATRIX_PLACES) { "Matrix requires 2 to 10 coordinates" }
        return withContext(dispatcher) {
            val regions = requireRegionData()
            val elements = when (expectedProvider) {
                MapProvider.GOOGLE -> google.matrix(mode, coordinates)
                MapProvider.AMAP -> amap.matrix(mode, coordinates)
                MapProvider.BAIDU, MapProvider.TRANSITOUS -> throw ApiException.InvalidArgument()
            }
            BackendMatrixResponse(elements, expectedProvider, expectedCoordinateSystem, regions)
        }
    }

    override suspend fun route(
        mode: TravelMode,
        locations: List<GeoPoint>,
        departureTime: String?,
        arrivalTime: String?,
        transitRoutingPreference: TransitRoutingPreference,
        transitTravelModes: Set<TransitTravelMode>,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        walkFallbackProvider: MapProvider?,
    ): BackendRouteResponse {
        val query = RouteQuery(
            mode = mode,
            locations = locations,
            departureTime = departureTime,
            arrivalTime = arrivalTime,
            routingPreference = transitRoutingPreference,
            travelModes = transitTravelModes.sorted(),
        )
        query.requireValid()
        require(mode == TravelMode.TRANSIT || walkFallbackProvider == null) {
            "Only a transit route can be answered with a walk"
        }
        return withContext(dispatcher) {
            val regions = requireRegionData()
            val walk = walkFallbackProvider?.let { shortHopWalk(query, expectedProvider, it) }
            if (walk != null && walk.distanceMeters <= WALK_FIRST_ROUTE_METERS) {
                walk
            } else {
                rideOrPlannedWalk(query, expectedProvider, walk)
            }.response(expectedCoordinateSystem, regions)
        }
    }

    /** A walk that is already planned stands in for a missing ride; otherwise the planner asks for one itself. */
    private suspend fun rideOrPlannedWalk(query: RouteQuery, provider: MapProvider, walk: Answer?): Answer = try {
        Answer(plan(query, provider), provider)
    } catch (noRide: ApiException.NoRoute) {
        walk ?: throw noRide
    }

    /**
     * The walk between places so close that nobody would wait for a ride. It is a convenience: when
     * it fails or takes long, the ride is asked for as usual.
     */
    private suspend fun shortHopWalk(query: RouteQuery, rideProvider: MapProvider, walkProvider: MapProvider): Answer? {
        // AMap refuses these outright, and the refusal is the answer that has to come back.
        val isRefused = rideProvider == MapProvider.AMAP && (query.arrivalTime != null || query.travelModes.isNotEmpty())
        val straightMeters = TourOptimizer.haversineMeters(query.locations.first(), query.locations.last())
        if (isRefused || straightMeters > WALK_FIRST_STRAIGHT_METERS) return null
        return try {
            withTimeoutOrNull(WALK_HEAD_START_MILLIS) {
                Answer(plan(RouteQuery(TravelMode.WALK, query.locations), walkProvider), walkProvider, walkFallback = true)
            }
        } catch (_: ApiException) {
            null
        }
    }

    private suspend fun plan(query: RouteQuery, provider: MapProvider): ProviderRoute = when (provider) {
        MapProvider.GOOGLE -> google.route(query)
        MapProvider.AMAP -> amap.route(query)
        MapProvider.BAIDU -> throw ApiException.InvalidArgument()
        MapProvider.TRANSITOUS ->
            if (query.mode == TravelMode.TRANSIT) transitous.route(query) else throw ApiException.InvalidArgument()
    }

    private fun requireRegionData(): String =
        regionDataVersion()?.takeIf(String::isNotBlank) ?: throw ApiException.RegionDataOutdated()

    private companion object {
        const val MAX_MATRIX_PLACES = 10
        const val WALK_FIRST_STRAIGHT_METERS = 400.0
        const val WALK_FIRST_ROUTE_METERS = 600.0
        const val WALK_HEAD_START_MILLIS = 2_000L
    }
}

/** A route, who planned it, and whether it is a walk given in place of a ride. */
private data class Answer(val route: ProviderRoute, val provider: MapProvider, val walkFallback: Boolean = false) {
    val distanceMeters: Double get() = route.distanceMeters

    fun response(coordinateSystem: CoordinateSystem, regionDataVersion: String) = BackendRouteResponse(
        distanceMeters = route.distanceMeters,
        durationSeconds = route.durationSeconds,
        encodedPolyline = route.encodedPolyline,
        legs = route.legs,
        provider = provider,
        coordinateSystem = coordinateSystem,
        regionDataVersion = regionDataVersion,
        walkFallback = walkFallback,
    )
}

private const val MAX_ROUTE_PLACES = 12

private fun RouteQuery.requireValid() {
    require(locations.size in 2..MAX_ROUTE_PLACES) { "Route requires 2 to 12 locations" }
    require(mode != TravelMode.TRANSIT || locations.size == 2) { "Transit routes require exactly two locations" }
    require(departureTime == null || arrivalTime == null) { "A route cannot specify both departure and arrival time" }
    val hasTransitChoices = departureTime != null || arrivalTime != null ||
        routingPreference != TransitRoutingPreference.RECOMMENDED || travelModes.isNotEmpty()
    require(mode == TravelMode.TRANSIT || !hasTransitChoices) {
        "Transit time and routing preferences require transit mode"
    }
}
