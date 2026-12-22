package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.TransitLegDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every ride is drawn, named and counted the same way, whichever service planned it. */
class TransitVehicleTest {
    @Test
    fun `every type a route service knows is the vehicle it stands for`() {
        val types = mapOf(
            TransitVehicle.SUBWAY to listOf("SUBWAY", "METRO_RAIL"),
            TransitVehicle.LIGHT_RAIL to listOf("LIGHT_RAIL"),
            TransitVehicle.TRAM to listOf("TRAM"),
            TransitVehicle.MONORAIL to listOf("MONORAIL"),
            TransitVehicle.TRAIN to
                listOf("RAIL", "TRAIN", "HEAVY_RAIL", "COMMUTER_TRAIN", "HIGH_SPEED_TRAIN", "LONG_DISTANCE_TRAIN"),
            TransitVehicle.COACH to listOf("INTERCITY_BUS"),
            TransitVehicle.BUS to listOf("BUS", "TROLLEYBUS", "SHARE_TAXI"),
            TransitVehicle.FERRY to listOf("FERRY"),
            TransitVehicle.CABLE_CAR to listOf("CABLE_CAR", "FUNICULAR", "GONDOLA_LIFT"),
            // The last two stand in where a service names no vehicle at all.
            TransitVehicle.OTHER to listOf("OTHER", "AIRSHIP", "TRANSIT", ""),
        )
        types.forEach { (vehicle, names) -> names.forEach { assertEquals(it, vehicle, transitVehicle(it)) } }
        assertEquals("however it is written", TransitVehicle.SUBWAY, transitVehicle("subway"))
    }

    @Test
    fun `only buses are drawn as a bus`() {
        val bus = TransitVehicle.BUS.picture().name
        assertEquals(listOf(TransitVehicle.COACH, TransitVehicle.BUS), TransitVehicle.entries.filter { it.picture().name == bus })
    }

    @Test
    fun `a leg without a ride is a walk or a taxi`() = with(NavigationFixtures) {
        assertEquals(TransitVehicle.WALK, walk().vehicle())
        assertEquals(TransitVehicle.TAXI, taxi().vehicle())
        assertEquals(TransitVehicle.FERRY, ride(TransitLegDetails("FERRY")).vehicle())
        assertEquals("a ride nobody describes", TransitVehicle.OTHER, ride(null).vehicle())
    }

    @Test
    fun `a ride is called by its line, and without one by its vehicle`() {
        assertEquals("山手线", TransitLegDetails("RAIL", line = "山手线").rideName())
        assertEquals("列车", TransitLegDetails("RAIL").rideName())
        assertEquals("轮渡", TransitLegDetails("FERRY", line = " ").rideName())
        assertEquals("公共交通", TransitLegDetails("TRANSIT").rideName())
    }

    @Test
    fun `the vehicle is said beside a line that does not name it`() {
        assertEquals("有轨电车 荒川线", TransitLegDetails("TRAM", line = "荒川线").rideInWords())
        assertEquals("地铁2号线", TransitLegDetails("SUBWAY", line = "地铁2号线").rideInWords())
        assertEquals("公交", TransitLegDetails("BUS").rideInWords())
        assertEquals("nobody knows which vehicle it is", "7", TransitLegDetails("TRANSIT", line = "7").rideInWords())
        assertNull(TransitVehicle.OTHER.wordBeside("7"))
    }

    @Test
    fun `the direction is said the same way everywhere, where there is one`() {
        assertEquals("开往 池袋", TransitLegDetails("SUBWAY", direction = "池袋").towards())
        assertNull("a circular line has none", TransitLegDetails("SUBWAY").towards())
        assertNull(TransitLegDetails("SUBWAY", direction = " ").towards())
    }

    @Test
    fun `the stop to get off at is one of the stops a ride takes`() {
        assertEquals("坐 4 站", TransitLegDetails("BUS", stopCount = 4).rideLength())
        assertEquals("坐 1 站", TransitLegDetails("BUS", stopCount = 1).rideLength())
        assertNull("nobody says how many", TransitLegDetails("BUS", stopCount = 0).rideLength())
        assertNull(TransitLegDetails("BUS").rideLength())
    }

    @Test
    fun `the stops that are only passed are headed once`() {
        val passed = listOf("一站", "二站")
        assertEquals("坐 3 站 · 途经", TransitLegDetails("BUS", stopCount = 3, intermediateStops = passed).stopsHeading())
        assertEquals("坐 3 站", TransitLegDetails("BUS", stopCount = 3).stopsHeading())
        assertEquals("途经", TransitLegDetails("BUS", intermediateStops = passed).stopsHeading())
        assertNull("a name that is empty tells nothing", TransitLegDetails("BUS", intermediateStops = listOf("")).stopsHeading())
    }
}
