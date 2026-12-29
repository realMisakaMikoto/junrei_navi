package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalMapLauncherTest {
    private val destination = GeoPoint(31.2304, 121.4737)

    @Test
    fun `Google Maps plans from the phone's own position`() {
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=31.230400%2C121.473700&travelmode=transit",
            url(GOOGLE_MAPS, TravelMode.TRANSIT),
        )
    }

    @Test
    fun `AMap gets WGS-84 coordinates and is told to convert them`() {
        assertEquals(
            "amapuri://route/plan/?sourceApplication=cn.anitabi.navigator&dlat=31.230400&dlon=121.473700" +
                "&dname=A%20%26%20B&dev=1&t=1",
            url(AMAP_MAPS, TravelMode.TRANSIT, name = " A & B\n"),
        )
    }

    @Test
    fun `a ride opens in AMap from the stop to get on at to the one to get off at`() {
        val bus = TourLeg(
            from = GeoPoint(31.2351, 121.4801), to = destination, mode = TravelMode.TRANSIT, geometry = emptyList(), steps = emptyList(),
            distanceMeters = 900.0, durationSeconds = 300.0, source = "T",
            transit = TransitLegDetails("BUS", "20路", departureStop = "甲站", arrivalStop = "乙站"),
        )
        assertEquals(
            "amapuri://route/plan/?sourceApplication=app&slat=31.235100&slon=121.480100&sname=%E7%94%B2%E7%AB%99" +
                "&dlat=31.230400&dlon=121.473700&dname=%E4%B9%99%E7%AB%99&dev=1&t=1",
            MapTarget.ride(bus).link(AMAP_MAPS, "app"),
        )
    }

    @Test
    fun `every mode has its own name in both apps`() {
        val google = mapOf("driving" to TravelMode.DRIVE, "walking" to TravelMode.WALK, "bicycling" to TravelMode.BIKE)
        val amap = mapOf("0" to TravelMode.DRIVE, "2" to TravelMode.WALK, "3" to TravelMode.BIKE)
        google.forEach { (name, mode) -> assertTrue(url(GOOGLE_MAPS, mode).endsWith("&travelmode=$name")) }
        amap.forEach { (name, mode) -> assertTrue(url(AMAP_MAPS, mode).endsWith("&t=$name")) }
    }

    @Test
    fun `numbers are written with points in every language`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertTrue(url(AMAP_MAPS, TravelMode.WALK).contains("dlat=31.230400&"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `an empty name is left out and a long one is cut`() {
        assertFalse(url(AMAP_MAPS, TravelMode.WALK, name = " \t").contains("dname"))
        assertTrue(url(AMAP_MAPS, TravelMode.WALK, name = "x".repeat(300)).contains("&dname=${"x".repeat(100)}&"))
    }

    @Test
    fun `Baidu receives WGS84 and all four travel modes, a generic app receives a place only`() {
        val modes = listOf(TravelMode.BIKE to "riding", TravelMode.DRIVE to "driving", TravelMode.WALK to "walking", TravelMode.TRANSIT to "transit")
        modes.forEach { (mode, tag) ->
            val link = url(BAIDU_MAPS, mode)
            assertTrue(link.startsWith("baidumap://map/direction?"))
            assertTrue(link.contains("destination=31.230400%2C121.473700&coord_type=wgs84&mode=$tag&"))
            assertTrue(url("other", mode).startsWith("geo:31.230400,121.473700?q="))
        }
    }

    @Test
    fun `a missing default never silently selects another package`() {
        val maps = listOf(MapOption(BAIDU_MAPS, "百度地图", false), MapOption("viewer", "地点", true))
        assertEquals(null, defaultMap(maps, null))
        assertEquals(null, defaultMap(maps, GOOGLE_MAPS))
        assertEquals(maps.first(), defaultMap(maps, BAIDU_MAPS))
        assertEquals(maps.last(), defaultMap(maps, "viewer"))
        assertEquals(null, defaultMap(emptyList(), BAIDU_MAPS))
    }

    private fun url(app: String, mode: TravelMode, name: String = "TEST_ONLY") =
        MapTarget(name, destination, mode).link(app, "cn.anitabi.navigator")
}
