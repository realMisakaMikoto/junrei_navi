package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.maplibre.android.geometry.LatLngBounds

private const val FULL_TURN = 360.0
private const val EPSILON = 1e-9

/**
 * The longitudes from [west] eastwards to [east]. A span across the date line has [east] past 180,
 * which is how MapLibre takes such bounds, so the width is always `east - west`.
 */
internal data class LongitudeSpan(val west: Double, val east: Double) {
    val width: Double get() = east - west

    /** Whether [longitude] lies in this span, on either side of the date line. */
    operator fun contains(longitude: Double): Boolean = (longitude - west).mod(FULL_TURN) <= width + EPSILON
}

/** The narrowest span holding every longitude: across the date line when that way is shorter. */
internal fun shortestLongitudeSpan(longitudes: Collection<Double>): LongitudeSpan {
    val sorted = longitudes.distinct().sorted()
    require(sorted.isNotEmpty()) { "No longitudes to span" }
    // The widest gap between neighbouring longitudes is the part of the world left out.
    var span = LongitudeSpan(sorted.first(), sorted.last())
    var gap = sorted.first() + FULL_TURN - sorted.last()
    for (index in 1 until sorted.size) {
        val between = sorted[index] - sorted[index - 1]
        if (between > gap) {
            gap = between
            span = LongitudeSpan(sorted[index], sorted[index - 1] + FULL_TURN)
        }
    }
    return span
}

/**
 * The span to frame on a screen that shows at most [maxWidth] degrees: the shortest span holding
 * every longitude when it fits, otherwise the span of at most [maxWidth] holding the most of them,
 * tightened to the ones it holds.
 */
internal fun busiestLongitudeSpan(longitudes: Collection<Double>, maxWidth: Double): LongitudeSpan {
    val shortest = shortestLongitudeSpan(longitudes)
    if (shortest.width <= maxWidth) return shortest
    // Every place counts, so duplicates stay. Each longitude starts one window; the second lap
    // lets a window run on past the date line.
    val sorted = longitudes.sorted()
    val laps = sorted + sorted.map { it + FULL_TURN }
    var best = LongitudeSpan(sorted.first(), sorted.first())
    var bestCount = 0
    var end = 0
    for (start in sorted.indices) {
        if (end < start) end = start
        while (end + 1 < start + sorted.size && laps[end + 1] - laps[start] <= maxWidth) end++
        if (end - start + 1 > bestCount) {
            bestCount = end - start + 1
            best = LongitudeSpan(laps[start], laps[end])
        }
    }
    return best
}

/** MapLibre bounds around the [coordinates] in [span], the short way round the world by default. */
internal fun mapBounds(
    coordinates: List<GeoPoint>,
    span: LongitudeSpan = shortestLongitudeSpan(coordinates.map { it.longitude }),
): LatLngBounds {
    val inside = coordinates.filter { it.longitude in span }.ifEmpty { coordinates }
    return LatLngBounds.from(inside.maxOf { it.latitude }, span.east, inside.minOf { it.latitude }, span.west)
}
