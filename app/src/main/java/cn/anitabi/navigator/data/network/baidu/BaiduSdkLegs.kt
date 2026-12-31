package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.PolylineEncoder
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.BackendTransitStop
import com.baidu.mapapi.model.LatLng
import com.baidu.mapapi.search.core.BusInfo
import com.baidu.mapapi.search.core.RouteLine
import com.baidu.mapapi.search.core.RouteStep
import com.baidu.mapapi.search.core.SearchResult
import com.baidu.mapapi.search.core.TransitBaseInfo
import com.baidu.mapapi.search.route.BikingRouteLine
import com.baidu.mapapi.search.route.BikingRouteResult
import com.baidu.mapapi.search.route.DrivingRouteLine
import com.baidu.mapapi.search.route.DrivingRouteResult
import com.baidu.mapapi.search.route.MassTransitRouteLine
import com.baidu.mapapi.search.route.MassTransitRouteLine.TransitStep
import com.baidu.mapapi.search.route.MassTransitRouteLine.TransitStep.StepVehicleInfoType
import com.baidu.mapapi.search.route.MassTransitRouteResult
import com.baidu.mapapi.search.route.WalkingRouteLine
import com.baidu.mapapi.search.route.WalkingRouteResult
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** SDK shapes use BD-09 latitude/longitude. Only WGS-84 enters the existing route model. */
private fun LatLng.wgs84(): GeoPoint = Bd09.toWgs84(GeoPoint(latitude, longitude))

private val tags = Regex("<[^>]*>")
private fun String?.label(): String? = this?.replace(tags, "")?.replace("&nbsp;", " ")?.trim()?.takeIf { it.isNotEmpty() }

/** Installed by a single instrumented request only. No second query or global response cache. */
internal typealias WalkingReview = (WalkingRouteLine, List<BaiduPart>, BackendRouteLeg) -> Unit

internal fun SearchResult.leg(
    query: BaiduQuery, status: ((String) -> Unit)? = null, review: WalkingReview? = null,
): BackendRouteLeg {
    val lines = when (this) {
        is WalkingRouteResult -> routeLines
        is DrivingRouteResult -> routeLines
        is BikingRouteResult -> routeLines
        is MassTransitRouteResult -> routeLines
        else -> null
    }.orEmpty()
    val sameCity = (this as? MassTransitRouteResult)?.sameCity()
    status?.invoke("alternatives=" + lines.size + " sameCity=" + sameCity)
    for (line in lines) {
        // Never combine disconnected fragments of different alternatives.
        try {
            return line.leg(query, sameCity, status, review)
        } catch (invalid: IllegalArgumentException) {
            val at = invalid.stackTrace.firstOrNull { it.fileName == "BaiduSdkLegs.kt" }
            status?.invoke("invalidLine=" + at?.lineNumber)
            continue
        }
    }
    throw ApiException.NoRoute()
}

private fun MassTransitRouteResult.sameCity(): Boolean? {
    val from = origin ?: return null
    val to = destination ?: return null
    if (from.cityId > 0 && to.cityId > 0) return from.cityId == to.cityId
    val start = from.cityName.label() ?: return null
    val end = to.cityName.label() ?: return null
    return start == end
}

/** MassTransit groups alternatives within a city, consecutive substeps between cities. */
internal fun <T> transitSteps(groups: List<List<T>>, sameCity: Boolean?): List<T> {
    require(groups.all { it.isNotEmpty() })
    return when (sameCity) {
        true -> groups.map { it.first() }
        false -> groups.flatten()
        null -> groups.map { it.single() }
    }
}

