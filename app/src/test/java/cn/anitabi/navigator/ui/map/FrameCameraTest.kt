package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng

/** How close a route map goes to hold several places, and where they lie on it. */
class FrameCameraTest {
    private val a = GeoPoint(1.0, 1.0)
    private val b = GeoPoint(1.00001, 1.00002)
    private val clear = MapInsetsPx(left = 10, top = 20, right = 30, bottom = 40)

    /** A map that would have to go as close as [zoom] for its places to fill it. */
    private fun fitted(places: List<GeoPoint>, zoom: Double): CameraPosition? = frameCamera(places, clear) { bounds, sides ->
        assertArrayEquals(intArrayOf(10, 20, 30, 40), sides)
        CameraPosition.Builder().target(bounds.center).zoom(zoom).bearing(77.0).tilt(30.0).build()
    }

    @Test
    fun placesAFewMetresApartLeaveTheStreetsAroundThemOnTheMap() {
        assertEquals(MAX_FRAME_ZOOM, fitted(listOf(a, b), zoom = 21.4)!!.zoom, 0.0)
        assertEquals("Further apart they fill it", 12.5, fitted(listOf(a, b), zoom = 12.5)!!.zoom, 0.0)
    }

    @Test
    fun theFrameLiesFlatWithNorthUpInWhatIsFree() {
        val camera = fitted(listOf(a, b), zoom = 12.5)!!
        assertEquals(LatLng(1.000005, 1.00001), camera.target)
        assertEquals(0.0, camera.bearing, 0.0)
        assertEquals(0.0, camera.tilt, 0.0)
        assertArrayEquals(doubleArrayOf(10.0, 20.0, 30.0, 40.0), camera.padding, 0.0)
    }

    @Test
    fun onePlaceIsShownWithItsNeighbourhood() {
        val alone = frameCamera(listOf(a, a), clear) { _, _ -> error("One place has no bounds to hold") }!!
        assertEquals(LatLng(1.0, 1.0), alone.target)
        assertEquals(14.0, alone.zoom, 0.0)
        assertArrayEquals(doubleArrayOf(10.0, 20.0, 30.0, 40.0), alone.padding, 0.0)
    }

    @Test
    fun aMapOfAnotherShapeKeepsThePlaceInTheMiddleOfWhatIsFree() {
        val upright = CameraPosition.Builder().target(LatLng(1.0, 2.0)).zoom(15.5).bearing(40.0).tilt(45.0)
            .padding(1.0, 2.0, 3.0, 4.0).build()
        val onItsSide = upright.within(clear)
        assertArrayEquals(doubleArrayOf(10.0, 20.0, 30.0, 40.0), onItsSide.padding, 0.0)
        assertEquals("Nothing else changes", upright, onItsSide.within(MapInsetsPx(1, 2, 3, 4)))
    }

    @Test
    fun aMapThatCannotTellLeavesTheCameraAlone() {
        assertNull(frameCamera(listOf(a, b), clear) { _, _ -> null })
    }
}
