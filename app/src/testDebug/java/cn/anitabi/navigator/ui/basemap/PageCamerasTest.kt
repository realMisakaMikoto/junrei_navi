package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.RoutePose
import org.junit.Assert.*
import org.junit.Test

class PageCamerasTest {
    private val here = SampleScene.stop.coordinate
    private val layout = MapLayout(1080, 2140, DiscoveryMapPadding(32, 160, 48, 940), 3f, 7)

    @Test fun restoredBearingCannotLockTheMapWhenTheCompassIsHidden() {
        val saved = DiscoveryCameraPosition(here, 13.375f)
        for (bearing in listOf(0f, 0.001f, -0.74f, 1f, 359f, 359.99f, 360.25f)) {
            assertEquals(saved, saved.copy(bearing = bearing).restoredDiscoveryView())
        }
        for (bearing in listOf(1.01f, 15f, 90f, 358.9f)) {
            val turned = saved.copy(bearing = bearing)
            assertSame(turned, turned.restoredDiscoveryView())
        }
        assertEquals(.5f, RoutePose(here, 14.0, .5).businessPosition().bearing)
    }

    @Test fun routeScaleIsCheckedInPhysicalScreenPixels() {
        val pose = RoutePose(here, 14.0, 0.0)
        val camera = BusinessCamera(pose.businessPosition(), layout, 4)
        val east = here.copy(longitude = here.longitude + 360.0 / 65536)
        assertEquals(532f, camera.project(here).x, .01f)
        assertEquals(680f, camera.project(here).y, .01f)
        // At route zoom 14, 1/65536 of a 512dp world is 128dp, 384 physical pixels.
        assertEquals(916f, camera.project(east).x, .01f)
        assertEquals(14.0, camera.position.routePose().zoom, 0.0)
        assertEquals(90.0, DiscoveryCameraPosition(here, 18f, 90f).routePose().bearing, 0.0)
        assertThrows(IllegalArgumentException::class.java) { pose.copy(tilt = 45.0).businessPosition() }
    }

    @Test fun dateLineFramesTakeTheNarrowLongitudeArcButCannotEnterStreet() {
        val points = listOf(GeoPoint(10.0, 179.99), GeoPoint(10.0, -179.99))
        val fit = fitPosition(points, 700, 700, 3f, 15f)
        assertTrue(kotlin.math.abs(fit.center.longitude) > 179.9)
        assertTrue(fit.zoom > 13f)
        val camera = BusinessCamera(fit, layout, 1)
        assertNull(camera.footprint(100f))
        for (point in points) assertTrue(layout.content.contains(camera.project(point)))
    }

    @Test fun nearbyFollowFramesCoalesceWhileAJapanJumpAndManualFramingTakePriority() {
        val camera = BusinessCamera(SampleScene.shanghai, layout, 1)
        val updates = FollowUpdates()
        val fixes = (1..50).map { camera.position.copy(center = here.copy(longitude = here.longitude + it * .000001)) }
        for (fix in fixes) assertNull(updates.offer(camera, fix, pending = true))
        assertEquals(fixes.last(), updates.take())
        assertNull(updates.take())
        assertNull(updates.offer(camera, camera.position, pending = false))
        assertEquals(fixes.first(), updates.offer(camera, fixes.first(), pending = false))
        updates.offer(camera, fixes.last(), pending = true)
        val japan = camera.position.copy(center = GeoPoint(35.66, 139.67))
        assertEquals(japan, updates.offer(camera, japan, pending = true))
        assertFalse(updates.waiting)
        val overview = camera.position.copy(zoom = 10f)
        assertEquals(overview, updates.offer(camera, overview, pending = true))
    }

    @Test fun aContinuousCompassDoesNotRestartAnInFlightHandoff() {
        val camera = BusinessCamera(SampleScene.shanghai, layout, 1)
        val updates = FollowUpdates()
        for (angle in 1..90) {
            assertNull(updates.offer(camera, camera.position.copy(bearing = angle.toFloat()), pending = true))
        }
        assertEquals(camera.position.copy(bearing = 90f), updates.take())
        assertNull(updates.take())
        val east = camera.position.copy(bearing = 90f)
        assertEquals(east, updates.offer(camera, east, pending = false))
    }

    @Test fun asymmetricCardAndRotationPreserveTheFollowAnchor() {
        val camera = BusinessCamera(DiscoveryCameraPosition(here, 17f, 90f), layout, 22)
        val follow = camera.snapshot(SampleScene.stop, here, Scene.WALK_FOLLOW)
        assertNull(follow.selectedId)
        assertEquals(ScreenPoint(532f, 680f), follow.pixel)
        assertEquals(Scene.WALK_FOLLOW, follow.scene)
        val next = camera.move(follow.pixel, ScreenPoint(391f, 731f), .75f)
        assertTrue(next.project(here).distance(ScreenPoint(391f, 731f)) < .01f)
        assertNotEquals(here, next.position.routePose().center)
    }

    @Test fun aWalkingTransferUsesTransitPermissionAndNotThePreviewOrWalkFollowGate() {
        val leg = TourLeg(here, here, TravelMode.WALK, emptyList(), emptyList(), 0.0, 0.0, "TEST_ONLY")
        val map = RouteMapContent(listOf(SampleScene.stop), listOf(leg))
        assertEquals(Scene.WALK_PREVIEW, map.scene(false, null))
        assertEquals(Scene.WALK_FOLLOW, map.scene(true, 0))
        assertEquals(Scene.TRANSIT, map.copy(transit = true).scene(true, 0))
        assertEquals(Scene.CYCLE, map.copy(legs = listOf(leg.copy(mode = TravelMode.BIKE))).scene(true, 0))
        assertEquals(Scene.DRIVE, map.copy(legs = listOf(leg.copy(mode = TravelMode.DRIVE))).scene(true, 0))
        val limited = grants.copy(scenes = setOf(Scene.WALK_PREVIEW))
        for (scene in Scene.entries - Scene.WALK_PREVIEW) {
            assertTrue(BasemapPolicy.decide(scene, limited, Coverage.INSIDE, Engine.MAINLAND, 17.0).stopCurrent)
        }
    }
}
