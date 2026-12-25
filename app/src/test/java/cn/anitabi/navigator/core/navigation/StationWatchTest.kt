package cn.anitabi.navigator.core.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A ride gets away from its station faster than anybody on foot, and that is all that tells it. */
class StationWatchTest {
    @Test
    fun `a ride is known soon after it has left, however fast it is`() {
        listOf(6.0, 9.0, 12.0, 20.0).forEach { speed ->
            val knownAfter = StationWatch().seenEachSecond(ridingAt(speed)).indexOfFirst { it.hasLeft }
            assertTrue("$speed m/s: after $knownAfter s", knownAfter in 5..25)
        }
    }

    @Test
    fun `nobody on foot is on a ride, also when they run along the line`() {
        listOf(1.4, 2.9).forEach { speed ->
            val watched = StationWatch().seenEachSecond((0..1_200).map { it * speed })
            assertFalse("$speed m/s", watched.any { it.hasLeft })
        }
    }

    @Test
    fun `a position that is wrong for a while gains nothing, and how far it can be off is no way made`() {
        val atTheStop = List(60) { 5.0 }
        assertFalse(StationWatch().seenEachSecond(atTheStop + List(40) { 200.0 } + atTheStop).any { it.hasLeft })
        val drifting = (0..60).map { it * 4.0 }
        assertFalse(StationWatch().seenEachSecond(drifting, accuracyMeters = 50.0).any { it.hasLeft })
    }

    @Test
    fun `whoever only seemed to be on a ride is on foot again once the position is back within their reach`() {
        val watched = StationWatch().seenEachSecond(ridingAt(8.0, seconds = 30) + List(10) { 20.0 })

        assertTrue(watched[30].hasLeft)
        assertFalse(watched.last().hasLeft)
        assertNull(watched.last().leftAtMillis)
    }

    @Test
    fun `it stays known since when they are on their way`() {
        val watched = StationWatch().seenEachSecond(ridingAt(9.0, seconds = 200))
        val leftAt = watched.first { it.hasLeft }.leftAtMillis

        assertEquals(watched.indexOfFirst { it.hasLeft } * 1_000L, leftAt)
        assertEquals(leftAt, watched.last().leftAtMillis)
    }

    @Test
    fun `a ride that waits at the next lights is still one`() {
        val toTheLights = ridingAt(9.0, seconds = 30)
        val watched = StationWatch().seenEachSecond(toTheLights + List(90) { toTheLights.last() })

        assertTrue(watched.drop(30).all { it.hasLeft })
    }

    @Test
    fun `a line that comes back past its first station keeps its passengers`() {
        val out = ridingAt(10.0, seconds = 80)
        val watched = StationWatch().seenEachSecond(out + out.reversed())

        assertTrue(watched.last().hasLeft)
        assertEquals("they are there again, but not to wait for the ride", watched[out.size].lastThereAtMillis, watched.last().lastThereAtMillis)
    }

    @Test
    fun `whoever drives another way, or was never near the station, has not boarded there`() {
        assertFalse(StationWatch().seenEachSecond(ridingAt(12.0), isAlongRide = false).any { it.hasLeft })
        assertFalse(StationWatch().seenEachSecond(ridingAt(12.0, from = 400.0)).any { it.hasLeft })
    }

    @Test
    fun `after a while without positions the ride is known within a few seconds`() {
        val waiting = StationWatch().seenEachSecond(List(10) { 5.0 }).last()
        val outOfTheTunnel = waiting.seenEachSecond((0..20).map { 600.0 + it * 12.0 }, fromSecond = 70)

        assertTrue(outOfTheTunnel.take(6).last().hasLeft)
        assertFalse("nor can they have walked there", outOfTheTunnel.first().hasLeft)
    }

    @Test
    fun `any usable position tells who is at the station, but only exact ones tell a ride`() {
        val seen = StationWatch().seenAt(100.0, 10.0, true, 1_000L).seenRoughlyAt(140.0, 2_000L)
        assertEquals(2_000L, seen.seenAt(160.0, 10.0, true, 3_000L).seenRoughlyAt(200.0, 4_000L).lastThereAtMillis)
        assertNull(StationWatch().seenRoughlyAt(200.0, 1_000L).lastThereAtMillis)

        val roughly = ridingAt(12.0).foldIndexed(StationWatch()) { second, watch, meters -> watch.seenRoughlyAt(meters, second * 1_000L) }
        assertFalse(roughly.hasLeft)
        val riding = StationWatch().seenEachSecond(ridingAt(12.0, seconds = 30)).last()
        assertTrue("nor do they end one", riding.seenRoughlyAt(100.0, 31_000L).hasLeft)
    }

    /** What is known after each second of somebody who is so many metres away from the station then. */
    private fun StationWatch.seenEachSecond(
        distances: List<Double>,
        fromSecond: Int = 0,
        accuracyMeters: Double = 10.0,
        isAlongRide: Boolean = true,
    ): List<StationWatch> = distances.withIndex()
        .runningFold(this) { watch, (second, meters) -> watch.seenAt(meters, accuracyMeters, isAlongRide, (fromSecond + second) * 1_000L) }
        .drop(1)

    /** Metres away from the station each second of a ride that speeds up to [metersPerSecond] by one each second. */
    private fun ridingAt(metersPerSecond: Double, seconds: Int = 60, from: Double = 0.0): List<Double> =
        (1..seconds).runningFold(from) { meters, second -> meters + minOf(second.toDouble(), metersPerSecond) }
}
