package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import org.junit.Assert.*
import org.junit.Test

class StreetProjectionTest {
    @Test fun previousFollowScaleCannotBecomeACorrectionForTheNewNavigationZoom() {
        val projection = StreetProjection()
        val target = camera(11.75f)
        val shot = target.snapshot(scene = Scene.WALK_FOLLOW)
        val level = projection.initial(shot)
        fun reading(zoom: Float) = requireNotNull(shot.measure(camera(zoom).project))
        fun usable(measurement: Alignment?, previous: Alignment? = null) =
            projection.usableReading(shot, level, shot.pixel, measurement, previous)

        val stale = reading(18f)
        assertEquals(-6.25f, stale.zoomCorrection, .001f)
        assertFalse(usable(stale))
        assertFalse(usable(stale, stale))
        assertFalse(usable(null))
        assertTrue(usable(reading(11.75f), stale))

        val offset = reading(12f)
        assertFalse(usable(offset))
        assertFalse(usable(offset, stale))
        assertTrue(usable(offset, offset))
        val far = offset.copy(dx = target.layout.width.toFloat())
        assertFalse(usable(far, far))
    }

    @Test fun everyPageUsesTheMeasuredScaleCurveForInlandOverviews() {
        val projection = StreetProjection()
        fun shot(zoom: Float) = camera(zoom).snapshot(scene = Scene.DRIVE)
        val wide = shot(9f)
        val first = projection.initial(wide)
        assertTrue(first in 9f..11f)
        assertTrue(projection.accepts(wide, first, wide.pixel))
        projection.observe(shot(16f), 16.8f, Alignment(0f, 0f, 0f, 0f, .001, 0f))
        for (zoom in listOf(8.75f, 10f, 11f, 11.75f, 14f)) {
            val target = shot(zoom)
            val level = projection.initial(target)
            assertEquals(zoom + .8f, level, .001f)
            assertTrue(projection.accepts(target, level, target.pixel))
            assertFalse(projection.accepts(target, 3.99f, target.pixel))
            assertFalse(projection.accepts(target, level - 4f, target.pixel))
        }
        val discovery = camera(9f).snapshot(scene = Scene.DISCOVERY)
        assertTrue(projection.accepts(discovery, first, discovery.pixel))
        val turned = camera(10f, bearing = 3f).snapshot(scene = Scene.WALK_FOLLOW)
        assertFalse(projection.accepts(turned, projection.initial(turned), turned.pixel))
    }

    @Test fun onlyFlatActiveGuidanceCanIssueARotatedStreetCamera() {
        val projection = StreetProjection()
        for (scene in Scene.entries) for (angle in listOf(.3f, 45f, 90f, 180f, 270f, 359.8f)) {
            val c = camera(17f, bearing = angle)
            fun accepted(shot: CameraSnapshot) = projection.accepts(shot, projection.initial(shot), shot.pixel)
            assertFalse(accepted(c.snapshot(scene = scene)))
            val shot = c.snapshot(scene = scene, navigating = true)
            val guidance = scene in setOf(Scene.WALK_FOLLOW, Scene.TRANSIT, Scene.CYCLE, Scene.DRIVE)
            assertEquals("$scene $angle", guidance, accepted(shot))
            assertFalse(accepted(shot.copy(camera = c.copy(position = c.position.copy(tilt = 20f)))))
            assertFalse(accepted(shot.copy(camera = c.copy(position = c.position.copy(bearing = Float.NaN)))))
        }
    }

    @Test fun calibrationUsesMeasuredScaleAndLatitudeNotDiscoveryOffset() {
        val sample = camera(16f).snapshot()
        val scale = StreetProjection()
        val seed = scale.initial(sample)
        val bad = Alignment(0f, 0f, 1f, 1f, .15, .18f)
        scale.observe(sample, 16f, bad)
        assertEquals(seed, scale.initial(sample))
        val good = Alignment(0f, 0f, 1f, 1f, .001, 0f)
        scale.observe(sample, 16.8f, good)
        assertEquals(16.8f, scale.initial(sample), .0001f)
        assertEquals(17.8f, scale.initial(camera(17f, point = GeoPoint(44.0,87.6)).snapshot()), .001f)
        val resized = sample.camera.copy(layout = sample.camera.layout.copy(density = 2f)).snapshot()
        assertEquals(StreetProjection().initial(resized), scale.initial(resized))
    }

    @Test fun invalidProjectionOrLargeCorrectionCannotDispatch() {
        val projection = StreetProjection()
        val shot = camera(16f).snapshot()
        val zoom = projection.initial(shot)
        assertTrue(projection.accepts(shot, zoom, shot.pixel))
        assertFalse(projection.accepts(shot, Float.NaN, shot.pixel))
        assertFalse(projection.accepts(shot, zoom, ScreenPoint(5f,5f)))
        assertFalse(projection.accepts(shot, zoom, ScreenPoint(5f, Float.NaN)))
        assertFalse(projection.accepts(shot, zoom - 4f, shot.pixel))
        assertFalse(projection.accepts(camera(11f).snapshot(), 15f, shot.pixel))
        assertFalse(projection.accepts(camera(16f,bearing = 9f).snapshot(),zoom,shot.pixel))
    }

    @Test fun arbitraryCoordinatesAreSearchTargetsNotStreetGrants() {
        assertEquals(GeoPoint(32.12, 117.36), SampleScene.find("32.12，117.36")?.center)
        assertEquals(GeoPoint(35.68,139.76), SampleScene.find("35.68, 139.76")?.center)
        assertEquals(SampleScene.find("北京"), SampleScene.find("北京市"))
        for (query in listOf("-99,181", "1,2,3", "NaN,90", "90", "0,Infinity", "0,181.5")) {
            assertNull(SampleScene.find(query))
        }
    }
}
