package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.geo.Gcj02
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.PolylineEncoder
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

private const val MAX_INSTRUCTION_LENGTH = 512
private const val MAX_MANEUVER_LENGTH = 128

/** A leg together with its points, so that the whole route's shape need not be decoded again. */
internal data class ShapedLeg(val leg: BackendRouteLeg, val points: List<GeoPoint>)

internal data class ShapedStep(val step: BackendRouteStep, val points: List<GeoPoint>)

/** Reads the first path of a driving, walking or cycling answer. */
internal fun readAmapRoad(payload: JsonObject, mode: TravelMode): ShapedLeg {
    val paths = payload["route"].requireObject()["paths"].requireArray()
    val path = (paths.firstOrNull() ?: throw ApiException.NoRoute()).requireObject()
    val distance = path["distance"].requireAmapAmount()
    // Cycling is the one answer that gives its time outside "cost".
    val duration = if (mode == TravelMode.BIKE) path["duration"] else path["cost"].requireObject()["duration"]
    return shapedLeg(distance, duration.requireAmapAmount(), path["steps"].requireArray().map { readRoadStep(it, mode) })
}

internal fun joinAmapLegs(legs: List<ShapedLeg>): ProviderRoute = ProviderRoute(
    distanceMeters = legs.sumOf { it.leg.distanceMeters },
    durationSeconds = legs.sumOf { it.leg.durationSeconds },
    encodedPolyline = legs.map(ShapedLeg::points).joinedShape().encodedOrNull(),
    legs = legs.map(ShapedLeg::leg),
)

internal fun shapedLeg(distance: Double, duration: Double, steps: List<ShapedStep>): ShapedLeg {
    val points = steps.map(ShapedStep::points).joinedShape()
    if ((distance > 0.0 || duration > 0.0) && points.size < 2) throw unexpectedAnswer()
    return ShapedLeg(BackendRouteLeg(distance, duration, points.encodedOrNull(), steps.map(ShapedStep::step)), points)
}

internal fun readRoadStep(value: JsonElement, mode: TravelMode): ShapedStep {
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

internal fun shapedStep(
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

internal fun JsonObject.costDuration(): JsonElement? = get("cost").objectOrNull()?.firstOf("duration")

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
