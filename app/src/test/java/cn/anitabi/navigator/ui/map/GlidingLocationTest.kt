package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlidingLocationTest {
    private val start = GeoPoint(35.0, 135.0)

    @Test
    fun theDotStartsAtTheOldPositionAndEndsAtTheNewOne() {
        val end = GeoPoint(35.0004, 135.0006)

        assertEquals(start, locationBetween(start, end, 0f))
        assertEquals(end, locationBetween(start, end, 1f))
        val middle = locationBetween(start, end, 0.5f)
        assertEquals(35.0002, middle.latitude, 1e-9)
        assertEquals(135.0003, middle.longitude, 1e-9)
    }

    @Test
    fun aFractionOutsideTheGlideStaysOnItsEnds() {
        val end = GeoPoint(35.001, 135.001)

        assertEquals(start, locationBetween(start, end, -0.4f))
        assertEquals(end, locationBetween(start, end, 1.7f))
    }

    @Test
    fun theDotTakesTheShortWayAcrossTheDateLine() {
        val west = GeoPoint(0.0, 179.9998)
        val east = GeoPoint(0.0, -179.9998)

        val middle = locationBetween(west, east, 0.5f)

        assertEquals(180.0, kotlin.math.abs(middle.longitude), 1e-6)
        assertTrue(TourOptimizer.haversineMeters(west, middle) < 30.0)
    }

    @Test
    fun aStepOfAWalkOrATrainGlides() {
        assertTrue(glidesBetween(start, GeoPoint(35.00001, 135.0)))
        assertTrue(glidesBetween(start, GeoPoint(35.0008, 135.0)))
    }

    @Test
    fun aCorrectionOfHundredsOfMetresJumps() {
        assertFalse(glidesBetween(start, GeoPoint(35.004, 135.0)))
    }

    @Test
    fun aShiverOfCentimetresIsNotAnimated() {
        assertFalse(glidesBetween(start, GeoPoint(35.000001, 135.0)))
        assertFalse(glidesBetween(start, start))
    }
}
