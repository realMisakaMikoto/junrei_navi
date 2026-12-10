package cn.anitabi.navigator.core.region

/**
 * Finds the items whose closed latitude interval may contain a query latitude.
 *
 * The latitude range is cut into equal slabs. Each item is listed in every slab from the slab of its low end to the
 * slab of its high end, and a query returns the members of the slab holding the queried latitude. Because the slab
 * function only rounds and clamps, it never decreases as latitude grows, so `low <= latitude <= high` puts the query
 * slab between the item's first and last slab. Every item whose interval contains the latitude is therefore returned.
 * Extra candidates are possible, so callers must still run their exact test on each one.
 */
internal class LatitudeSlabIndex private constructor(
    private val origin: Double,
    private val slabHeight: Double,
    private val lastSlab: Int,
    private val offsets: IntArray,
    private val members: IntArray,
) {
    /** Total listings across slabs; bounded by the entry budget. */
    val entryCount: Int get() = members.size

    /** The slab to pass to [start], [end] and [member] for one query. */
    fun slabOf(latitude: Double): Int = slabOf(latitude, origin, slabHeight, lastSlab)

    fun start(slab: Int): Int = offsets[slab]

    fun end(slab: Int): Int = offsets[slab + 1]

    /** Item index at [position], where `start(slab) <= position < end(slab)`; ascending within a slab. */
    fun member(position: Int): Int = members[position]

    companion object {
        /**
         * Builds the index for item `i` covering `low[i]..high[i]`. Intervals must be finite with `low[i] <= high[i]`.
         * The slab count starts near `size / ITEMS_PER_SLAB` and is halved until the listing fits its entry budget,
         * so many long intervals cost a coarser index instead of unbounded memory.
         */
        fun build(low: DoubleArray, high: DoubleArray): LatitudeSlabIndex {
            require(low.size == high.size) { "Interval bounds differ in length" }
            val size = low.size
            val origin = low.minOrNull() ?: 0.0
            val top = high.maxOrNull() ?: 0.0
            val entryBudget = size.toLong() * ENTRY_BUDGET_PER_ITEM + MAX_SLABS
            var slabCount = (size / ITEMS_PER_SLAB).coerceIn(1, MAX_SLABS)
            while (true) {
                val height = (top - origin) / slabCount
                val usable = slabCount > 1 && height > 0.0 && height.isFinite()
                val count = if (usable) slabCount else 1
                val slabHeight = if (usable) height else 1.0
                val lastSlab = count - 1
                val counts = IntArray(count + 1)
                var entries = 0L
                for (item in 0 until size) {
                    val first = slabOf(low[item], origin, slabHeight, lastSlab)
                    val last = slabOf(high[item], origin, slabHeight, lastSlab)
                    entries += last - first + 1
                    for (slab in first..last) counts[slab + 1]++
                }
                if (count > 1 && entries > entryBudget) {
                    slabCount = count / 2
                    continue
                }
                for (slab in 1..count) counts[slab] += counts[slab - 1]
                val members = IntArray(entries.toInt())
                val cursor = counts.copyOf(count)
                for (item in 0 until size) {
                    val first = slabOf(low[item], origin, slabHeight, lastSlab)
                    val last = slabOf(high[item], origin, slabHeight, lastSlab)
                    for (slab in first..last) members[cursor[slab]++] = item
                }
                return LatitudeSlabIndex(origin, slabHeight, lastSlab, counts, members)
            }
        }

        private fun slabOf(latitude: Double, origin: Double, slabHeight: Double, lastSlab: Int): Int {
            val position = (latitude - origin) / slabHeight
            return when {
                position >= lastSlab -> lastSlab
                position > 0.0 -> position.toInt()
                else -> 0
            }
        }

        private const val ITEMS_PER_SLAB = 4
        private const val MAX_SLABS = 1 shl 14
        private const val ENTRY_BUDGET_PER_ITEM = 4L
    }
}
