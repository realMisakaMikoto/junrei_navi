package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class BusinessCameraTest {
    // Independent numerical reference, physical pixels. The second fake rounds like an integer screen API.
    private fun reference(c: BusinessCamera, p: GeoPoint, integer: Boolean): ScreenPoint {
        val pos = c.position
        val scale = 256.0 * c.layout.density * 2.0.pow(pos.zoom.toDouble())
        val dx = (p.longitude - pos.center.longitude) / 360.0 * scale
        fun ordinate(lat: Double) = asinh(tan(Math.toRadians(lat))) / (2 * PI)
        val dy = (ordinate(pos.center.latitude) - ordinate(p.latitude)) * scale
        val a = Math.toRadians(pos.bearing.toDouble())
        val center = c.layout.content.center
        fun px(x: Double) = if (integer) round(x).toFloat() else x.toFloat()
        return ScreenPoint(px(center.x + dx*cos(a) + dy*sin(a)), px(center.y - dx*sin(a) + dy*cos(a)))
    }

    @Test fun selectedVisibleThenFollowThenContentCentreAndLayoutReconstruction() {
        val c = camera()
        val selected = PilgrimagePoint("shot-7", "TEST_ONLY", GeoPoint(31.21, 121.471))
        val first = c.snapshot(selected)
        assertEquals("shot-7", first.selectedId)
        assertEquals(621.905f, first.pixel.x, .001f)
        assertEquals(600f, first.pixel.y)
        val out = selected.copy(coordinate = GeoPoint(31.0, 121.47))
        assertNull(c.snapshot(out).selectedId)
        assertEquals(ScreenPoint(552f,600f), c.snapshot(out).pixel)
        assertEquals(c.position.center, c.snapshot(selected, c.position.center).anchor)
        val restored = BusinessCamera(c.position.copy(), MapLayout(2160, 1080,
            DiscoveryMapPadding(480, 40, 0, 40), 3f, 2), 2)
        assertEquals(selected.coordinate, restored.snapshot(selected).anchor)
        assertEquals(1389.905f, restored.snapshot(selected).pixel.x, .002f)
        assertEquals(540f, restored.snapshot(selected).pixel.y)
    }

    @Test fun severalScreensAndTwoFingerFocusUseTheNewCentreEvenWithoutASelectedPoint() {
        var c = camera(16f)
        val initial = c.position.center
        val middle = c.layout.content.center
        repeat(5) { c = c.move(middle, middle.copy(x = middle.x - 1080)) }
        assertEquals(initial.longitude + 5 * 1080.0 * 360 / (256 * 3 * 65536), c.position.center.longitude, 1e-10)
        val marker = GeoPoint(c.position.center.latitude + .0005, c.position.center.longitude - .001)
        val finger = reference(c, marker, false)
        val movedFinger = ScreenPoint(115f, 316f)
        c = c.move(finger, movedFinger, 1.125f, 38f)
        assertTrue(reference(c, marker, false).distance(movedFinger) < .001f)
        val panned = c.position.center
        c = c.move(middle, middle, -7f)
        assertEquals(panned.longitude, c.snapshot().anchor.longitude, 1e-10)
        assertEquals(panned.latitude, c.snapshot().anchor.latitude, 1e-10)
        assertNotEquals(initial, c.position.center)
    }

    @Test fun localScaleRejectsWrongZoomMirroringAndUnmeasurableOrMissingNeighbours() {
        val c = camera(17f, bearing = 30f)
        val snap = c.snapshot()
        assertTrue(requireNotNull(snap.measure { reference(c, it, true) }).acceptable)
        assertNull(snap.measure { null })
        assertNull(snap.measure { ScreenPoint(0f, 0f) })
        assertNull(snap.measure { ScreenPoint(Float.NaN, 0f) })
        val reflected = snap.measure { point ->
            reference(c, point, false).let { it.copy(x = 2 * snap.pixel.x - it.x) }
        }!!
        assertFalse(reflected.acceptable)
        assertEquals(0f, reflected.anchorDp)
        val tooClose = snap.measure { reference(camera(18f, bearing = 30f), it, false) }!!
        assertEquals(-1f, tooClose.zoomCorrection, .001f)
        assertFalse(tooClose.acceptable)
    }

    @Test fun tenMetreSideDifferenceCannotBeDistinguishedFromTheCentreOfAWideStrokeAtEveryZoom() {
        val south = GeoPoint(31.22, 121.45)
        val north = GeoPoint(31.22009, 121.45)
        val offsets = listOf(13f to .61307f, 15f to 2.45228f, 17f to 9.80912f, 19f to 39.23648f)
        for ((zoom, dp) in offsets) {
            val c = camera(zoom, point = south)
            val difference = c.project(south).distance(c.project(north)) / c.layout.density
            assertEquals(dp, difference, .001f)
            val halfWidth = cn.anitabi.navigator.ui.map.RoutePart.PLAIN.width / 2
            assertEquals(zoom <= 15f, difference < halfWidth)
        }
    }

    @Test fun twentyStationaryRoundTripsAndThirtyPerDirectionWithPanning() {
        var c = camera(16.25f, bearing = 27f)
        val shot = PilgrimagePoint("seven", "TEST_ONLY", GeoPoint(31.21037,121.47089))
        val start = c.snapshot(shot).pixel
        val results = mutableMapOf(false to mutableListOf<Alignment>(), true to mutableListOf())
        repeat(50) { i ->
            if (i >= 20) c = c.move(ScreenPoint(300f, 360f), ScreenPoint(123f, 420f), 0f, 2f)
            for (integer in listOf(true, false)) {
                val snap = c.snapshot(shot)
                val result = requireNotNull(snap.measure { reference(c, it, integer) })
                results.getValue(integer) += result
                assertTrue(result.acceptable)
                c = BusinessCamera(c.position.copy(), c.layout, c.revision + 1)
            }
            if (i == 19) assertEquals(0f, start.distance(c.snapshot(shot).pixel))
        }
        for ((integer, runs) in results) {
            fun p95(metric: (Alignment) -> Double) = runs.map(metric).sorted()[ceil(runs.size * .95).toInt()-1]
            println("SYNTHETIC_CAMERA integer=$integer n=" + runs.size +
                " anchorDp95=" + p95 { it.anchorDp.toDouble() } + " controlDp95=" + p95 { it.maxControlDp.toDouble() } +
                " scaleError95=" + p95 { it.scaleError })
        }
    }
}
