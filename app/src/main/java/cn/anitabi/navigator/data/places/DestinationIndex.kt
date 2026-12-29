package cn.anitabi.navigator.data.places

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import java.io.DataInputStream
import java.io.InputStream
import java.util.PriorityQueue
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.cos
import kotlinx.coroutines.ensureActive

internal enum class DestinationType { ALL, STATION, LODGING }

internal data class Destination(
    val name: String, val coordinate: GeoPoint, val station: Boolean, val key: String, val operator: String? = null,
) {
    val label = if (station && !key.startsWith("g") && !name.endsWith("駅")) name + "駅" else name
}

/**
 * The station and lodging lists together contain over 100,000 entries. Keep their folded names
 * and coordinates packed, and decode only the top matches. See scripts/pack_destinations.py.
 */
internal class DestinationIndex private constructor(private val rows: ByteArray, private val offsets: IntArray) {
    private class Match(
        val index: DestinationIndex, val offset: Int, val distance: Double, val rank: Int, val station: Boolean,
    )

    private fun coordinate(at: Int) = GeoPoint(rows.int(at) / 100000.0, rows.int(at + 4) / 100000.0)

    private fun destination(at: Int): Destination {
        val keySize = rows.unsigned(at + 9)
        val key = String(rows, at + HEADER, keySize, Charsets.US_ASCII)
        val label = String(rows, at + HEADER + keySize, rows.short(at + 10), Charsets.UTF_8)
        val operator = label.substringAfter('\n', "").replace(";", " / ").ifEmpty { null }
        return Destination(label.substringBefore('\n'), coordinate(at), rows[at + 8] != 0.toByte(), key, operator)
    }

    private suspend fun collect(
        query: ByteArray, near: GeoPoint?, type: DestinationType, best: PriorityQueue<Match>, capacity: Int,
    ) {
        val local = query.isEmpty()
        val longitudeRange = near?.let { .28 / cos(Math.toRadians(it.latitude)) } ?: 360.0
        for (i in offsets.indices) {
            if (i % 2048 == 0) coroutineContext.ensureActive()
            val at = offsets[i]
            val station = rows[at + 8] != 0.toByte()
            if (type == DestinationType.STATION && !station || type == DestinationType.LODGING && station) continue
            if (local && near != null) {
                val dLat = rows.int(at) / 100000.0 - near.latitude
                if (dLat < -.28) continue
                if (dLat > .28) break // Rows sorted by latitude.
                val dLon = abs(rows.int(at + 4) / 100000.0 - near.longitude)
                if (minOf(dLon, 360.0 - dLon) > longitudeRange) continue
            }
            val rank = if (local) 0 else rank(at, query)
            if (rank < 0) continue
            val distance = near?.let { TourOptimizer.haversineMeters(it, coordinate(at)) } ?: 0.0
            if (local && distance > 30000) continue
            val worst = if (best.size < capacity) null else best.peek()
            if (worst != null && (rank > worst.rank || rank == worst.rank && distance > worst.distance)) continue
            val match = Match(this, at, distance, rank, station)
            if (worst == null || order.compare(match, worst) < 0) {
                if (worst != null) best.remove()
                best.add(match)
            }
        }
    }

    /** An exact name/alias beats a prefix, which beats a match inside a name. */
    private fun rank(at: Int, query: ByteArray): Int {
        val start = at + HEADER + rows.unsigned(at + 9) + rows.short(at + 10)
        val end = start + rows.short(at + 12)
        var best = -1
        outer@ for (i in start..end - query.size) {
            if (rows[i] != query[0]) continue
            for (j in 1 until query.size) if (rows[i + j] != query[j]) continue@outer
            if (i == start || rows[i - 1] == BREAK) {
                val after = i + query.size
                if (after == end || rows[after] == BREAK) return 0
                best = 1
            } else if (best < 0) best = 2
        }
        return best
    }

    companion object {
        private const val HEADER = 14
        private const val BREAK: Byte = 10
        private val order = compareBy<Match>({ it.rank }, { it.distance }, { !it.station }, { it.offset })
        private fun ByteArray.unsigned(i: Int) = this[i].toInt() and 255
        private fun ByteArray.short(i: Int) = (unsigned(i) shl 8) or unsigned(i + 1)
        private fun ByteArray.int(i: Int) = (short(i) shl 16) or short(i + 2)

        fun read(input: InputStream) = DataInputStream(GZIPInputStream(input.buffered()).buffered()).use { data ->
            require(data.readInt() == 0x4a504431)
            val count = data.readInt()
            val rows = ByteArray(data.readInt()).also(data::readFully)
            var at = 0
            val offsets = IntArray(count) {
                val start = at
                at += HEADER + rows.unsigned(at + 9) + rows.short(at + 10) + rows.short(at + 12)
                start
            }
            require(at == rows.size && data.read() == -1)
            DestinationIndex(rows, offsets)
        }

        suspend fun search(
            indexes: List<DestinationIndex>, text: String, near: GeoPoint?, type: DestinationType, limit: Int,
        ): List<Destination> {
            if (limit <= 0 || text.isEmpty() && near == null) return emptyList()
            val query = text.toByteArray()
            val best = PriorityQueue(order.reversed())
            indexes.forEach { it.collect(query, near, type, best, limit * 4) }
            val results = mutableListOf<Destination>()
            for (match in best.sortedWith(order)) {
                val place = match.index.destination(match.offset)
                if (results.none { it.label == place.label && it.station == place.station && it.operator == place.operator &&
                        TourOptimizer.haversineMeters(it.coordinate, place.coordinate) < (if (place.operator != null) 350.0 else 90.0) }) results += place
                if (results.size == limit) break
            }
            return results
        }
    }
}
