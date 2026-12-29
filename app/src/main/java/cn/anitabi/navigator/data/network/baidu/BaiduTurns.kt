package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

private val drive = listOf(
    null, "STRAIGHT", "TURN_SLIGHT_RIGHT", "TURN_RIGHT", "TURN_SHARP_RIGHT", "UTURN_LEFT",
    "TURN_SHARP_LEFT", "TURN_LEFT", "TURN_SLIGHT_LEFT", "FORK_LEFT", "FORK_RIGHT", "FORK_LEFT",
    "STRAIGHT", "FORK_RIGHT", "ROUNDABOUT_LEFT", "FERRY", "FERRY",
)
private val walk = mapOf(
    1 to "STRAIGHT", 2 to "TURN_SLIGHT_RIGHT", 3 to "TURN_RIGHT", 4 to "TURN_SHARP_RIGHT",
    5 to "UTURN_LEFT", 6 to "TURN_LEFT", 7 to "TURN_SLIGHT_LEFT", 8 to "TURN_SHARP_LEFT",
    17 to "TURN_SLIGHT_LEFT", 26 to "TURN_LEFT", 27 to "TURN_RIGHT",
)
private val words = listOf(
    "到达|终点" to "DESTINATION", "环岛" to "ROUNDABOUT_LEFT", "掉头|调头" to "UTURN_LEFT",
    "右前方" to "TURN_SLIGHT_RIGHT", "右后方" to "TURN_SHARP_RIGHT", "右转" to "TURN_RIGHT",
    "左前方" to "TURN_SLIGHT_LEFT", "左后方" to "TURN_SHARP_LEFT", "左转" to "TURN_LEFT",
    "靠最?左" to "FORK_LEFT", "靠最?右" to "FORK_RIGHT", "直行|直走|继续向前|沿中间" to "STRAIGHT",
).map { (text, turn) -> Regex(text) to turn }

internal fun turnHint(mode: TravelMode, code: Int?, instruction: String?): String? {
    val known = when (mode) {
        TravelMode.DRIVE -> drive.getOrNull(code ?: -1)
        TravelMode.WALK -> walk[code]
        TravelMode.BIKE -> if (code == 0) return null else null
        else -> null
    }
    return known ?: instruction?.let { text -> words.firstOrNull { it.first.containsMatchIn(text) }?.second }
}

internal fun turnName(degrees: Double): String {
    val side = if (degrees >= 0.0) "LEFT" else "RIGHT"
    return when {
        abs(degrees) < 20 -> "STRAIGHT"
        abs(degrees) < 45 -> "TURN_SLIGHT_$side"
        abs(degrees) < 120 -> "TURN_$side"
        abs(degrees) < 160 -> "TURN_SHARP_$side"
        else -> "UTURN_$side"
    }
}

private fun GeoPoint.quantized() = GeoPoint(Math.round(latitude * 1e5) / 1e5, Math.round(longitude * 1e5) / 1e5)

private fun vector(a: GeoPoint, b: GeoPoint): Pair<Double, Double>? {
    val dx = (b.longitude - a.longitude) * cos(Math.toRadians((a.latitude + b.latitude) / 2))
    val dy = b.latitude - a.latitude
    return if (hypot(dx, dy) < 1e-10) null else dx to dy
}

private fun List<GeoPoint>.head(): List<GeoPoint> = buildList {
    var length = 0.0
    for (raw in this@head) {
        val point = raw.quantized()
        val last = lastOrNull()
        if (last != null) {
            if (last == point) continue
            length += TourOptimizer.haversineMeters(last, point)
        }
        add(point)
        if (length >= 45) break
    }
}

/** A turn may be several metres either side of the join. Use the same precision as the displayed line. */
internal fun roadTurn(before: List<GeoPoint>, after: List<GeoPoint>?, hint: String?): String? {
    if (after == null) return "DESTINATION"
    if (hint == "ROUNDABOUT_LEFT" || hint == "FERRY" || before.size < 2 || after.size < 2) return hint
    if (TourOptimizer.haversineMeters(before.last(), after.first()) > 25.0) return hint
    val tail = before.asReversed().head().asReversed()
    val head = after.head()
    if (tail.size < 2 || head.size < 2) return hint
    val points = tail + head
    val distances = DoubleArray(points.size)
    for (i in 1 until points.size) {
        distances[i] = distances[i - 1] + TourOptimizer.haversineMeters(points[i - 1], points[i])
    }
    fun at(distance: Double): GeoPoint {
        if (distance <= 0) return points.first()
        if (distance >= distances.last()) return points.last()
        val found = distances.binarySearch(distance)
        if (found >= 0) return points[found]
        val i = -found - 1
        val t = (distance - distances[i - 1]) / (distances[i] - distances[i - 1])
        val a = points[i - 1]
        val b = points[i]
        return GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
    }
    var best: Double? = null
    for (i in 1 until points.lastIndex) {
        val d = distances[i]
        if (abs(d - distances[tail.lastIndex]) > 30.000001) continue
        val (ax, ay) = vector(at(d - 12), points[i]) ?: continue
        val (bx, by) = vector(points[i], at(d + 12)) ?: continue
        val angle = Math.toDegrees(atan2(ax * by - ay * bx, ax * bx + ay * by))
        if (best == null || abs(angle) > abs(best)) best = angle
    }
    return best?.let(::turnName) ?: hint
}
