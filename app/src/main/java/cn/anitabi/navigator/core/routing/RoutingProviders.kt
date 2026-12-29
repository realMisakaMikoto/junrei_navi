package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.AmapReason
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.QueryPause
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.routeProviders
import cn.anitabi.navigator.core.model.turnKindOf
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.RoutesApi
import cn.anitabi.navigator.ui.copy.RouteTextCopy
import java.time.OffsetDateTime
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface RoadRoutingProvider {
    suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
    ): TravelMatrix

    suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute
}

/** The provider that is asked to plan; every one of them is answered in WGS-84. */
data class RoutingProviderContext(
    val provider: MapProvider,
    val responseCoordinateSystem: CoordinateSystem = CoordinateSystem.WGS84,
) {
    companion object {
        val GOOGLE = RoutingProviderContext(MapProvider.GOOGLE)
        val AMAP = RoutingProviderContext(MapProvider.AMAP)
        val BAIDU = RoutingProviderContext(MapProvider.BAIDU)
        val TRANSITOUS = RoutingProviderContext(MapProvider.TRANSITOUS)
    }
}

interface ProviderAwareRoadRoutingProvider : RoadRoutingProvider {
    suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
    ): TravelMatrix

    /**
     * The same matrix for when the first point is only where the trip starts: nothing is asked about
     * getting back to it, so its column may stay unknown and reads as no route. Google bills 90
     * elements instead of 100 for a window of ten.
     */
    suspend fun matrixFromStart(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
    ): TravelMatrix = matrix(mode, points, objective, context)

    suspend fun directions(
        mode: TravelMode,
        points: List<GeoPoint>,
        context: RoutingProviderContext,
    ): RoadRoute
}

data class TravelMatrix(
    val durations: List<List<Double?>>,
    val distances: List<List<Double?>>,
)

data class RoadRoute(val segments: List<RoadRouteSegment>)

internal fun RoadRoute.toTourLegs(
    points: List<GeoPoint>,
    mode: TravelMode,
    destinationPointIds: List<String?>,
): List<TourLeg> =
    segments.mapIndexed { index, segment ->
        TourLeg(
            from = points[index],
            to = points[index + 1],
            mode = mode,
            geometry = segment.geometry,
            steps = segment.steps,
            distanceMeters = segment.distanceMeters,
            durationSeconds = segment.durationSeconds,
            source = segment.provider.routeSource(),
            provider = segment.provider,
            coordinateSystem = segment.coordinateSystem,
            destinationPointId = destinationPointIds.getOrNull(index),
            amapReason = segment.amapReason,
            baiduPause = segment.baiduPause,
        )
    }

data class RoadRouteSegment(
    val geometry: List<GeoPoint>,
    val steps: List<RouteStep>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val provider: MapProvider = MapProvider.GOOGLE,
    val coordinateSystem: CoordinateSystem = CoordinateSystem.WGS84,
    val amapReason: AmapReason? = null,
    val baiduPause: QueryPause? = null,
)

class BackendRoadRoutingProvider(private val api: RoutesApi) : ProviderAwareRoadRoutingProvider {
    override suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
    ): TravelMatrix = matrix(mode, points, objective, RoutingProviderContext.GOOGLE)

    override suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
    ): TravelMatrix = askMatrix(mode, points, objective, context, firstIsOriginOnly = false)

    override suspend fun matrixFromStart(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
    ): TravelMatrix = askMatrix(mode, points, objective, context, firstIsOriginOnly = true)

    private suspend fun askMatrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
        firstIsOriginOnly: Boolean,
    ): TravelMatrix {
        val response = api.matrix(
            mode = mode,
            coordinates = points,
            objective = objective,
            expectedProvider = context.provider,
            expectedCoordinateSystem = context.responseCoordinateSystem,
            firstIsOriginOnly = firstIsOriginOnly,
        )
        val durations = List(points.size) { MutableList<Double?>(points.size) { null } }
        val distances = List(points.size) { MutableList<Double?>(points.size) { null } }
        response.elements.forEach { element ->
            if (element.originIndex !in points.indices || element.destinationIndex !in points.indices) {
                throw ApiException.InvalidResponse(IllegalStateException("Matrix index is outside the request"))
            }
            if (element.status == "OK") {
                durations[element.originIndex][element.destinationIndex] = element.durationSeconds
                distances[element.originIndex][element.destinationIndex] = element.distanceMeters
            } else if (element.status != "UNREACHABLE") {
                throw ApiException.InvalidResponse(IllegalStateException("Unknown matrix element status"))
            }
        }
        points.indices.forEach { index ->
            durations[index][index] = 0.0
            distances[index][index] = 0.0
        }
        return TravelMatrix(durations, distances)
    }

    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute =
        directions(mode, points, RoutingProviderContext.GOOGLE)

    override suspend fun directions(
        mode: TravelMode,
        points: List<GeoPoint>,
        context: RoutingProviderContext,
    ): RoadRoute = api.route(
        mode = mode,
        locations = points,
        expectedProvider = context.provider,
        expectedCoordinateSystem = context.responseCoordinateSystem,
    ).toRoadRoute(points)
}

