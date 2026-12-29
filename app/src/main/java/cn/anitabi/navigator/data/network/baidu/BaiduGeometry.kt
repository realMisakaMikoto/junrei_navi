package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.BaiduMeters
import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.PolylineEncoder
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.changed
import cn.anitabi.navigator.data.network.web.number
import cn.anitabi.navigator.data.network.web.text
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal const val MAX_POINTS = 50_000
private const val DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
private const val WRAP = 1 shl 23
private const val MAX_ENCODED = 4_000_000

internal fun List<GeoPoint>.polyline(): String? =
    takeIf { isNotEmpty() }?.let { PolylineEncoder.encode(it) }

internal fun mergeShapes(parts: List<List<GeoPoint>>): List<GeoPoint> = buildList {
    for (part in parts) for (point in part) {
        if (lastOrNull() != point) add(point)
        if (size > MAX_POINTS) changed()
    }
}

internal fun pathLength(points: List<GeoPoint>): Double {
    var sum = 0.0
    for (i in 1 until points.size) sum += TourOptimizer.haversineMeters(points[i - 1], points[i])
    return sum
}

/** Reject truncated shapes and bounds mistaken for a route. */
internal fun checkLength(shape: List<GeoPoint>, metres: Double, minimum: Int = 100) {
    if (metres > 0 && shape.size < 2) changed()
    val drawn = pathLength(shape)
    if (!drawn.isFinite() || !metres.isFinite() || metres < 0) changed()
    if (max(metres, drawn) >= minimum && (drawn > metres * 2.5 || metres > drawn * 2.5)) changed()
}

internal fun compressedPoint(value: JsonElement?): BaiduMeters? = optional {
    val point = compressed(value.text() ?: changed(), line = false).first()
    point.takeUnless { it.x == 0.0 && it.y == 0.0 }
}

internal fun compressedShape(value: JsonElement?): List<GeoPoint>? = optional {
    wgsShape(compressed(value.text() ?: changed(), line = true))
}

internal fun stepShape(step: JsonObject): List<GeoPoint>? {
    if (!step["path"].text().isNullOrEmpty()) return compressedShape(step["path"])
    val values = step["spath"] as? JsonArray ?: return null
    if (values.size < 9 || (values.size - 5) % 2 != 0 || (values.size - 5) / 2 > MAX_POINTS) changed()
    val points = ArrayList<BaiduMeters>()
    var x = 0.0
    var y = 0.0
    for (i in 5 until values.size step 2) {
        x += values[i].number() ?: changed()
        y += values[i + 1].number() ?: changed()
        points.add(BaiduMeters(x, y))
    }
    return optional { wgsShape(points) }
}

internal inline fun <T> optional(block: () -> T): T? = try {
    block()
} catch (failure: MapFailure) {
    if (failure.kind != MapFailure.Kind.CHANGED) throw failure
    null
} catch (_: IllegalArgumentException) {
    null
}

/** The dot parts frame a line. Including them would add a loop at the beginning. */
private fun compressed(value: String, line: Boolean): List<BaiduMeters> {
    if (value.length !in 1..MAX_ENCODED) changed()
    val points = ArrayList<BaiduMeters>()
    for (part in value.splitToSequence('|')) {
        if (part.isEmpty() || line && part[0] != '-') continue
        if (part[0] !in ".-*") changed()
        var at = 1
        fun read(size: Int): Long {
            if (at + size > part.length) changed()
            var result = 0L
            repeat(size) { position ->
                val digit = DIGITS.indexOf(part[at++])
                if (digit < 0) changed()
                result = result or (digit.toLong() shl (position * 6))
            }
            return result
        }
        fun relative(): Long = read(4).let { if (it > WRAP) WRAP - it else it }
        var x = 0L
        var y = 0L
        var anchored = false
        while (at < part.length) {
            when (part[at]) {
                '=' -> {
                    at++
                    x = read(6)
                    y = read(6)
                    anchored = true
                }
                ';' -> {
                    at++
                    anchored = false
                    continue
                }
                else -> {
                    if (!anchored) changed()
                    x += relative()
                    y += relative()
                }
            }
            if (points.size >= MAX_POINTS) changed()
            points.add(BaiduMeters(x / 100.0, y / 100.0))
        }
    }
    if (points.isEmpty()) changed()
    return points
}

private fun wgsShape(metres: List<BaiduMeters>): List<GeoPoint> = buildList {
    if (metres.size !in 2..MAX_POINTS || metres.all { abs(it.x) < 1 && abs(it.y) < 1 }) changed()
    for (point in metres) {
        val wgs = Bd09.unproject(point)
        if (wgs != lastOrNull()) add(wgs)
    }
    if (size < 2) changed()
}

/** Iterative Douglas-Peucker. Never remove a step boundary to fit a long road. */
internal fun thin(shape: List<GeoPoint>, tolerance: Double): List<GeoPoint> {
    if (shape.size <= 2) return shape
    val keep = BooleanArray(shape.size)
    keep[0] = true
    keep[shape.lastIndex] = true
    val work = ArrayDeque<IntRange>()
    work.add(0..shape.lastIndex)
    val threshold = (tolerance / 111_195).let { it * it }
    var remaining = shape.size * 128
    while (work.isNotEmpty()) {
        val range = work.removeLast()
        val start = shape[range.first]
        val end = shape[range.last]
        val factor = cos(Math.toRadians(start.latitude))
        val east = (end.longitude - start.longitude) * factor
        val north = end.latitude - start.latitude
        val length = east * east + north * north
        var best = threshold
        var index = -1
        for (i in range.first + 1 until range.last) {
            if (--remaining < 0) changed()
            val x = (shape[i].longitude - start.longitude) * factor
            val y = shape[i].latitude - start.latitude
            val t = if (length == 0.0) 0.0 else ((x * east + y * north) / length).coerceIn(0.0, 1.0)
            val dx = x - t * east
            val dy = y - t * north
            val distance = dx * dx + dy * dy
            if (distance > best) {
                best = distance
                index = i
            }
        }
        if (index >= 0) {
            keep[index] = true
            work.add(range.first..index)
            work.add(index..range.last)
        }
    }
    return shape.filterIndexed { index, _ -> keep[index] }
}
