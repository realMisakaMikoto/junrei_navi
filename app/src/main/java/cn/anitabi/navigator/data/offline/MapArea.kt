package cn.anitabi.navigator.data.offline

import cn.anitabi.navigator.core.model.GeoPoint
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.tan

internal const val MAP_TILE_LIMIT = 3_000
internal const val MAP_BYTE_LIMIT = 50_000_000L
internal const val MAP_MAX_ZOOM = 14
private const val WORLD_EDGE = 85.0511287

@Serializable
internal data class MapArea(val center: GeoPoint, val radiusMeters: Int) {
    init {
        require(radiusMeters in 100..50_000 && abs(center.latitude) <= WORLD_EDGE)
    }

    private val latSpan get() = radiusMeters / 111_195.0
    private val lonSpan get() = latSpan / cos(Math.toRadians(center.latitude))

    fun contains(point: GeoPoint): Boolean {
        val gap = abs(center.longitude - point.longitude)
        return abs(point.latitude - center.latitude) <= latSpan && minOf(gap, 360.0 - gap) <= lonSpan
    }

    /** High zoom first in priority, with all lower zoom parents needed when opening the map from far away. */
    fun tiles(): List<String> {
        val result = ArrayList<String>()
        for (z in MAP_MAX_ZOOM downTo 0) {
            val count = 1 shl z
            fun x(lon: Double) = floor((lon + 180.0) / 360.0 * count).toInt()
            fun y(lat: Double): Int {
                val rad = Math.toRadians(lat.coerceIn(-WORLD_EDGE, WORLD_EDGE))
                return floor((1 - asinh(tan(rad)) / PI) * .5 * count).toInt().coerceIn(0, count - 1)
            }
            val mid = x(center.longitude)
            val columns = (x(center.longitude - lonSpan)..x(center.longitude + lonSpan))
                .sortedBy { abs(it - mid) }.map { Math.floorMod(it, count) }.distinct()
            val rows = (y(center.latitude + latSpan)..y(center.latitude - latSpan)).sortedBy { abs(it - y(center.latitude)) }
            for (row in rows) for (column in columns) {
                result += "$z/$column/$row.pbf"
                if (result.size > MAP_TILE_LIMIT) return result
            }
        }
        return result
    }
}

/** CJK ideographs are drawn with the device's system font. Retain the common Latin, kana and punctuation ranges. */
internal val mapFontRanges = listOf(0, 256, 512, 768, 1024, 7680, 8192, 8448, 12288, 12544, 65024, 65280)
    .map { "fonts/Noto Sans Regular/$it-${it + 255}.pbf" }