private fun BackendRouteResponse.toRoadRoute(points: List<GeoPoint>): RoadRoute {
    if (legs.size != points.size - 1) {
        throw ApiException.InvalidResponse(IllegalStateException("Route leg count does not match locations"))
    }
    return RoadRoute(
        legs.mapIndexed { index, leg ->
            val reason = amapReasons.getOrNull(index)
            leg.toRoadSegment(
                amapReason = reason,
                baiduPause = baiduPause.takeIf { reason?.relatesToPause == true },
                from = points[index],
                to = points[index + 1],
                provider = provider,
                coordinateSystem = coordinateSystem,
            )
        },
    )
}

private fun BackendRouteLeg.toRoadSegment(
    from: GeoPoint,
    to: GeoPoint,
    provider: MapProvider,
    coordinateSystem: CoordinateSystem,
    amapReason: AmapReason?,
    baiduPause: QueryPause?,
): RoadRouteSegment {
    val geometry = decodeGooglePolyline(encodedPolyline)
        .ifEmpty { steps.flatMap { decodeGooglePolyline(it.encodedPolyline) }.withoutConsecutiveDuplicates() }
    if (provider == MapProvider.BAIDU && (distanceMeters > 0.0 || durationSeconds > 0.0) && geometry.size < 2) {
        throw ApiException.InvalidResponse(
            IllegalStateException("Baidu road geometry is required for a nontrivial route"),
        )
    }
    return RoadRouteSegment(
        geometry = geometry.ifEmpty { if (provider == MapProvider.BAIDU) emptyList() else listOf(from, to) },
        steps = steps.map { step ->
            val stepGeometry = decodeGooglePolyline(step.encodedPolyline)
            RouteStep(
                instruction = step.instruction?.takeIf(String::isNotBlank) ?: roadInstruction(step.travelMode),
                distanceMeters = step.distanceMeters,
                durationSeconds = step.durationSeconds,
                coordinate = stepGeometry.firstOrNull(),
                turn = turnKindOf(step.maneuver),
            )
        },
        distanceMeters = distanceMeters,
        durationSeconds = durationSeconds,
        provider = provider,
        coordinateSystem = coordinateSystem,
        amapReason = amapReason,
        baiduPause = baiduPause,
    )
}

private fun roadInstruction(travelMode: String): String = when (travelMode) {
    "DRIVE" -> RouteTextCopy.DRIVE_ON
    "BICYCLE" -> RouteTextCopy.RIDE_ON
    "TRANSIT" -> RouteTextCopy.TAKE_TRANSIT
    else -> RouteTextCopy.WALK_ON
}

interface TransitJourneyProvider {
    suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney
}

interface ProviderAwareTransitJourneyProvider : TransitJourneyProvider {
    suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        context: RoutingProviderContext,
    ): TransitJourney
}

data class TransitJourneyQuery(
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val routingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    val transitTravelModes: Set<TransitTravelMode> = emptySet(),
) {
    init {
        require((departureTime == null) xor (arrivalTime == null)) {
            "Transit journey requires exactly one time anchor"
        }
    }
}

data class TransitJourney(
    val legs: List<TourLeg>,
    val departureTime: String,
    val arrivalTime: String,
)

