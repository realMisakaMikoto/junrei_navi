package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import org.junit.Assert.*
import org.junit.Test

class StreetProjectionTest {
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
