package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.isDomestic
import cn.anitabi.navigator.core.region.resolveJourneyProvider
import cn.anitabi.navigator.data.network.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    private val classify: ((GeoPoint) -> TerritoryRegion?)? = null,
    private val domestic: RoutesApi? = null,
    private val classifierDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
) : RoutesApi {
    private val official by lazy(official)
    private val ownKeys by lazy(ownKeys)
    private val ownServer by lazy(ownServer)

    private suspend fun <T : Any> selected(
        points: List<GeoPoint>,
        mode: TravelMode,
        expected: MapProvider,
        call: suspend (RoutesApi) -> T,
    ): T {
        if (points.size < 2) throw ApiException.InvalidArgument()
        classify?.let { region ->
            val actual = withContext(classifierDispatcher) {
                resolveJourneyProvider(points.first(), points.drop(1), mode, region).provider
            }
            if (actual != expected && !(actual.isDomestic && expected.isDomestic)) throw ApiException.MixedMapProviders()
        }
        if (expected.isDomestic) return call(domestic ?: throw ApiException.ProviderDisabled())
        return overseas(call)
    }

    private suspend fun <T : Any> overseas(call: suspend (RoutesApi) -> T): T = when (source()) {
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
    ): BackendMatrixResponse = selected(coordinates, mode, expectedProvider) { api ->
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
    ): BackendRouteResponse = selected(locations, mode, expectedProvider) { api ->
        api.route(
            mode, locations, departureTime, arrivalTime, transitRoutingPreference, transitTravelModes,
            if (expectedProvider.isDomestic) MapProvider.BAIDU else expectedProvider, expectedCoordinateSystem,
            if (walkFallbackProvider?.isDomestic == true) MapProvider.BAIDU else walkFallbackProvider,
        )
    }
}