class BackendTransitJourneyProvider(
    private val api: RoutesApi,
    /** Asked for only when a Chinese map service has planned a rail ride, since reading the table takes a moment. */
    private val chineseLines: () -> ChineseLineColors = { ChineseLineColors.NONE },
) : ProviderAwareTransitJourneyProvider {
    override suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
    ): TransitJourney = journey(from, to, query, RoutingProviderContext.GOOGLE)

    override suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        context: RoutingProviderContext,
    ): TransitJourney {
        val response = api.route(
            mode = TravelMode.TRANSIT,
            locations = listOf(from, to),
            departureTime = query.departureTime,
            arrivalTime = query.arrivalTime,
            transitRoutingPreference = query.routingPreference,
            transitTravelModes = query.transitTravelModes,
            expectedProvider = context.provider,
            expectedCoordinateSystem = context.responseCoordinateSystem,
            walkFallbackProvider = context.walkingContext().provider,
        )
        if (response.walkFallback) return response.toRoadRoute(listOf(from, to)).toWalkingJourney(from, to, query)
        val routeSteps = response.legs.flatMap(BackendRouteLeg::steps)
        val provider = response.provider
        val coordinateSystem = response.coordinateSystem
        val legs = if (routeSteps.isEmpty()) {
            if (
                from != to ||
                response.distanceMeters > 0.0 ||
                response.durationSeconds > 0.0 ||
                response.legs.any { it.distanceMeters > 0.0 || it.durationSeconds > 0.0 }
            ) {
                throw ApiException.InvalidResponse(
                    IllegalStateException("Nontrivial transit route contains no steps"),
                )
            }
            listOf(
                TourLeg(
                    from = from,
                    to = to,
                    mode = TravelMode.WALK,
                    geometry = decodeGooglePolyline(response.encodedPolyline).ifEmpty {
                        if (provider == MapProvider.BAIDU) emptyList() else listOf(from, to)
                    },
                    steps = emptyList(),
                    distanceMeters = response.distanceMeters,
                    durationSeconds = response.durationSeconds,
                    source = provider.routeSource(),
                    provider = provider,
                    coordinateSystem = coordinateSystem,
                ),
            )
        } else {
            if (provider == MapProvider.AMAP && routeSteps.all { it.encodedPolyline.isNullOrBlank() }) {
                throw ApiException.InvalidResponse(
                    IllegalStateException("AMap transit geometry is required for a nontrivial route"),
                )
            }
            // The caller is on the main thread, and the first look at the table reads it from the package.
            val stepLegs = withContext(Dispatchers.Default) {
                routeSteps.toTransitLegs(
                    journeyStart = from,
                    journeyEnd = to,
                    provider = provider,
                    coordinateSystem = coordinateSystem,
                    chineseLines = chineseLines,
                ).withJoinedWalks()
            }
            if (provider.fillsJourneyGaps()) stepLegs.withJourneyGapsFilled(from, to) else stepLegs
        }
        val (departureTime, arrivalTime) = resolveJourneyTimes(
            steps = routeSteps,
            query = query,
            durationSeconds = response.durationSeconds.roundToLong(),
        )
        val reason = response.amapReasons.singleOrNull()
        return TransitJourney(
            legs = if (reason == null) legs else legs.map { it.copy(amapReason = reason, baiduPause = response.baiduPause) },
            departureTime = formatTransitDepartureTime(departureTime),
            arrivalTime = formatTransitDepartureTime(arrivalTime),
        )
    }
}

/**
 * A walk is one leg however many turns it has. Google and AMap give every turn a step of its own, and
 * each of them as a leg would have to be reached by itself: one corner nobody came near would hold
 * back the ride or the place behind it.
 */
private fun List<TourLeg>.withJoinedWalks(): List<TourLeg> = fold(emptyList()) { legs, next ->
    val previous = legs.lastOrNull()
    if (previous?.mode == TravelMode.WALK && next.mode == TravelMode.WALK) {
        legs.dropLast(1) + previous.joinedWith(next)
    } else {
        legs + next
    }
}

/**
 * AMap and Baidu snap the trip to the road; the legs keep the places that were asked for, because
 * arriving is judged there. AMap also leaves out the time of its walks.
 */
private fun List<TourLeg>.withJourneyGapsFilled(from: GeoPoint, to: GeoPoint): List<TourLeg> = mapIndexed { index, leg ->
    leg.copy(
        from = if (index == 0) from else leg.from,
        to = if (index == lastIndex) to else leg.to,
        durationSeconds = leg.walkingSecondsOrOwn(),
    )
}

private fun MapProvider.fillsJourneyGaps(): Boolean = when (this) {
    MapProvider.AMAP, MapProvider.BAIDU -> true
    MapProvider.GOOGLE, MapProvider.TRANSITOUS -> false
}

