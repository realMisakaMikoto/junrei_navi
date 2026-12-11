package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint

/** One catalogue point as the dot layer needs it: display coordinate, work and colour. */
internal data class DiscoveryDotInput(
    val id: String,
    val subjectId: Long,
    val displayCoordinate: GeoPoint,
    val colorArgb: Int,
)

/**
 * Immutable, thread-safe picture of every dot on one map, read by tile threads and taps alike.
 * Dots are drawn north to south, so a southern dot overlaps the one above it as markers did;
 * ties fall back to the id so every tile and every tap agrees on what is on top.
 */
internal class DiscoveryDotSnapshot private constructor(
    val ids: List<String>,
    private val subjects: LongArray,
    private val worldX: DoubleArray,
    private val worldY: DoubleArray,
    private val colors: IntArray,
    /** Higher draws later, so on top. */
    private val ranks: IntArray,
    /** Indices sorted by world x, for strip queries. */
    private val byX: IntArray,
    private val sortedX: DoubleArray,
    /** Depends only on ids, positions and colours: detail updates must not redraw tiles. */
    val signature: Long,
    val representatives: Map<Long, String>,
) {
    val size: Int get() = ids.size
    private val indexById: Map<String, Int> by lazy { ids.withIndex().associate { (index, id) -> id to index } }

    fun subjectAt(index: Int): Long = subjects[index]
    fun worldAt(index: Int): WorldPoint = WorldPoint(worldX[index], worldY[index])
    fun colorAt(index: Int): Int = colors[index]
    fun rankAt(index: Int): Int = ranks[index]
    fun indexOf(id: String): Int? = indexById[id]

    /** Indices whose world x lies in [fromX, toX] and world y in [fromY, toY]; no wrapping. */
    fun query(fromX: Double, toX: Double, fromY: Double, toY: Double, into: MutableList<Int>) {
        var position = lowerBound(fromX)
        while (position < byX.size && sortedX[position] <= toX) {
            val index = byX[position++]
            val y = worldY[index]
            if (y in fromY..toY) into += index
        }
    }

    private fun lowerBound(x: Double): Int {
        var low = 0
        var high = sortedX.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (sortedX[middle] < x) low = middle + 1 else high = middle
        }
        return low
    }

    companion object {
        val EMPTY = build(emptyList())

        fun build(inputs: List<DiscoveryDotInput>, checkActive: () -> Unit = {}): DiscoveryDotSnapshot {
            val count = inputs.size
            val worldX = DoubleArray(count)
            val worldY = DoubleArray(count)
            inputs.forEachIndexed { index, input ->
                if (index % CHECK_INTERVAL == 0) checkActive()
                val world = input.displayCoordinate.toWorld()
                worldX[index] = world.x
                worldY[index] = world.y
            }
            val drawOrder = (0 until count).sortedWith(compareBy<Int>({ worldY[it] }, { inputs[it].id }))
            val ranks = IntArray(count).also { ranks -> drawOrder.forEachIndexed { rank, index -> ranks[index] = rank } }
            checkActive()
            val byX = (0 until count).sortedBy { worldX[it] }.toIntArray()
            return DiscoveryDotSnapshot(
                ids = inputs.map { it.id },
                subjects = LongArray(count) { inputs[it].subjectId },
                worldX = worldX,
                worldY = worldY,
                colors = IntArray(count) { inputs[it].colorArgb },
                ranks = ranks,
                byX = byX,
                sortedX = DoubleArray(count) { worldX[byX[it]] },
                signature = signatureOf(inputs),
                representatives = representatives(inputs, worldX, worldY),
            )
        }

        private const val CHECK_INTERVAL = 512

        /**
         * Cheap and independent of list order, so a detail refresh can be told apart from a real
         * change without building a snapshot. Only ids, positions and colours take part.
         */
        fun signatureOf(inputs: List<DiscoveryDotInput>): Long = inputs.fold(inputs.size.toLong()) { sum, input ->
            val point = input.displayCoordinate
            var hash = input.id.hashCode().toLong()
            hash = hash * 31 + point.latitude.toRawBits()
            hash = hash * 31 + point.longitude.toRawBits()
            hash = hash * 31 + input.colorArgb
            sum + mix(hash)
        }

        /** SplitMix64's finaliser: spreads each point's hash so a sum of them rarely collides. */
        private fun mix(value: Long): Long {
            var z = value + -0x61c8864680b583ebL
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }

        /** Each work's point nearest the middle of its points, so its avatar sits where they are. */
        private fun representatives(inputs: List<DiscoveryDotInput>, worldX: DoubleArray, worldY: DoubleArray): Map<Long, String> =
            inputs.indices.groupBy { inputs[it].subjectId }.mapValues { (_, members) ->
                val middleX = members.map { worldX[it] }.sorted()[members.size / 2]
                val middleY = members.map { worldY[it] }.sorted()[members.size / 2]
                val nearest = members.minWith(compareBy<Int>(
                    { (worldX[it] - middleX).let { dx -> dx * dx } + (worldY[it] - middleY).let { dy -> dy * dy } },
                    { inputs[it].id },
                ))
                inputs[nearest].id
            }
    }
}
