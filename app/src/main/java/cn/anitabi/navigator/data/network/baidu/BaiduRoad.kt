package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.amount
import cn.anitabi.navigator.data.network.web.array
import cn.anitabi.navigator.data.network.web.changed
import cn.anitabi.navigator.data.network.web.int
import cn.anitabi.navigator.data.network.web.mapLabel
import cn.anitabi.navigator.data.network.web.record
import cn.anitabi.navigator.data.network.web.text
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class BaiduLeg(val leg: BackendRouteLeg, val shape: List<GeoPoint>)

internal fun routeOf(legs: List<BaiduLeg>, regionVersion: String): BackendRouteResponse {
    val shape = mergeShapes(legs.map { it.shape })
    val distance = legs.sumOf { it.leg.distanceMeters }
    val duration = legs.sumOf { it.leg.durationSeconds }
    if (!distance.isFinite() || !duration.isFinite() || (distance + duration > 0 && shape.size < 2)) changed()
    return BackendRouteResponse(
        distance, duration, shape.polyline(), legs.map { it.leg }, MapProvider.BAIDU, CoordinateSystem.WGS84, regionVersion,
    )
}

private class Step(
    val metres: Double,
    val seconds: Double,
    val shape: List<GeoPoint>,
    val text: String?,
    val hint: String?,
)

private fun readStep(item: JsonObject, mode: TravelMode): Step {
    val metres = item["distance"].amount()
    val driving = mode == TravelMode.DRIVE
    val seconds = if (driving) 0.0 else item["duration"].amount()
    val shape = stepShape(item).orEmpty()
    checkLength(shape, metres)
    val text = (item["instructions"].text() ?: if (driving) {
        listOf("start_instructions", "end_instructions", "road_name")
            .mapNotNull { item[it].text().mapLabel() }.joinToString("，")
    } else item["instruction"].text()).mapLabel(512)
    val hint = turnHint(mode, item[if (driving) "turn" else "turn_type"].int(), text)
    return Step(metres, seconds, shape, text, hint)
}

/** Integer seconds go to the largest remainders, in route order on a tie. */
private fun durations(steps: List<Step>, total: Double, driving: Boolean): DoubleArray {
    if (driving) {
        val metres = steps.sumOf { it.metres }
        val raw = DoubleArray(steps.size) { total * if (metres > 0) steps[it].metres / metres else 1.0 / steps.size }
        if (total != floor(total)) return raw
        val result = DoubleArray(raw.size) { floor(raw[it]) }
        val remainder = (total - result.sum()).toInt()
        if (remainder !in 0..raw.size) changed()
        raw.indices.sortedByDescending { raw[it] - result[it] }.take(remainder).forEach { result[it]++ }
        return result
    }
    val result = DoubleArray(steps.size) { steps[it].seconds }
    var gap = total - result.sum()
    if (abs(gap) > max(30.0, total * 0.1) + 1e-9) changed()
    for (i in result.indices.reversed()) {
        val offset = max(-result[i], gap)
        result[i] += offset
        gap -= offset
        if (abs(gap) <= 1e-9) break
    }
    return result
}

private fun driveSteps(content: JsonObject, leg: JsonObject): List<JsonElement> {
    val all = content["steps"].array()
    return buildList {
        for (part in leg["stepis"].array()) {
            val start = part.record()["s"].int() ?: changed()
            val count = part.record()["n"].int() ?: changed()
            if (count !in 1..(5_000 - size) || start !in 0..(all.size - count)) changed()
            addAll(all.subList(start, start + count))
        }
    }
}

internal fun roadLeg(answer: BaiduAnswer, mode: TravelMode, maxPoints: Int): BaiduLeg {
    val expected = when (mode) {
        TravelMode.WALK -> 31
        TravelMode.BIKE -> 32
        TravelMode.DRIVE -> 20
        else -> changed()
    }
    if (expected != 20 && answer.type == 20) throw MapFailure(MapFailure.Kind.NO_ROUTE)
    if (answer.type != expected) changed()
    if (answer.total == 0 || answer.content == null && expected != 20) throw MapFailure(MapFailure.Kind.NO_ROUTE)
    val content = answer.content.record()
    val routes = content["routes"].array()
    if (routes.isEmpty()) throw MapFailure(MapFailure.Kind.NO_ROUTE)
    // A malformed first choice must not discard another usable path in the same reply.
    for (route in routes.take(5)) {
        optional { roadCandidate(content, route.record(), mode, maxPoints) }?.let { return it }
    }
    changed()
}

private fun roadCandidate(content: JsonObject, route: JsonObject, mode: TravelMode, maxPoints: Int): BaiduLeg {
    val legs = route["legs"].array()
    if (legs.size !in 1..100) changed()
    val allSteps = mutableListOf<BackendRouteStep>()
    val allShapes = mutableListOf<List<GeoPoint>>()
    var totalDistance = 0.0
    var totalTime = 0.0
    for (item in legs) {
        val leg = item.record()
        val distance = leg["distance"].amount()
        val duration = leg["duration"].amount()
        val raw = if (mode == TravelMode.DRIVE) driveSteps(content, leg) else leg["steps"].array()
        if (raw.size !in 1..(5_000 - allSteps.size)) changed()
        val steps = raw.map { readStep(it.record(), mode) }
        if (abs(steps.sumOf { it.metres } - distance) > max(5.0, distance * 0.02) + 1e-9) changed()
        val seconds = durations(steps, duration, mode == TravelMode.DRIVE)
        var shapes = steps.map { it.shape }
        var tolerance = 2.0
        while (shapes.sumOf { it.size } > maxPoints / legs.size && tolerance <= 256) {
            shapes = steps.map { thin(it.shape, tolerance) }
            tolerance *= 2
        }
        if (shapes.sumOf { it.size } > maxPoints / legs.size) changed()
        val shape = mergeShapes(shapes)
        checkLength(shape, distance, 500)
        allShapes.add(shape)
        for ((index, step) in steps.withIndex()) {
            val maneuver = roadTurn(shapes[index], shapes.getOrNull(index + 1), step.hint)
            allSteps.add(BackendRouteStep(if (mode == TravelMode.BIKE) "BICYCLE" else mode.name, step.metres, seconds[index], shapes[index].polyline(), step.text, maneuver))
        }
        totalDistance += distance
        totalTime += duration
    }
    val shape = mergeShapes(allShapes)
    checkLength(shape, totalDistance, 500)
    return BaiduLeg(BackendRouteLeg(totalDistance, totalTime, shape.polyline(), allSteps), shape)
}
