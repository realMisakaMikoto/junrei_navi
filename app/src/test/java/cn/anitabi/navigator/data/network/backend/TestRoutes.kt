package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode

internal class TestRoutes(private val respond: suspend (MapProvider) -> BackendRouteResponse) : RoutesApi {
    val requests = java.util.concurrent.CopyOnWriteArrayList<MapProvider>()
    override suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String?,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        firstIsOriginOnly: Boolean,
    ): BackendMatrixResponse = error("unexpected matrix")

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
        requests.add(expectedProvider)
        return respond(expectedProvider)
    }
}
