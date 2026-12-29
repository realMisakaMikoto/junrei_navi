package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.model.AmapReason
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.mapProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.data.network.backend.RoutesApi
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TRANSIT_MILLIS = 10_000L
private const val SHORT_WALK_MILLIS = 4_000L
private const val ROAD_MILLIS = 8_000L
private const val LONG_ROAD_MILLIS = 12_000L
private const val AMAP_MILLIS = 8_000L
private const val MAX_ROUTE_MILLIS = SHORT_WALK_MILLIS + TRANSIT_MILLIS + AMAP_MILLIS

private fun MapFailure.amapReason(): AmapReason = when (kind) {
    MapFailure.Kind.CHECK -> throw StopBaidu()
    MapFailure.Kind.REFUSED -> AmapReason.REFUSED
    MapFailure.Kind.NO_ROUTE -> AmapReason.NO_ROUTE
    MapFailure.Kind.CHANGED -> AmapReason.INVALID_ROUTE
    MapFailure.Kind.PAUSED -> if (detail == MapFailure.Detail.DAILY_LIMIT) AmapReason.DAILY_LIMIT else AmapReason.COOLDOWN
    MapFailure.Kind.UNAVAILABLE -> when (detail) {
        MapFailure.Detail.TIMEOUT -> AmapReason.TIMEOUT
        MapFailure.Detail.CONNECTION -> AmapReason.CONNECTION
        MapFailure.Detail.DNS -> AmapReason.DNS
        MapFailure.Detail.SECURE_CONNECTION -> AmapReason.SECURE_CONNECTION
        else -> AmapReason.UNAVAILABLE
    }
}

private class RoadBatchFailed(val reasons: List<AmapReason>) : Exception()

