package cn.anitabi.navigator.data.places

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos

/** GeoNames populated place centres, not jurisdiction boundaries. Only decode the nearest label. */
internal class NearbyNames private constructor(private val buckets: Map<Int, ByteArray>) {
    fun near(point: GeoPoint): String? {
        if (point.latitude !in -85.0..85.0) return null
        var closest = 5000.0
        var bytes: ByteArray? = null
        var position = 0
        val row = ((point.latitude + 90) * 4).toInt()
        val column = ((point.longitude + 180) * 4).toInt()
        val span = ceil(.19 / cos(Math.toRadians(point.latitude))).toInt()
        for (y in row - 1..row + 1) for (dx in -span..span) {
            val x = (column + dx).mod(1440)
            val data = buckets[y * 10000 + x] ?: continue
            var i = 0
            while (i < data.size) {
                val lat = (y * 2500 + data.short(i) - 900000) / 10000.0
                val lon = (x * 2500 + data.short(i + 2) - 1800000) / 10000.0
                val size = data[i + 4].toInt() and 255
                if (abs(point.latitude - lat) > .046) {
                    i += 5 + size
                    continue
                }
                val distance = TourOptimizer.haversineMeters(point, GeoPoint(lat, lon))
                if (distance < closest) {
                    closest = distance
                    bytes = data
                    position = i + 4
                }
                i += 5 + size
            }
        }
        return bytes?.let { String(it, position + 1, it[position].toInt() and 255, Charsets.UTF_8) + "附近" }
    }

    private fun ByteArray.short(index: Int) = ((this[index].toInt() and 255) shl 8) or (this[index + 1].toInt() and 255)

    companion object {
        fun read(input: InputStream): NearbyNames = DataInputStream(GZIPInputStream(input).buffered()).use { data ->
            require(data.readInt() == 0x4a474e31)
            val count = data.readInt()
            val cells = HashMap<Int, ByteArray>(count * 4 / 3 + 1)
            repeat(count) {
                val key = data.readInt()
                cells[key] = ByteArray(data.readInt()).also(data::readFully)
            }
            require(data.read() == -1)
            NearbyNames(cells)
        }
    }
}
