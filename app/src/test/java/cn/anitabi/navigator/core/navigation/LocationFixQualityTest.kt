package cn.anitabi.navigator.core.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationFixQualityTest {
    @Test
    fun `accuracy sorts a fix into what it is exact enough for`() {
        assertEquals(LocationFixQuality.PRECISE, locationFixQuality(0.0))
        assertEquals(LocationFixQuality.PRECISE, locationFixQuality(50.0))
        assertEquals(LocationFixQuality.STATION, locationFixQuality(50.1))
        assertEquals(LocationFixQuality.STATION, locationFixQuality(150.0))
        assertEquals(LocationFixQuality.UNUSABLE, locationFixQuality(150.1))
        assertEquals(LocationFixQuality.UNUSABLE, locationFixQuality(2_000.0))
    }

    @Test
    fun `an accuracy nobody gave is no better than a coarse one`() {
        assertEquals(LocationFixQuality.UNUSABLE, locationFixQuality(Double.POSITIVE_INFINITY))
        assertEquals(LocationFixQuality.UNUSABLE, locationFixQuality(Double.MAX_VALUE))
        assertEquals(LocationFixQuality.UNUSABLE, locationFixQuality(Double.NaN))
        assertEquals(LocationFixQuality.UNUSABLE, locationFixQuality(-1.0))
    }

    @Test
    fun `a position is not old before anyone told the time`() {
        assertFalse(LocationFreshness().isStale)
    }

    @Test
    fun `a position is old once more than 30 seconds pass from the first time heard`() {
        val freshness = LocationFreshness()
        freshness.onTime(5_000L)

        freshness.onTime(35_000L)
        assertFalse(freshness.isStale)
        freshness.onTime(35_001L)
        assertTrue(freshness.isStale)
    }

    @Test
    fun `a usable fix makes the position current again and restarts the count`() {
        val freshness = LocationFreshness()
        freshness.onTime(0L)
        freshness.onTime(40_000L)

        freshness.onUsableFix(41_000L)
        assertFalse(freshness.isStale)
        freshness.onTime(71_000L)
        assertFalse(freshness.isStale)
        freshness.onTime(71_001L)
        assertTrue(freshness.isStale)
    }
}
