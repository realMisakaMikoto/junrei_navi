package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.geo.Gcj02
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.PolylineEncoder
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

private const val MAX_INSTRUCTION_LENGTH = 512
private const val MAX_MANEUVER_LENGTH = 128

/** A leg together with its points, so that the whole route's shape need not be decoded again. */
internal data class ShapedLeg(val leg: BackendRouteLeg, val points: List<GeoPoint>)

private data class ShapedStep(val step: BackendRouteStep, val points: List<GeoPoint>)

/** Reads the first path of a driving, walking or cycling answer. */
internal fun readAmapRoad(payload: JsonObject, mode: TravelMode): ShapedLeg {
    val paths = payload["route"].requireObject()["paths"].requireArray()
    val path = (paths.firstOrNull() ?: throw ApiException.NoRoute()).requireObject()
    val distance = path["distance"].requireAmapAmount()
    // Cycling is the one answer that gives its time outside "cost".
    val duration = if (mode == TravelMode.BIKE) path["duration"] else path["cost"].requireObject()["duration"]
    return shapedLeg(distance, duration.requireAmapAmount(), path["steps"].requireArray().map { readRoadStep(it, mode) })
}

/** Reads the first trip of a public transport answer. A trip without any ride is no trip here. */
internal fun readAmapTransit(payload: JsonObject): ShapedLeg {
    val transits = payload["route"].requireObject()["transits"].requireArray()
    val transit = (transits.firstOrNull() ?: throw ApiException.NoRoute()).requireObject()
    val distance = transit["distance"].requireAmapAmount()
    val duration = transit["cost"].requireObject()["duration"].requireAmapAmount()
    val steps = transit["segments"].requireArray().flatMap { value ->
        val segment = value.requireObject()
        readWalking(segment["walking"]) + readBus(segment["bus"]) +
            listOfNotNull(readRailway(segment["railway"]), readTaxi(segment["taxi"]))
    }
    if (steps.none { it.step.travelMode == TravelMode.TRANSIT.wireName }) throw ApiException.NoRoute()
    return shapedLeg(distance, duration, steps)
}

internal fun joinAmapLegs(legs: List<ShapedLeg>): ProviderRoute = ProviderRoute(
    distanceMeters = legs.sumOf { it.leg.distanceMeters },
    durationSeconds = legs.sumOf { it.leg.durationSeconds },
    encodedPolyline = legs.map(ShapedLeg::points).joinedShape().encodedOrNull(),
    legs = legs.map(ShapedLeg::leg),
)

private fun shapedLeg(distance: Double, duration: Double, steps: List<ShapedStep>): ShapedLeg {
    val points = steps.map(ShapedStep::points).joinedShape()
    if ((distance > 0.0 || duration > 0.0) && points.size < 2) throw unexpectedAnswer()
    return ShapedLeg(BackendRouteLeg(distance, duration, points.encodedOrNull(), steps.map(ShapedStep::step)), points)
}

private fun readRoadStep(value: JsonElement, mode: TravelMode): ShapedStep {
    val step = value.requireObject()
    val navigation = step["navi"].objectOrNull()
    val maneuver = step.firstOf("action", "assistant_action") ?: navigation?.firstOf("action", "assistant_action")
    return shapedStep(
        mode = mode,
        distance = step.firstOf("step_distance", "distance").amapAmountOrNull() ?: 0.0,
        duration = (step.costDuration() ?: step["duration"]).amapAmountOrNull() ?: 0.0,
        polyline = step["polyline"],
        instruction = step["instruction"].labelOrNull(MAX_INSTRUCTION_LENGTH),
        maneuver = maneuver.labelOrNull(MAX_MANEUVER_LENGTH),
    )
}

private fun readWalking(value: JsonElement?): List<ShapedStep> {
    val walking = value.filledObjectOrNull() ?: return emptyList()
    val steps = (walking["steps"] as? JsonArray).orEmpty()
    if (steps.isNotEmpty()) return steps.map { readRoadStep(it, TravelMode.WALK) }
    val distance = walking["distance"].amapAmountOrNull() ?: 0.0
    val duration = walking.duration()
    if (distance == 0.0 && duration == 0.0) return emptyList()
    return listOf(shapedStep(TravelMode.WALK, distance, duration, polyline = null))
}

