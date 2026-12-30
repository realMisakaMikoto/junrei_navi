package cn.anitabi.navigator.data.network.baidu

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
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.data.network.backend.RoutesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal data class BaiduQuery(
    val from: GeoPoint,
    val to: GeoPoint,
    val mode: TravelMode,
    val preference: TransitRoutingPreference,
    val departureTime: String?,
)

/** There is no Android SDK matrix. Road ordering and retry policy belong to the planner. */
internal class BaiduSdkRoutesApi(
    private val regionDataVersion: () -> String?,
    private val keyConfigured: Boolean,
    private val consent: BaiduRouteConsent,
    private val search: suspend (BaiduQuery) -> BackendRouteLeg,
) : RoutesApi {
    private val serial = Mutex()

    override suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String?,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        firstIsOriginOnly: Boolean,
    ): BackendMatrixResponse = throw ApiException.InvalidArgument()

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
        if (expectedProvider != MapProvider.BAIDU || locations.size !in 2..12 ||
            (mode == TravelMode.TRANSIT && locations.size != 2) ||
            arrivalTime != null || transitTravelModes.isNotEmpty() ||
            (mode != TravelMode.TRANSIT && (departureTime != null || transitRoutingPreference != TransitRoutingPreference.RECOMMENDED))
        ) throw ApiException.InvalidArgument()
        val version = regionDataVersion()?.takeIf(String::isNotBlank) ?: throw ApiException.RegionDataOutdated()
        if (!keyConfigured) throw ApiException.BaiduUnavailable(BaiduProblem.NO_KEY)
        val legs = consent.authorized {
            locations.zipWithNext { from, to ->
                currentCoroutineContext().ensureActive()
                if (from == to || (mode != TravelMode.TRANSIT && TourOptimizer.haversineMeters(from, to) < 1.0)) {
                    BackendRouteLeg(0.0, 0.0)
                } else {
                    val query = BaiduQuery(from, to, mode, transitRoutingPreference, departureTime)
                    // Include queue time. A cancelled search must not hold all subsequent plans hostage.
                    withTimeoutOrNull(15_000L) {
                        serial.withLock { search(query) }
                    } ?: throw ApiException.BaiduUnavailable(BaiduProblem.TIMEOUT)
                }
            }
        }
        return BackendRouteResponse(
            distanceMeters = legs.sumOf { it.distanceMeters },
            durationSeconds = legs.sumOf { it.durationSeconds },
            legs = legs,
            provider = MapProvider.BAIDU,
            coordinateSystem = CoordinateSystem.WGS84,
            regionDataVersion = version,
        )
    }
}