/** AMap gives the walks inside a transit trip a length but no time, so that is worked out here. */
private fun TourLeg.walkingSecondsOrOwn(): Double =
    if (mode == TravelMode.WALK && durationSeconds == 0.0) {
        distanceMeters / AMAP_WALKING_METERS_PER_SECOND
    } else {
        durationSeconds
    }

private fun TourLeg.joinedWith(next: TourLeg): TourLeg = copy(
    to = next.to,
    geometry = (geometry + next.geometry).withoutConsecutiveDuplicates(),
    steps = steps + next.steps,
    distanceMeters = distanceMeters + next.distanceMeters,
    durationSeconds = durationSeconds + next.durationSeconds,
)

private fun resolveJourneyTimes(
    steps: List<BackendRouteStep>,
    query: TransitJourneyQuery,
    durationSeconds: Long,
): Pair<OffsetDateTime, OffsetDateTime> {
    val firstTransitIndex = steps.indexOfFirst { it.transit?.departureTime != null }
    val lastTransitIndex = steps.indexOfLast { it.transit?.arrivalTime != null }
    val derivedDeparture = firstTransitIndex.takeIf { it >= 0 }?.let { index ->
        parseOffsetDateTime(steps[index].transit?.departureTime)?.minusSeconds(
            steps.take(index).sumOf { it.durationSeconds }.roundToLong(),
        )
    }
    val derivedArrival = lastTransitIndex.takeIf { it >= 0 }?.let { index ->
        parseOffsetDateTime(steps[index].transit?.arrivalTime)?.plusSeconds(
            steps.drop(index + 1).sumOf { it.durationSeconds }.roundToLong(),
        )
    }
    val requestedDeparture = parseOffsetDateTime(query.departureTime)
    val requestedArrival = parseOffsetDateTime(query.arrivalTime)
    val departure = derivedDeparture
        ?: requestedDeparture
        ?: requireNotNull(requestedArrival).minusSeconds(durationSeconds)
    val arrival = derivedArrival
        ?.takeUnless { it.isBefore(departure) }
        ?: requestedArrival
        ?: departure.plusSeconds(durationSeconds)
    return departure to arrival
}

private fun parseOffsetDateTime(value: String?): OffsetDateTime? = value?.let { raw ->
    runCatching { OffsetDateTime.parse(raw) }.getOrNull()
}

private fun List<BackendRouteStep>.toTransitLegs(
    journeyStart: GeoPoint,
    journeyEnd: GeoPoint,
    provider: MapProvider,
    coordinateSystem: CoordinateSystem,
    chineseLines: () -> ChineseLineColors,
): List<TourLeg> {
    val shapes = map { decodeGooglePolyline(it.encodedPolyline) }
    var cursor = journeyStart
    return mapIndexed { index, step ->
        val decoded = shapes[index]
        val needsRealGeometry = provider == MapProvider.BAIDU && (
            step.travelMode == "TRANSIT" ||
                step.travelMode == "WALK" && (step.distanceMeters > 0.0 || step.durationSeconds > 0.0)
            )
        if (needsRealGeometry && decoded.size < 2) {
            throw ApiException.InvalidResponse(
                IllegalStateException("Baidu transit and nontrivial walk steps require real geometry"),
            )
        }
        val from = decoded.firstOrNull() ?: cursor
        // A step without a shape runs to where the next one begins.
        val to = decoded.lastOrNull()
            ?: shapes.drop(index + 1).firstNotNullOfOrNull { it.firstOrNull() }
            ?: journeyEnd
        cursor = to
        val transit = step.transit
        val named = transit?.lineOf(provider)
        val line = named?.line
        val direction = named?.direction
        val instruction = step.instruction?.takeIf(String::isNotBlank) ?: when {
            step.travelMode == "DRIVE" -> RouteTextCopy.TAXI_TO_NEXT
            transit == null -> RouteTextCopy.WALK_TO_NEXT
            line != null && direction != null -> RouteTextCopy.towards(line, direction)
            line != null -> RouteTextCopy.take(line)
            else -> RouteTextCopy.TAKE_TRANSIT
        }
        TourLeg(
            from = from,
            to = to,
            mode = step.travelMode.toTravelMode(),
            geometry = decoded.ifEmpty {
                if (provider == MapProvider.BAIDU) emptyList() else listOf(from, to).withoutConsecutiveDuplicates()
            },
            steps = listOf(RouteStep(instruction, step.distanceMeters, step.durationSeconds, from, turnKindOf(step.maneuver))),
            distanceMeters = step.distanceMeters,
            durationSeconds = step.durationSeconds,
            source = provider.routeSource(),
            provider = provider,
            coordinateSystem = coordinateSystem,
            transit = transit?.let {
                val colors = lineColorsOf(it.lineColor, it.lineTextColor) ?: when (provider) {
                    MapProvider.AMAP, MapProvider.BAIDU -> line?.takeIf { _ -> it.isOnRails() }
                        ?.let { name -> chineseLines().colorOf(name, from, to) }
                        ?.let(::LineColors)
                    MapProvider.GOOGLE, MapProvider.TRANSITOUS -> null
                }
                it.toRide(LineName(line, direction), colors, vehicleMode = it.vehicleType ?: step.travelMode)
            },
        )
    }
}