private fun readBus(value: JsonElement?): List<ShapedStep> {
    val bus = value.filledObjectOrNull() ?: return emptyList()
    return bus["buslines"].requireArray().map { lineValue ->
        val line = lineValue.requireObject()
        val transit = BackendTransitDetails(
            departureStop = line.firstOf("departure_stop", "start_stop").stopName(),
            arrivalStop = line.firstOf("arrival_stop", "end_stop").stopName(),
            lineName = line["name"].labelOrNull(),
            vehicleType = line["type"].labelOrNull(MAX_MANEUVER_LENGTH)?.let(::amapVehicleType),
        )
        readRide(line, line.duration(), transit)
    }
}

private fun readRailway(value: JsonElement?): ShapedStep? {
    val railway = value.filledObjectOrNull() ?: return null
    val duration = railway.firstOf("duration") ?: railway.costDuration() ?: railway["time"]
    val transit = BackendTransitDetails(
        departureStop = railway["departure_stop"].stopName(),
        arrivalStop = railway["arrival_stop"].stopName(),
        lineName = railway["trip"].labelOrNull(),
        vehicleType = "TRAIN",
    )
    return readRide(railway, duration.amapAmountOrNull() ?: 0.0, transit)
}

private fun readTaxi(value: JsonElement?): ShapedStep? {
    val taxi = value.filledObjectOrNull() ?: return null
    return shapedStep(TravelMode.DRIVE, taxi["distance"].amapAmountOrNull() ?: 0.0, taxi.duration(), taxi["polyline"])
}

private fun readRide(ride: JsonObject, duration: Double, transit: BackendTransitDetails): ShapedStep = shapedStep(
    mode = TravelMode.TRANSIT,
    distance = ride["distance"].amapAmountOrNull() ?: 0.0,
    duration = duration,
    polyline = ride["polyline"],
    transit = transit.takeUnless { it == BackendTransitDetails() },
)

private fun shapedStep(
    mode: TravelMode,
    distance: Double,
    duration: Double,
    polyline: JsonElement?,
    instruction: String? = null,
    maneuver: String? = null,
    transit: BackendTransitDetails? = null,
): ShapedStep {
    val points = polyline.amapShape()
    val step = BackendRouteStep(
        travelMode = mode.wireName,
        distanceMeters = distance,
        durationSeconds = duration,
        encodedPolyline = points.encodedOrNull(),
        instruction = instruction,
        maneuver = maneuver,
        transit = transit,
    )
    return ShapedStep(step, points)
}

private fun JsonObject.duration(): Double = (firstOf("duration") ?: costDuration()).amapAmountOrNull() ?: 0.0

private fun JsonObject.costDuration(): JsonElement? = get("cost").objectOrNull()?.firstOf("duration")

/** AMap leaves out what a trip does not have as an empty object, an empty list or not at all. */
private fun JsonElement?.filledObjectOrNull(): JsonObject? = objectOrNull()?.takeIf { it.isNotEmpty() }

private fun JsonElement?.stopName(): String? = objectOrNull()?.get("name").labelOrNull()

private fun amapVehicleType(type: String): String? = when {
    "地铁" in type -> "SUBWAY"
    // Not 电车 alone: a 无轨电车 is a bus with wires above it.
    "有轨电车" in type -> "TRAM"
    "轻轨" in type || "磁悬浮" in type -> "LIGHT_RAIL"
    "铁路" in type || "火车" in type || "高铁" in type -> "TRAIN"
    "公交" in type || "巴士" in type || type.contains("bus", ignoreCase = true) -> "BUS"
    else -> null
}

/** AMap draws in GCJ-02. Its public transport answers wrap the shape in an object of its own. */
private fun JsonElement?.amapShape(): List<GeoPoint> {
    val value = if (this is JsonObject) this["polyline"] else this
    if (value == null || value is JsonNull) return emptyList()
    val text = value.stringOrNull() ?: throw unexpectedAnswer()
    if (text.isEmpty()) return emptyList()
    return text.split(";").map { Gcj02.toWgs84(parseAmapPair(it)) }
}

private fun List<List<GeoPoint>>.joinedShape(): List<GeoPoint> = flatten().let { points ->
    points.filterIndexed { index, point -> index == 0 || point != points[index - 1] }
}

private fun List<GeoPoint>.encodedOrNull(): String? = takeIf { it.isNotEmpty() }?.let { PolylineEncoder.encode(it) }