private fun RouteLine<*>.leg(
    query: BaiduQuery, sameCity: Boolean?, status: ((String) -> Unit)?, review: WalkingReview?,
): BackendRouteLeg {
    val steps = if (this is MassTransitRouteLine) {
        val parts = transitSteps(newSteps.orEmpty(), sameCity).ifEmpty { allStep.orEmpty() }
        var earliest = query.departureTime?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
        parts.map { section ->
            val part = section.transitPart(earliest?.toString())
            earliest = if (part.ride == null) {
                earliest?.plusSeconds(part.seconds.toLong())
            } else {
                // A missing timetable breaks the proof of reachability for all later transfers.
                part.ride.arrivalTime?.let { OffsetDateTime.parse(it) }
            }
            part
        }
    } else {
        allStep.orEmpty().map { it.roadPart(query.mode) }
    }
    status?.invoke("lineMetres=" + distance + " lineSeconds=" + duration + " parts=" + steps.size +
        " shortShapes=" + steps.count { it.path.size < 2 } + " negative=" + steps.count { it.metres < 0 || it.seconds < 0 })
    if (status != null) {
        steps.filter { it.path.distinct().size < 2 || it.metres < 0 || it.seconds < 0 }.take(4).forEach {
            status("sparse=" + it.mode + " metres=" + it.metres + " seconds=" + it.seconds + " points=" + it.path.size)
        }
    }
    val result = sdkLeg(distance, duration, steps)
    if (this is WalkingRouteLine) review?.invoke(this, steps, result)
    return result
}

internal data class BaiduPart(
    val mode: TravelMode,
    val metres: Int,
    val seconds: Int,
    val path: List<GeoPoint>,
    val text: String?,
    val ride: BackendTransitDetails? = null,
)

private fun RouteStep.roadPart(mode: TravelMode): BaiduPart {
    val (instruction, entry, end) = when (this) {
        is WalkingRouteLine.WalkingStep -> Triple(instructions, entrance, exit)
        is DrivingRouteLine.DrivingStep -> Triple(instructions, entrance, exit)
        is BikingRouteLine.BikingStep -> Triple(instructions, entrance, exit)
        else -> throw IllegalArgumentException("Unknown road step")
    }
    val path = roadShape(wayPoints.orEmpty().map { it.wgs84() }, entry?.location?.wgs84(), end?.location?.wgs84(), distance)
    return BaiduPart(mode, distance, duration, path, instruction.label())
}

/**
 * A straight walking step can carry just one waypoint. Its RouteNodes belong to that same
 * SDK step. Never fill a missing shape with the requested endpoints of the whole trip.
 */
internal fun roadShape(
    points: List<GeoPoint>,
    entrance: GeoPoint?,
    exit: GeoPoint?,
    metres: Int,
): List<GeoPoint> {
    if (points.isEmpty() || metres <= 0) return points
    val limit = metres * 1.2 + 5
    fun near(a: GeoPoint, b: GeoPoint) = TourOptimizer.haversineMeters(a, b) <= limit
    val path = buildList {
        if (entrance != null && entrance != points.first() && near(entrance, points.first())) add(entrance)
        addAll(points)
        if (exit != null && exit != points.last() && near(exit, points.last())) add(exit)
    }
    // An invalid node must not turn a short step into a detour or reverse an existing shape.
    return if (path.zipWithNext().sumOf { (a, b) -> TourOptimizer.haversineMeters(a, b) } <= limit) path else points
}

private fun TransitStep.transitPart(departure: String?): BaiduPart {
    val mode = when (vehileType) {
        StepVehicleInfoType.ESTEP_WALK -> TravelMode.WALK
        StepVehicleInfoType.ESTEP_DRIVING -> TravelMode.DRIVE
        else -> TravelMode.TRANSIT
    }
    val ride = when (vehileType) {
        StepVehicleInfoType.ESTEP_BUS -> requireNotNull(busInfo).details(busVehicle(busInfo.name), departure)
        StepVehicleInfoType.ESTEP_TRAIN -> requireNotNull(trainInfo).details("TRAIN", departure)
        StepVehicleInfoType.ESTEP_COACH -> requireNotNull(coachInfo).details("BUS", departure)
        StepVehicleInfoType.ESTEP_PLANE -> requireNotNull(planeInfo).details("AIRPLANE", departure)
        StepVehicleInfoType.ESTEP_WALK, StepVehicleInfoType.ESTEP_DRIVING -> null
        else -> throw IllegalArgumentException("Unknown transit section")
    }
    return BaiduPart(mode, distance, duration, wayPoints.orEmpty().map { it.wgs84() }, instructions.label(), ride)
}