/** AMap's and Baidu's buses have numbers as well, and those say nothing of a metro line. */
private fun BackendTransitDetails.isOnRails(): Boolean = vehicleType != null && vehicleType != "BUS"

/** The line and the end it runs to; mainland map services write both ends into the name. */
private fun BackendTransitDetails.lineOf(provider: MapProvider): LineName {
    val name = lineOnSigns(lineShortName, lineName)
    val named = if (name == null) LineName(null, null) else when (provider) {
        MapProvider.AMAP, MapProvider.BAIDU -> chineseLineName(name)
        MapProvider.GOOGLE, MapProvider.TRANSITOUS -> LineName(name, null)
    }
    return named.copy(direction = headsign?.takeIf(String::isNotBlank) ?: named.direction)
}

private fun String.toTravelMode(): TravelMode = when (this) {
    "DRIVE" -> TravelMode.DRIVE
    "BICYCLE" -> TravelMode.BIKE
    "WALK" -> TravelMode.WALK
    "TRANSIT" -> TravelMode.TRANSIT
    else -> throw ApiException.InvalidResponse(IllegalStateException("Unknown travel mode"))
}

private fun decodeGooglePolyline(encoded: String?): List<GeoPoint> = encoded
    ?.takeIf(String::isNotBlank)
    ?.let { value ->
        runCatching { PolylineDecoder.decode(value, precision = 5) }
            .getOrElse { throw ApiException.InvalidResponse(it) }
    }
    .orEmpty()

private fun List<GeoPoint>.withoutConsecutiveDuplicates(): List<GeoPoint> = buildList {
    this@withoutConsecutiveDuplicates.forEach { point ->
        if (lastOrNull() != point) add(point)
    }
}

fun MapProvider.routeSource(): String = when (this) {
    MapProvider.GOOGLE -> GOOGLE_ROUTES_SOURCE
    MapProvider.AMAP -> AMAP_WEB_SERVICE_SOURCE
    MapProvider.BAIDU -> BAIDU_SOURCE
    MapProvider.TRANSITOUS -> TRANSITOUS_SOURCE
}

/** The credit lines shown under a planned route. Transitous asks for its own and its data sources'. */
fun MapProvider.routeAttribution(): List<String> = when (this) {
    MapProvider.GOOGLE -> listOf(GOOGLE_ROUTES_SOURCE, "Google")
    MapProvider.AMAP -> listOf(AMAP_WEB_SERVICE_SOURCE, "AMap")
    MapProvider.BAIDU -> listOf(BAIDU_SOURCE, "百度地图")
    MapProvider.TRANSITOUS -> listOf(TRANSITOUS_SOURCE, TRANSITOUS_ATTRIBUTION)
}

internal fun List<TourLeg>.routeAttribution(fallback: MapProvider): List<String> =
    routeProviders(fallback).flatMap { it.routeAttribution() }

/** The server asks Google in more than one way and does not say which, so only Google is named. */
const val GOOGLE_ROUTES_SOURCE = "Google Maps"
const val AMAP_WEB_SERVICE_SOURCE = "AMap Web Service"
const val BAIDU_SOURCE = "Baidu Maps Android SDK"

/** The pace of AMap's own walking routes. */
private const val AMAP_WALKING_METERS_PER_SECOND = 1.25
const val TRANSITOUS_SOURCE = "Transitous"
const val TRANSITOUS_ATTRIBUTION = RouteTextCopy.TRANSITOUS_CREDIT
