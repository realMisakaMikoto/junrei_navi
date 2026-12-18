package cn.anitabi.navigator.core.geo

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Public landmarks only; no position here was ever read from a device. */
class Gcj02Test {
    private val cities = listOf(
        GeoPoint(39.9087, 116.3975),
        GeoPoint(31.2304, 121.4737),
        GeoPoint(23.1291, 113.2644),
        GeoPoint(30.5728, 104.0668),
        GeoPoint(43.8256, 87.6168),
        GeoPoint(45.8038, 126.5350),
    )

    @Test fun shiftInBeijingIsTheKnownHalfKilometreToTheEast() {
        val shifted = Gcj02.fromWgs84(cities.first())
        assertEquals(0.0014, shifted.latitude - cities.first().latitude, 0.0004)
        assertEquals(0.0062, shifted.longitude - cities.first().longitude, 0.0006)
    }

    @Test fun shiftAcrossTheMainlandStaysWithinAKilometre() {
        cities.forEach { city ->
            val meters = TourOptimizer.haversineMeters(city, Gcj02.fromWgs84(city))
            assertTrue("shift of $meters m", meters in 50.0..1_000.0)
        }
    }

    @Test fun turningBackLandsWithinTenCentimetres() {
        cities.forEach { city ->
            val back = Gcj02.toWgs84(Gcj02.fromWgs84(city))
            assertTrue(TourOptimizer.haversineMeters(city, back) < 0.1)
        }
    }
}