private fun busVehicle(name: String?): String = when {
    name == null -> "BUS"
    "地铁" in name || "轨道交通" in name -> "SUBWAY"
    "轻轨" in name || "有轨电车" in name -> "LIGHT_RAIL"
    "轮渡" in name || "渡轮" in name -> "FERRY"
    else -> "BUS"
}

private fun TransitBaseInfo.details(vehicle: String, requested: String?): BackendTransitDetails {
    val from = departureStation.label()
    val to = arriveStation.label()
    val bus = this as? BusInfo
    val count = bus?.stopNum?.takeIf { it > 0 }
    val stops = bus?.passStopInfoList.orEmpty().mapNotNull { station ->
        val name = station.title.label() ?: return@mapNotNull null
        BackendTransitStop(name, coordinate = runCatching { station.location?.wgs84() }.getOrNull())
    }
    val times = sdkRideTimes(departureTime, arriveTime, requested)
    return BackendTransitDetails(
        departureStop = from,
        arrivalStop = to,
        lineName = name.label(),
        headsign = bus?.directText.label(),
        vehicleType = vehicle,
        departureTime = times?.first,
        arrivalTime = times?.second,
        stopCount = count,
        stops = intermediateStops(from, to, count, stops),
    )
}

/** Some SDK responses include the endpoints, others only the stops in between. */
internal fun intermediateStops(
    from: String?,
    to: String?,
    count: Int?,
    stops: List<BackendTransitStop>,
): List<BackendTransitStop> {
    if (stops.isEmpty()) return emptyList()
    val start = if (from != null && stops.first().name == from) 1 else 0
    val end = if (to != null && stops.last().name == to) stops.lastIndex else stops.size
    if (start >= end || (count != null && end - start != count - 1)) return emptyList()
    return stops.subList(start, end)
}

/** A time of day alone may be a service window. Only a dated and reachable ride has a countdown. */
internal fun sdkRideTimes(leaves: String?, arrives: String?, requested: String?): Pair<String, String>? {
    fun dated(value: String?): OffsetDateTime? {
        val raw = value?.trim()?.replace(' ', 'T') ?: return null
        return runCatching { OffsetDateTime.parse(raw) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(raw).atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime() }.getOrNull()
    }
    val start = dated(leaves) ?: return null
    val end = dated(arrives) ?: return null
    val earliest = dated(requested) ?: return null
    if (start.isBefore(earliest) || !end.isAfter(start)) return null
    return start.toString() to end.toString()
}

internal fun sdkLeg(metres: Int, seconds: Int, parts: List<BaiduPart>): BackendRouteLeg {
    require(metres > 0 && seconds > 0 && parts.isNotEmpty())
    val geometry = mutableListOf<GeoPoint>()
    val steps = parts.mapIndexed { index, part ->
        require(part.metres >= 0 && part.seconds >= 0)
        if (part.mode == TravelMode.TRANSIT || part.metres > 0 || part.seconds > 0) {
            require(part.path.size >= 2 && part.path.any { it != part.path.first() })
        }
        for (point in part.path) if (geometry.lastOrNull() != point) geometry.add(point)
        val maneuver = if (part.ride == null) {
            roadTurn(part.path, parts.getOrNull(index + 1)?.path, turnHint(part.mode, null, part.text))
        } else null
        BackendRouteStep(
            travelMode = if (part.mode == TravelMode.BIKE) "BICYCLE" else part.mode.name,
            distanceMeters = part.metres.toDouble(),
            durationSeconds = part.seconds.toDouble(),
            encodedPolyline = part.path.takeIf { it.isNotEmpty() }?.let { PolylineEncoder.encode(it) },
            instruction = part.text,
            maneuver = maneuver,
            transit = part.ride,
        )
    }
    require(geometry.size >= 2)
    return BackendRouteLeg(metres.toDouble(), seconds.toDouble(), PolylineEncoder.encode(geometry), steps)
}
