package cn.anitabi.navigator.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Longitudes are synthetic fixtures, named after the regions they stand for. */
class LongitudeSpanTest {
    private fun assertSpan(west: Double, east: Double, span: LongitudeSpan) {
        assertEquals("west", west, span.west, 1e-9)
        assertEquals("east", east, span.east, 1e-9)
    }

    @Test fun `places on one side of the date line keep their plain extent`() {
        assertSpan(135.5, 139.7, shortestLongitudeSpan(listOf(139.7, 135.5, 136.9)))
    }

    @Test fun `places across the Pacific are framed across the date line`() {
        // Tokyo and Honolulu: 62 degrees across the Pacific, not 297 across Asia, Europe and America.
        assertSpan(139.7, 202.2, shortestLongitudeSpan(listOf(139.7, -157.8)))
        // Osaka, Tokyo and New York: 150 degrees across the Pacific instead of 210 the other way.
        assertSpan(135.5, 286.0, shortestLongitudeSpan(listOf(-74.0, 139.7, 135.5)))
    }

    @Test fun `places across Eurasia stay on the plain side`() {
        assertSpan(-0.1, 139.7, shortestLongitudeSpan(listOf(139.7, -0.1)))
    }

    @Test fun `neighbours of the date line make a narrow span`() {
        assertSpan(179.5, 180.0, shortestLongitudeSpan(listOf(-180.0, 179.5)))
        assertSpan(178.75, 180.875, shortestLongitudeSpan(listOf(179.25, -179.125, 178.75)))
    }

    @Test fun `a tie keeps the plain side and one place has no width`() {
        assertSpan(0.0, 180.0, shortestLongitudeSpan(listOf(0.0, 180.0)))
        assertSpan(10.0, 10.0, shortestLongitudeSpan(listOf(10.0, 10.0)))
    }

    @Test fun `a span holds longitudes on both sides of the date line`() {
        val pacific = LongitudeSpan(139.7, 286.0)
        listOf(-74.0, -157.8, 180.0, -180.0, 139.7).forEach { assertTrue("$it", it in pacific) }
        listOf(-0.1, 100.0, -73.9).forEach { assertFalse("$it", it in pacific) }
        assertTrue(10.0 in LongitudeSpan(-20.0, 20.0))
        assertFalse(30.0 in LongitudeSpan(-20.0, 20.0))
    }

    @Test fun `places that fit the screen are all framed`() {
        assertSpan(139.7, 286.0, busiestLongitudeSpan(listOf(139.7, -74.0), maxWidth = 150.0))
    }

    @Test fun `places too wide for the screen are framed where most of them are`() {
        // Fifty places in Japan, two in Paris and one in New York need 214 degrees; the screen shows 180.
        val japan = List(50) { 139.0 + it / 50.0 }
        assertSpan(2.3, 139.98, busiestLongitudeSpan(japan + listOf(2.3, 2.4, -74.0), maxWidth = 180.0))
        // Every place counts, also several at one spot.
        assertSpan(-74.0, 2.3, busiestLongitudeSpan(List(3) { -74.0 } + listOf(2.3, 139.0), maxWidth = 100.0))
    }
}
