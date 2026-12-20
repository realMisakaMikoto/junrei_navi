package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.pow

/** The counterpart of [PolylineDecoder]. Route shapes are read back at [ROUTE_PRECISION]. */
object PolylineEncoder {
    const val ROUTE_PRECISION = 5
    private const val CHUNK_BITS = 5
    private const val CHUNK_MASK = 0x1f
    private const val CONTINUATION = 0x20
    private const val CHARACTER_OFFSET = 63

    fun encode(points: List<GeoPoint>, precision: Int = ROUTE_PRECISION): String {
        val factor = 10.0.pow(precision)
        val scaled = points.map { Math.round(it.latitude * factor).toInt() to Math.round(it.longitude * factor).toInt() }
        return buildString {
            scaled.forEachIndexed { index, (latitude, longitude) ->
                val (previousLatitude, previousLongitude) = scaled.getOrElse(index - 1) { 0 to 0 }
                appendDelta(latitude - previousLatitude)
                appendDelta(longitude - previousLongitude)
            }
        }
    }

    private fun StringBuilder.appendDelta(delta: Int) {
        var value = if (delta < 0) (delta shl 1).inv() else delta shl 1
        while (value >= CONTINUATION) {
            append(((value and CHUNK_MASK) or CONTINUATION).plus(CHARACTER_OFFSET).toChar())
            value = value ushr CHUNK_BITS
        }
        append((value + CHARACTER_OFFSET).toChar())
    }
}
