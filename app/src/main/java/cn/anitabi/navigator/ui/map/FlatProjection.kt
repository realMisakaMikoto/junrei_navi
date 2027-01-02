package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.*
import kotlin.math.*

/** Shared flat projection for the software renderer, taps and navigation. Zoom uses the discovery scale. */
internal data class FlatProjection(
    val pose: DiscoveryCameraPosition,
    val pivot: ScreenPoint,
    val density: Float,
) {
    val origin = pose.center.toWorld()
    val scale = worldPixels(256.0 * density, pose.zoom)
    private val angle = Math.toRadians(pose.bearing.toDouble())
    private val cos = cos(angle)
    private val sin = sin(angle)
    val project = flatProjector(pose, pivot, 256.0 * density)

    fun worldAt(point: ScreenPoint): WorldPoint {
        val x = (point.x - pivot.x) / scale
        val y = (point.y - pivot.y) / scale
        return WorldPoint(origin.x + x * cos - y * sin, origin.y + x * sin + y * cos)
    }

    fun transform(point: ScreenPoint, dx: Float, dy: Float, zoom: Float): DiscoveryCameraPosition {
        val old = worldAt(point)
        val changed = copy(pose = pose.copy(zoom = zoom))
        val moved = changed.worldAt(ScreenPoint(point.x + dx, point.y + dy))
        val center = WorldPoint(origin.x + old.x - moved.x, (origin.y + old.y - moved.y).coerceIn(0.0, 1.0))
        return changed.pose.copy(center = center.toGeo())
    }

    private fun corners(width: Int, height: Int) = listOf(
        worldAt(ScreenPoint(0f, 0f)), worldAt(ScreenPoint(width.toFloat(), 0f)),
        worldAt(ScreenPoint(0f, height.toFloat())), worldAt(ScreenPoint(width.toFloat(), height.toFloat())),
    )

    fun bounds(width: Int, height: Int): DiscoveryGeoBounds {
        val edge = corners(width, height)
        return visibleGeoBounds(edge.maxBy { it.y }.toGeo().latitude, edge.minOf { it.x } * 360 - 180,
            edge.minBy { it.y }.toGeo().latitude, edge.maxOf { it.x } * 360 - 180)
    }

    fun tiles(width: Int, height: Int): List<StreetTileKey> {
        if (width <= 0 || height <= 0) return emptyList()
        val edge = corners(width, height)
        val z = floor(pose.zoom - 1f).toInt().coerceIn(0, 18)
        val count = 1 shl z
        val left = floor(edge.minOf { it.x } * count).toInt()
        val right = floor(edge.maxOf { it.x } * count).toInt()
        val top = maxOf(0, floor(edge.minOf { it.y } * count).toInt())
        val bottom = minOf(count - 1, floor(edge.maxOf { it.y } * count).toInt())
        return buildList {
            for (y in top..bottom) for (x in left..right) add(StreetTileKey(z, x, y))
        }.sortedBy { abs(it.x + .5 - origin.x * count) + abs(it.y + .5 - origin.y * count) }
    }
}

/** Keep long segments within the drawing surface. Older hardware may drop an entire path
 * if even one of its vertices is many screen lengths away at walking zoom. */
internal fun ScreenRect.clipSegment(from: ScreenPoint, target: ScreenPoint): Pair<ScreenPoint, ScreenPoint>? {
    if (contains(from) && contains(target)) return from to target
    var enter = 0.0
    var leave = 1.0
    fun within(start: Float, end: Float, low: Float, high: Float): Boolean {
        val delta = end.toDouble() - start
        if (delta == 0.0) return start in low..high
        val a = (low.toDouble() - start) / delta
        val b = (high.toDouble() - start) / delta
        enter = maxOf(enter, minOf(a, b))
        leave = minOf(leave, maxOf(a, b))
        return enter <= leave
    }
    if (!within(from.x, target.x, left, right) || !within(from.y, target.y, top, bottom)) return null
    fun at(fraction: Double) = ScreenPoint(
        (from.x + (target.x.toDouble() - from.x) * fraction).toFloat(),
        (from.y + (target.y.toDouble() - from.y) * fraction).toFloat(),
    )
    return at(enter) to at(leave)
}

internal fun fittedFlatCamera(points: List<GeoPoint>, box: ScreenRect, density: Float): DiscoveryCameraPosition {
    val longitude = shortestLongitudeSpan(points.map { it.longitude })
    val north = points.maxBy { it.latitude }.toWorld().y
    val south = points.minBy { it.latitude }.toWorld().y
    val middle = WorldPoint((longitude.west + longitude.east + 360) / 720, (north + south) / 2)
    val across = (box.right - box.left).coerceAtLeast(1f) / (longitude.width / 360)
    val down = (box.bottom - box.top).coerceAtLeast(1f) / (south - north)
    val zoom = if (longitude.width == 0.0 && north == south) 15f else log2(minOf(across, down) / (256 * density)).toFloat()
    return DiscoveryCameraPosition(middle.toGeo(), zoom.coerceIn(1f, 18f))
}
