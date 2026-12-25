package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkWatchTest {
    @Test
    fun `whoever goes along a walk for a quarter of a minute is on it`() {
        assertEquals(listOf(null, WALK), underWay(secondsOf(ON_FOOT, 16)).takeLast(2))
        assertEquals("standing there as well", WALK, underWay(secondsOf(0.0, 16)).last())
        assertNull("no walk comes by there", underWay(secondsOf(ON_FOOT, 60), walks = emptySet()).last())
    }

    @Test
    fun `a bus that comes by a walk and waits at the lights there is still a bus`() {
        val rides = secondsOf(BUS, 20)
        val waits = List(75) { rides.last() }

        assertEquals(setOf<Int?>(null), underWay(rides + waits).toSet())
    }

    @Test
    fun `whoever gets off where they are seen is on the walk a minute and a half later`() {
        val rides = secondsOf(BUS, 20)
        val walks = secondsOf(ON_FOOT, 120).map { rides.last() + it }

        val underWay = underWay(rides + walks)

        assertEquals(setOf<Int?>(null), underWay.take(20 + 85).toSet())
        assertEquals(setOf<Int?>(WALK), underWay.drop(20 + 105).toSet())
    }

    @Test
    fun `whoever was seen going faster than on foot has ridden for a while`() {
        val rides = secondsOf(BUS, 20)
        val watch = (rides + List(20) { rides.last() }).foldIndexed(WalkWatch()) { second, watch, metres -> watch.after(seen(metres, second), emptySet()) }

        assertTrue(watch.hasRidden(millis = 30_000L, nowMillis = millisAt(39)))
        assertFalse(watch.hasRidden(millis = 5_000L, nowMillis = millisAt(39)))
        assertFalse(secondsOf(ON_FOOT, 40).foldIndexed(WalkWatch()) { second, watch, metres -> watch.after(seen(metres, second), emptySet()) }.hasRidden(60_000L, millisAt(39)))
    }

    @Test
    fun `whoever comes out of a tunnel is not taken to be riding still`() {
        val beforeTheTunnel = secondsOf(BUS, 20)
        val outside = secondsOf(ON_FOOT, 16).map { 4_000.0 + it }

        val watch = beforeTheTunnel.foldIndexed(WalkWatch()) { second, watch, metres -> watch.after(seen(metres, second), setOf(WALK)) }
        val after = outside.foldIndexed(watch) { second, before, metres -> before.after(seen(metres, 600 + second), setOf(WALK)) }

        assertEquals(WALK, after.walkUnderWay(millisAt(615)))
    }

    @Test
    fun `a few positions gone astray do not begin the walk anew, and a longer way round does`() {
        fun lastOf(secondsAway: Int): Int? = (0 until 14 + secondsAway).fold(WalkWatch()) { watch, second ->
            watch.after(seen(second * ON_FOOT, second), if (second in 10 until 10 + secondsAway) emptySet() else setOf(WALK))
        }.walkUnderWay(millisAt(13 + secondsAway))

        assertEquals(WALK, lastOf(secondsAway = 5))
        assertNull(lastOf(secondsAway = 15))
    }

    @Test
    fun `positions that come seldom do not begin the walk anew either`() {
        for (everySeconds in listOf(12, 20, 28)) {
            val onFoot = (0..60 step everySeconds).fold(WalkWatch()) { watch, second -> watch.after(seen(second * ON_FOOT, second), setOf(WALK)) }
            assertEquals("every $everySeconds s", WALK, onFoot.walkUnderWay(millisAt(60 / everySeconds * everySeconds)))
        }
    }

    @Test
    fun `a position that is off by as much as it says does not turn a walk into a ride`() {
        val watch = (0..30).fold(WalkWatch()) { watch, second ->
            val isRough = second < 15
            val metres = second * ON_FOOT + if (isRough) 40.0 else 0.0
            watch.after(seen(metres, second, accuracyMeters = if (isRough) 45.0 else 5.0), setOf(WALK))
        }

        assertEquals(WALK, watch.walkUnderWay(millisAt(30)))
    }

    @Test
    fun `of two walks that come by there it is the later one`() {
        assertEquals(LATER_WALK, underWay(secondsOf(ON_FOOT, 20), walks = setOf(WALK, LATER_WALK)).last())
    }

    /** What is said after each second at the next of [metres] along the walks. */
    private fun underWay(metres: List<Double>, walks: Set<Int> = setOf(WALK)): List<Int?> {
        var watch = WalkWatch()
        return metres.mapIndexed { second, along ->
            watch = watch.after(seen(along, second), walks)
            watch.walkUnderWay(millisAt(second))
        }
    }

    private companion object {
        const val WALK = 2
        const val LATER_WALK = 4
        const val ON_FOOT = 1.25
        const val BUS = 9.0
        const val METERS_PER_DEGREE = 111_195.0

        fun secondsOf(metersPerSecond: Double, seconds: Int): List<Double> = List(seconds) { it * metersPerSecond }

        fun millisAt(second: Int): Long = 1_797_000_000_000L + second * 1_000L

        fun seen(metres: Double, second: Int, accuracyMeters: Double = 10.0) =
            WalkWatch.Seen(GeoPoint(metres / METERS_PER_DEGREE, 0.0), accuracyMeters, millisAt(second))
    }
}
