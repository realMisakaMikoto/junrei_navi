package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Town.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which positions nobody can have come to since the last one. */
class TravelModeLimitsTest {
    private val here = TimedLocation(at(0, 0), 1_000_000L)

    @Test
    fun `nobody gets far in a few seconds, with a bike, a car and a train further than on foot`() {
        val furthest = listOf(TravelMode.WALK, TravelMode.BIKE, TravelMode.DRIVE, TravelMode.TRANSIT).map { mode ->
            (0..2_000).last { !mode.hasGoneAstray(here, after(seconds = 10, meters = it)) }
        }

        assertEquals(listOf(80, 150, 430, 1_230), furthest)
    }

    @Test
    fun `positions waver around somebody who stands still`() = TravelMode.entries.forEach { mode ->
        assertFalse("$mode", mode.hasGoneAstray(here, after(seconds = 0, meters = 25)))
        assertTrue("$mode", mode.hasGoneAstray(here, after(seconds = 0, meters = 35)))
    }

    /** Otherwise somebody on foot who takes a taxi, or was not seen on a train, would not be believed for a long time. */
    @Test
    fun `a new place is believed when nothing else was seen for a while`() {
        assertTrue(TravelMode.WALK.hasGoneAstray(here, after(seconds = 20, meters = 5_000)))
        assertFalse(TravelMode.WALK.hasGoneAstray(here, after(seconds = 21, meters = 5_000)))
    }

    @Test
    fun `a clock that was set back makes no position a stray one`() {
        assertFalse(TravelMode.WALK.hasGoneAstray(here, after(seconds = -3_600, meters = 5_000)))
    }

    private fun after(seconds: Int, meters: Int) = TimedLocation(at(meters, 0), here.atEpochMillis + seconds * 1_000L)
}
