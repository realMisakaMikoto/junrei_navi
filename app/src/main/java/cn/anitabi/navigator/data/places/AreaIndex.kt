package cn.anitabi.navigator.data.places

import cn.anitabi.navigator.core.model.GeoPoint
import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

/** Offline display labels only. Routing regions and timezone classification have their own approved sources. */
class AreaIndex private constructor(
    private val names: List<String>,
    private val levels: IntArray,
    private val cells: Map<Int, ByteArray>,
    private val nearby: NearbyNames?,
) {
    fun label(point: GeoPoint) = city(point) ?: nearby?.near(point)

    fun city(point: GeoPoint): String? {
        if (point.latitude !in 20.0..46.0 || point.longitude !in 122.0..154.0) return null
        val lat = (point.latitude * 100000).roundToInt()
        val lon = (point.longitude * 100000).roundToInt()
        val data = cells[lat / CELL * 10000 + lon / CELL] ?: return null
        val x = lon % CELL
        val y = lat % CELL
        var offset = 0
        fun read(): Int = data.u16(offset).also { offset += 2 }
        var city = -1
        var ward = -1
        repeat(read()) {
            val id = read()
            var inside = false
            repeat(read()) {
                val n = read()
                var ax = data.u16(offset + n * 4 - 4)
                var ay = data.u16(offset + n * 4 - 2)
                repeat(n) {
                    val bx = read()
                    val by = read()
                    if ((ay > y) != (by > y)) {
                        val left = (x - ax) * (by - ay)
                        val right = (bx - ax) * (y - ay)
                        if (if (by > ay) left < right else left > right) inside = !inside
                    }
                    ax = bx
                    ay = by
                }
            }
            if (inside) {
                if (levels[id] == 7) {
                    if (city >= 0 && city != id) return null
                    city = id
                } else ward = if (ward == -1 || ward == id) id else -2
            }
        }
        val name = names.getOrNull(city) ?: return null
        return if (ward >= 0 && name.endsWith("市")) name + names[ward] else name
    }

    companion object {
        private const val CELL = 5000
        private fun ByteArray.u16(at: Int): Int = ((this[at].toInt() and 255) shl 8) or (this[at + 1].toInt() and 255)

        internal fun read(input: InputStream, nearby: NearbyNames? = null): AreaIndex = DataInputStream(GZIPInputStream(input).buffered()).use { stream ->
            require(stream.readInt() == 0x4a504131)
            val levels = IntArray(stream.readUnsignedShort())
            val names = List(levels.size) { i ->
                levels[i] = stream.readUnsignedByte()
                String(ByteArray(stream.readUnsignedShort()).also(stream::readFully), Charsets.UTF_8)
                    .replace('浜', '滨').replace('沢', '泽').replace('県', '县').replace('広', '广')
            }
            val count = stream.readInt()
            val cells = HashMap<Int, ByteArray>(count * 4 / 3 + 1)
            repeat(count) {
                val key = stream.readInt()
                cells[key] = ByteArray(stream.readInt()).also(stream::readFully)
            }
            require(stream.read() == -1)
            AreaIndex(names, levels, cells, nearby)
        }
    }
}
