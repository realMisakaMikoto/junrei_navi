package cn.anitabi.navigator.ui.map

import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.RoutePosition
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the arrow on the user's dot points, and how the map follows it. */
class UserHeadingTest {
    private val here = GeoPoint(0.0, 0.0)

    @Test
    fun `a walker faces where the phone points`() {
        assertEquals(10f, userHeading(onFoot = true, phone = 10f, route = onRoute(90f), moved = 200f))
        assertEquals("without a compass the last movement tells it", 200f, userHeading(true, null, onRoute(90f), 200f))
        assertEquals(90f, userHeading(true, null, onRoute(90f), null))
    }

    @Test
    fun `on wheels the road tells it, and off the road the last movement`() {
        assertEquals(90f, userHeading(onFoot = false, phone = 10f, route = onRoute(90f), moved = 200f))
        assertEquals(200f, userHeading(false, 10f, onRoute(90f, offsetMeters = 45.0), 200f))
        assertEquals(10f, userHeading(false, 10f, null, null))
        assertNull(userHeading(false, null, null, null))
    }

    @Test
    fun `a movement counts only from five meters on`() {
        val still = Movement(here).to(GeoPoint(0.00003, 0.0)) // 3 m
        assertNull(still.bearing)
        assertEquals("the start stays, so slow steps add up", here, still.from)

        val east = still.to(GeoPoint(0.0, 0.0001)) // 11 m
        assertEquals(90f, requireNotNull(east.bearing), 0.5f)
        assertEquals(90f, requireNotNull(east.to(GeoPoint(0.00001, 0.0001)).bearing), 0.5f)
    }

    @Test
    fun `turning goes the short way round`() {
        assertEquals(370f, nearestAngle(350f, 10f), 0.01f)
        assertEquals(-10f, nearestAngle(10f, 350f), 0.01f)
        assertEquals(120f, nearestAngle(90f, 120f), 0.01f)
        assertEquals("after many turns still by 20 degrees", 730f, nearestAngle(710f, 10f), 0.01f)
    }

    @Test
    fun `the faster the user is the more of the road shows`() {
        val walk = followFraming(TravelMode.WALK, isHeadingUp = true)
        val bike = followFraming(TravelMode.BIKE, isHeadingUp = true)
        val drive = followFraming(TravelMode.DRIVE, isHeadingUp = true)

        assertTrue(walk.zoom > bike.zoom && bike.zoom > drive.zoom)
        assertEquals("a walker's map lies flat", 0.0, walk.tilt, 0.0)
        assertTrue(bike.tilt > 0.0)
        assertEquals("with north up nothing leans", 0.0, followFraming(TravelMode.DRIVE, isHeadingUp = false).tilt, 0.0)
        assertFalse("a train does not turn the map", followFraming(TravelMode.TRANSIT, isHeadingUp = true).isHeadingUp)
    }

    @Test
    fun `with the way ahead on top the user stands in the lower third`() {
        val insets = MapInsetsPx(left = 0, top = 300, right = 0, bottom = 600)
        val viewport = IntSize(1_080, 2_400)

        val headingUp = followPadding(followFraming(TravelMode.WALK, isHeadingUp = true), insets, viewport)
        assertArrayEquals(doubleArrayOf(0.0, 800.0, 0.0, 600.0), headingUp, 0.0)
        // The camera's target is the middle of what the padding leaves free.
        assertEquals(1_300.0, (headingUp[1] + viewport.height - headingUp[3]) / 2, 0.0)

        val northUp = followPadding(followFraming(TravelMode.WALK, isHeadingUp = false), insets, viewport)
        assertArrayEquals(doubleArrayOf(0.0, 300.0, 0.0, 600.0), northUp, 0.0)
    }

    @Test
    fun `a card that leaves no room never turns the padding inside out`() {
        val padding = followPadding(
            followFraming(TravelMode.WALK, isHeadingUp = true),
            MapInsetsPx(left = 0, top = 900, right = 0, bottom = 700),
            IntSize(1_080, 1_400),
        )
        assertTrue(padding[1] + padding[3] <= 1_400.0)
    }

    private fun onRoute(bearing: Float, offsetMeters: Double = 4.0) =
        RoutePosition(here, alongMeters = 10.0, lengthMeters = 100.0, offsetMeters = offsetMeters, segmentIndex = 0, bearingDegrees = bearing)
}
