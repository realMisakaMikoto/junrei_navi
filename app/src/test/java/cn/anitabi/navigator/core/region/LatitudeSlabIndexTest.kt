package cn.anitabi.navigator.core.region

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LatitudeSlabIndexTest {
    @Test
    fun `every interval containing the query latitude is a candidate`() {
        val random = Random(7)
        repeat(20) { round ->
            val size = random.nextInt(1, 600)
            val low = DoubleArray(size)
            val high = DoubleArray(size)
            for (item in 0 until size) {
                val start = random.nextDouble(-60.0, 60.0)
                val span = when (item % 5) {
                    0 -> 0.0
                    1 -> random.nextDouble(0.0, 1e-9)
                    2 -> random.nextDouble(0.0, 0.05)
                    3 -> random.nextDouble(0.0, 2.0)
                    else -> if (round % 4 == 0) random.nextDouble(0.0, 120.0) else random.nextDouble(0.0, 0.5)
                }
                low[item] = start
                high[item] = start + span
            }
            assertComplete(low, high, queries(random, low, high))
        }
    }

    @Test
    fun `degenerate inputs keep the guarantee`() {
        val one = doubleArrayOf(35.0)
        assertComplete(one, one, listOf(34.9, 35.0, 35.1))
        val same = DoubleArray(100) { 10.0 }
        assertComplete(same, same, listOf(10.0, Math.nextUp(10.0), Math.nextDown(10.0)))
        val empty = LatitudeSlabIndex.build(DoubleArray(0), DoubleArray(0))
        val slab = empty.slabOf(0.0)
        assertEquals(empty.start(slab), empty.end(slab))
    }

    @Test
    fun `many full-range intervals stay within the entry budget and complete`() {
        val size = 2_000
        val low = DoubleArray(size) { if (it % 2 == 0) -80.0 else it * 0.01 }
        val high = DoubleArray(size) { if (it % 2 == 0) 80.0 else it * 0.01 + 0.001 }
        val index = LatitudeSlabIndex.build(low, high)

        assertTrue("entries=${index.entryCount}", index.entryCount <= size * 4L + (1 shl 14))
        assertComplete(low, high, queries(Random(3), low, high).shuffled(Random(4)).take(1_500))
    }

    private fun queries(random: Random, low: DoubleArray, high: DoubleArray): List<Double> {
        val endpoints = low.indices.flatMap { item ->
            listOf(low[item], high[item], Math.nextDown(low[item]), Math.nextUp(high[item]), (low[item] + high[item]) / 2)
        }
        return endpoints + List(2_000) { random.nextDouble(-90.0, 90.0) } + listOf(-90.0, 90.0)
    }

    private fun assertComplete(low: DoubleArray, high: DoubleArray, queries: List<Double>) {
        val index = LatitudeSlabIndex.build(low, high)
        queries.forEach { latitude ->
            val slab = index.slabOf(latitude)
            val candidates = (index.start(slab) until index.end(slab)).map(index::member)
            assertEquals("candidates must be ascending and unique", candidates.sorted().distinct(), candidates)
            val candidateSet = candidates.toHashSet()
            low.indices.filter { low[it] <= latitude && latitude <= high[it] }.forEach { item ->
                assertTrue("item $item [${low[item]}, ${high[item]}] missing for $latitude", item in candidateSet)
            }
        }
    }
}