/** Only the official service participates. Matrix, Google and Japanese transit stay on the project API. */
internal class OfficialRoutesApi(
    private val server: RoutesApi,
    private val transport: MapTransport,
    private val verification: BaiduVerification,
    private val regionVersion: () -> String?,
    private val classify: (GeoPoint) -> TerritoryRegion?,
    private val official: () -> Boolean,
    private val enabled: () -> Boolean,
    private val limit: MapLimit = MapLimit(2, 300),
    private val now: () -> Instant = Instant::now,
) : RoutesApi by server {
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
        if (expectedProvider != MapProvider.AMAP) {
            return server.route(
                mode, locations, departureTime, arrivalTime, transitRoutingPreference, transitTravelModes,
                expectedProvider, expectedCoordinateSystem, walkFallbackProvider,
            )
        }
        val transit = mode == TravelMode.TRANSIT
        if (locations.size !in 2..12 || transit && locations.size != 2 ||
            arrivalTime != null || transitTravelModes.isNotEmpty() ||
            !transit && (departureTime != null || transitRoutingPreference != TransitRoutingPreference.RECOMMENDED ||
                walkFallbackProvider != null) || expectedCoordinateSystem != CoordinateSystem.WGS84
        ) throw ApiException.InvalidArgument()
        val departure = try {
            departureTime?.let(Instant::parse) ?: now()
        } catch (_: DateTimeParseException) {
            throw ApiException.InvalidArgument()
        }

        return withContext(Dispatchers.Default) {
            val version = regionVersion()?.takeIf(String::isNotBlank) ?: throw ApiException.RegionDataOutdated()
            for (point in locations) {
                val region = classify(point) ?: throw ApiException.RegionUnresolved()
                if (region.mapProvider != MapProvider.AMAP) throw ApiException.MixedMapProviders()
            }
            val navigation = currentCoroutineContext()[RerouteCheck]
            fun current() = official() && navigation?.stillCurrent() != false
            val session = BaiduSession(
                BaiduTask.route(mode, locations.first(), locations.last(), navigation != null),
                transport, limit, verification, { current() && enabled() },
            )
            fun all(reason: AmapReason) = List(locations.size - 1) { reason }
            suspend fun amap(reasons: List<AmapReason>): BackendRouteResponse {
                currentCoroutineContext().ensureActive()
                if (!current()) throw StopBaidu()
                if (regionVersion() != version) throw ApiException.RegionDataOutdated()
                val pause = if (reasons.any { it.relatesToPause }) limit.pause() else null
                // The phone owns the walk decision. No second Baidu lookup or walk on an older server.
                return withTimeoutOrNull(minOf(AMAP_MILLIS, MAX_ROUTE_MILLIS - session.elapsed())) {
                    server.route(
                        mode, locations, departureTime, arrivalTime, transitRoutingPreference, transitTravelModes,
                        MapProvider.AMAP, CoordinateSystem.WGS84, walkFallbackProvider = null,
                    ).also { if (!current()) throw StopBaidu() }.copy(amapReasons = reasons, baiduPause = pause)
                } ?: throw ApiException.UpstreamUnavailable()
            }
            when (transitRoutingPreference) {
                TransitRoutingPreference.LESS_WALKING -> return@withContext amap(all(AmapReason.LESS_WALKING))
                TransitRoutingPreference.FEWER_TRANSFERS -> return@withContext amap(all(AmapReason.FEWER_TRANSFERS))
                TransitRoutingPreference.RECOMMENDED -> Unit
            }
            if (!enabled()) return@withContext amap(all(AmapReason.DISABLED))
            val shortHop = transit && walkFallbackProvider == MapProvider.AMAP && pathLength(locations) <= 400.0
            var walk: BackendRouteResponse? = null
            val reasons = try {
                if (shortHop) {
                    session.budget = SHORT_WALK_MILLIS
                    walk = try {
                        road(TravelMode.WALK, locations, departure, session, version).copy(walkFallback = true)
                    } catch (e: MapFailure) {
                        if (e.kind == MapFailure.Kind.PAUSED || e.kind == MapFailure.Kind.REFUSED) throw e
                        null
                    }
                    if (walk != null && walk.distanceMeters <= 600) {
                        session.checkActive()
                        return@withContext walk
                    }
                }
                val answer = if (transit) {
                    session.budget = session.elapsed() + TRANSIT_MILLIS
                    val url = baiduRoute(mode, locations.first(), locations.last(), departure)
                    val leg = transitLeg(session.get(url), locations.first(), locations.last(), session::get)
                    routeOf(listOf(leg), version)
                } else {
                    val long = locations.size >= 8 || mode != TravelMode.DRIVE && pathLength(locations) >= 300_000
                    session.budget = if (long) LONG_ROAD_MILLIS else ROAD_MILLIS
                    road(mode, locations, departure, session, version)
                }
                session.checkActive()
                return@withContext answer
            } catch (_: ChoseAmap) {
                all(AmapReason.USER_CHOICE)
            } catch (failure: RoadBatchFailed) {
                failure.reasons
            } catch (failure: MapFailure) {
                all(failure.amapReason())
            } catch (_: IllegalArgumentException) {
                all(AmapReason.INVALID_ROUTE)
            }
            try {
                amap(reasons)
            } catch (noRide: ApiException.NoRoute) {
                // TourPlanner handles the remaining case, asking for a walk only after NO_ROUTE.
                walk ?: throw noRide
            }
        }
    }

    private suspend fun road(
        mode: TravelMode,
        locations: List<GeoPoint>,
        departure: Instant,
        session: BaiduSession,
        version: String,
    ): BackendRouteResponse {
        val pairs = locations.zipWithNext()
        val legs = mutableListOf<BaiduLeg>()
        for (batch in pairs.chunked(2)) {
            // Wait for both outcomes before deciding to fall back. A pending check takes priority
            // even when its sibling failed first. Cancellation still cancels both network calls.
            val answers = coroutineScope {
                batch.map { (from, to) ->
                    async {
                        try {
                            if (sameBaiduStop(from, to)) {
                                return@async Result.success(BaiduLeg(BackendRouteLeg(0.0, 0.0), emptyList()))
                            }
                            val url = baiduRoute(mode, from, to, departure)
                            Result.success(roadLeg(session.get(url), mode, MAX_POINTS / pairs.size))
                        } catch (failure: MapFailure) {
                            Result.failure(failure)
                        } catch (_: IllegalArgumentException) {
                            Result.failure(MapFailure())
                        }
                    }
                }.awaitAll()
            }
            if (pairs.size > 1 && answers.any { it.isFailure }) {
                // A road request switches as a whole. Name just the failed pair(s) as the cause.
                throw RoadBatchFailed(List(pairs.size) { index ->
                    val failure = answers.getOrNull(index - legs.size)?.exceptionOrNull() as? MapFailure
                    failure?.amapReason() ?: AmapReason.SAME_REQUEST
                })
            }
            answers.forEach { legs.add(it.getOrThrow()) }
        }
        return routeOf(legs, version)
    }
}
