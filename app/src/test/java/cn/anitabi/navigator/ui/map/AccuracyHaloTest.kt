package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccuracyHaloTest {
    @Test
    fun everyCornerIsTheRadiusAwayFromTheCentre() {
        for (center in listOf(GeoPoint(35.68, 139.76), GeoPoint(1.3, 103.8), GeoPoint(64.1, -21.9))) {
            val ring = accuracyRing(center, radiusMeters = 40.0)

            ring.forEach { vertex ->
                val distance = TourOptimizer.haversineMeters(center, GeoPoint(vertex.latitude, vertex.longitude))
                assertEquals(40.0, distance, 0.5)
            }
        }
    }

    @Test
    fun theRingIsClosed() {
        val ring = accuracyRing(GeoPoint(35.0, 135.0), radiusMeters = 25.0, vertices = 12)

        assertEquals(13, ring.size)
        assertEquals(ring.first(), ring.last())
    }

    @Test
    fun theRingStaysInOnePieceAcrossTheDateLine() {
        val ring = accuracyRing(GeoPoint(10.0, 179.9999), radiusMeters = 200.0)

        assertTrue(ring.any { it.longitude > 180.0 })
        assertTrue(ring.zipWithNext().all { (a, b) -> kotlin.math.abs(a.longitude - b.longitude) < 1.0 })
    }

    @Test
    fun theRingNearAPoleKeepsAFiniteWidth() {
        val ring = accuracyRing(GeoPoint(89.9999, 0.0), radiusMeters = 100.0)

        assertTrue(ring.all { it.latitude in -90.0..90.0 && it.longitude.isFinite() })
    }

    @Test
    fun noDiscWithoutACentreOrARadius() {
        assertTrue(accuracyHalo(null, 50f).features().orEmpty().isEmpty())
        assertTrue(accuracyHalo(GeoPoint(35.0, 135.0), 0f).features().orEmpty().isEmpty())
        assertEquals(1, accuracyHalo(GeoPoint(35.0, 135.0), 50f).features().orEmpty().size)
    }
}
