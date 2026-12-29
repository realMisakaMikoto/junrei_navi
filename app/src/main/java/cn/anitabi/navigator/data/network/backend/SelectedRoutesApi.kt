package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.RouteSource
import kotlinx.coroutines.flow.StateFlow

/**
 * Asks whoever the user picked, looked up again for every request. A failure is handed on as it is:
 * going to another source instead would send places to someone the user turned away from.
 *
 * The sources are only made when they are first needed, so that the official server's anonymous
 * sign-in never starts for someone who does not use it.
 */
class SelectedRoutesApi(
    private val source: () -> RouteSource,
    official: () -> RoutesApi,
    ownKeys: () -> RoutesApi,
    ownServer: () -> RoutesApi,
    private val sourceChanges: StateFlow<RouteSource>? = null,
) : RoutesApi {
    private val official by lazy(official)
    private val ownKeys by lazy(ownKeys)
    private val ownServer by lazy(ownServer)

    private suspend fun <T : Any> selected(call: suspend (RoutesApi) -> T): T = when (source()) {
        RouteSource.OFFICIAL -> sourceChanges?.whileOfficial { call(official) } ?: call(official)
        RouteSource.OWN_KEYS -> call(ownKeys)
        RouteSource.OWN_SERVER -> call(ownServer)
    }

    override suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String?,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        firstIsOriginOnly: Boolean,
    ): BackendMatrixResponse = selected { api ->
        api.matrix(mode, coordinates, objective, departureTime, expectedProvider, expectedCoordinateSystem, firstIsOriginOnly)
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
    ): BackendRouteResponse = selected { api ->
        api.route(
            mode, locations, departureTime, arrivalTime, transitRoutingPreference, transitTravelModes,
            expectedProvider, expectedCoordinateSystem, walkFallbackProvider,
        )
    }
}
