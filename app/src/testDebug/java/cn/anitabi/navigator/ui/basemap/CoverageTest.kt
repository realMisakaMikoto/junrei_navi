package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

internal fun camera(
    zoom: Float = 15f, revision: Long = 1, point: GeoPoint = GeoPoint(31.21, 121.47),
    bearing: Float = 0f, tilt: Float = 0f, layoutVersion: Long = 1,
) = BusinessCamera(DiscoveryCameraPosition(point, zoom, bearing, tilt),
    MapLayout(1080, 2160, DiscoveryMapPadding(36, 120, 12, 1080), 3f, layoutVersion), revision)

class CoverageTest {
    // TEST_ONLY. Small abstract planar polygons, with coordinates in (x,y) order here.
    private fun ring(vararg pairs: Int) = pairs.toList().chunked(2).map { GeoPoint(it[1].toDouble(), it[0].toDouble()) }
    private fun box(w: Int, s: Int, e: Int, n: Int) = ring(w,s, e,s, e,n, w,n, w,s)
    private fun bounds(w: Int, s: Int, e: Int, n: Int) = RequestBounds(w.toDouble(), s.toDouble(), e.toDouble(), n.toDouble())
    private val outer = box(0,0,12,12)
    private val cut = box(5,5,7,7)
    private val land = Area(AreaKind.MAINLAND, outer)
    private fun cover(vararg areas: Area) = ViewportCoverage.testOnly(areas.toList())

    @Test fun internalSeamsAreDissolvedAndDisjointIslandsRemainSeparate() {
        val region = cover(land, Area(AreaKind.MAINLAND, box(12,0,18,12)), Area(AreaKind.MAINLAND, box(21,0,25,5)))
        assertEquals(Coverage.INSIDE, region.classify(bounds(10,3,14,7)))
        assertEquals(Coverage.INSIDE, region.classify(bounds(22,1,24,4)))
        assertEquals(Coverage.MIXED, region.classify(bounds(16,1,22,4)))
        assertEquals(Coverage.MIXED, region.classify(bounds(0,1,4,8)))
        assertEquals(Coverage.EXCLUDED, region.classify(bounds(19,1,20,3)))
    }

    @Test fun aHoleAnEnclaveOrConcaveCoastInsideFourGoodCornersAlwaysBlocks() {
        val view = bounds(2,2,10,10)
        val lake = cover(land.copy(holes = listOf(cut)))
        assertEquals(Coverage.MIXED, lake.classify(view))
        assertEquals(Coverage.MIXED, lake.classify(bounds(3,4,5,6)))
        assertEquals(Coverage.MIXED, cover(land, Area(AreaKind.EXCLUDED, cut)).classify(view))
        assertEquals(Coverage.SPECIAL, cover(land, Area(AreaKind.SPECIAL, cut)).classify(view))
        val concave = ring(0,0, 12,0, 12,12, 7,12, 7,8, 5,8, 5,12, 0,12, 0,0)
        assertEquals(Coverage.MIXED, cover(Area(AreaKind.MAINLAND, concave)).classify(view))
    }

    @Test fun anEstuaryNeedsVerifiedBackingAndCannotMaskAnExclusionOrHole() {
        // Synthetic strip intersecting the interior side of the public baseline.
        val strip = Area(AreaKind.MAINLAND, box(118, 27, 121, 36))
        val mouth = RequestBounds(120.9, 31.0, 121.5, 31.3)
        fun index(vararg areas: Area) = ViewportCoverage.index(areas.toList(), includeEstuaries = true)
        assertEquals(Coverage.MIXED, cover(strip).classify(mouth))
        assertEquals(Coverage.INSIDE, index(strip).classify(mouth))
        assertEquals(Coverage.EXCLUDED, index(strip).classify(RequestBounds(121.01, 31.0, 121.5, 31.3)))
        assertEquals(Coverage.MIXED, index(strip).classify(RequestBounds(121.0, 31.0, 121.5, 31.3)))
        assertEquals(Coverage.MIXED, index(strip).classify(RequestBounds(120.9, 31.0, 122.7, 31.3)))
        assertEquals(Coverage.MIXED, index(strip.copy(shell = box(120, 29, 121, 34))).classify(mouth))
        val missing = box(120, 30, 121, 32)
        assertEquals(Coverage.MIXED, index(strip, Area(AreaKind.EXCLUDED, missing)).classify(mouth))
        assertEquals(Coverage.SPECIAL, index(strip, Area(AreaKind.SPECIAL, missing)).classify(mouth))
        val hole = listOf(GeoPoint(31.1, 120.91), GeoPoint(31.1, 120.99), GeoPoint(31.2, 120.99),
            GeoPoint(31.2, 120.91), GeoPoint(31.1, 120.91))
        assertEquals(Coverage.MIXED, index(strip.copy(holes = listOf(hole))).classify(mouth))
    }

    @Test fun invalidAssetDatelineAndHorizonAreNotEvidence() {
        val view = bounds(2,2,10,10)
        assertEquals(Coverage.UNKNOWN, cover().classify(view))
        assertEquals(Coverage.UNKNOWN, cover(land.copy(shell = outer.dropLast(1))).classify(view))
        assertEquals(Coverage.UNKNOWN, cover(land.copy(shell = ring(0,0, 4,4, 4,0, 0,4, 0,0))).classify(view))
        assertEquals(Coverage.UNKNOWN, cover(land).classify(bounds(179,2,-179,10)))
        assertNull(camera(14f, point = GeoPoint(31.0, 179.999)).footprint(10f))
        assertNull(camera(tilt = 30f).footprint(10f))
        assertNull(camera(bearing = Float.NaN).footprint(20f))
        assertNull(camera().footprint(Float.NaN))
        assertThrows(IllegalArgumentException::class.java) { Margins(0f, 0f) }
    }

    @Test fun locateRequiresAContinuousMainlandPathAtTheWidestZoom() = runBlocking {
        val area = cover(land.copy(holes = listOf(cut)))
        val from = camera(12f, point = GeoPoint(6.0, 3.0))
        val close = camera(16f, point = GeoPoint(6.04, 3.06))
        val beyond = camera(16f, point = GeoPoint(6.0, 8.0))
        assertTrue(area.coversLocate(from, close))
        assertTrue(area.coversLocate(from, close.copy(position = close.position.copy(zoom = 12f))))
        assertEquals(Coverage.INSIDE, area.check(beyond).entry)
        assertFalse(area.coversLocate(from, beyond))
        val edge = camera(19f, point = GeoPoint(6.0, 4.96))
        assertEquals(Coverage.INSIDE, area.check(edge).entry)
        assertFalse(area.coversLocate(from, edge))
        assertFalse(area.coversLocate(close, from))
        assertFalse(area.coversLocate(from, close.copy(layout = close.layout.copy(version = 2))))
        assertFalse(area.coversLocate(from, camera(16f, point = GeoPoint(6.0, 16.0))))
        assertFalse(area.coversLocate(from, camera(16f, point = GeoPoint(6.0, 179.99))))
        assertFalse(ViewportCoverage.unavailable.coversLocate(from, close))
    }

    @Test fun theSearchCardMayMoveOverAFrozenMapButTheSurfaceCannotChangeSize() = runBlocking {
        val index = cover(land, Area(AreaKind.EXCLUDED, box(4,4,6,6)))
        val from = camera(point = GeoPoint(2.0, 2.0))
        val room = from.layout.copy(padding = from.layout.padding.copy(bottom = 300), version = 2)
        val to = camera(point = GeoPoint(8.0, 8.0), revision = 2).copy(layout = room)
        val crossed = index.check(to, from)
        assertEquals(Coverage.INSIDE, crossed.entry)
        assertEquals(Coverage.MIXED, crossed.keep)
        assertEquals(from.version, crossed.permittedPrevious)
        assertEquals(to.version, crossed.version)
        for (changed in listOf(room.copy(width = 1100), room.copy(height = 1800), room.copy(density = 2f))) {
            assertNull(index.check(to.copy(layout = changed), from).permittedPrevious)
        }
        val removed = cover(land, Area(AreaKind.EXCLUDED, box(1,1,3,3)))
        assertNull(removed.check(to, from).permittedPrevious)
        assertNull(ViewportCoverage.unavailable.check(to, from).permittedPrevious)
    }

    @Test fun holdingAStillViewRequiresItsOwnFreshContainmentAndTheSameLayout() = runBlocking {
        val old = camera(17f, 2, GeoPoint(6.0, 6.0), layoutVersion = 4)
        val wider = camera(5f, 3, old.position.center, layoutVersion = 4)
        val margins = Margins(200f, 100f)
        val index = cover(land)
        val change = index.check(wider, old) { margins }
        assertEquals(Coverage.MIXED, change.keep)
        assertEquals(old.version, change.permittedPrevious)
        val pan = camera(17f, 4, GeoPoint(6.0, 15.0), layoutVersion = 4)
        val exit = index.check(pan, old) { margins }
        assertEquals(Coverage.EXCLUDED, exit.entry)
        assertEquals(old.version, exit.permittedPrevious)
        assertNull(index.check(wider.copy(layout = wider.layout.copy(version = 5)), old) { margins }.permittedPrevious)
        assertNull(ViewportCoverage.unavailable.check(wider, old) { margins }.permittedPrevious)
        val hole = cover(land, Area(AreaKind.EXCLUDED, box(5,5,7,7)))
        assertNull(hole.check(wider, old) { margins }.permittedPrevious)
    }

    @Test fun aPinchStopsAtAnInteriorHoleWithoutMovingItsOffCentreFocus() = runBlocking {
        val area = cover(land.copy(holes = listOf(cut)))
        val from = camera(13f, 1, GeoPoint(6.0, 4.0))
        val focus = ScreenPoint(264f, 394f)
        val point = GeoPoint(6.015, 4.03)
        val at = from.project(point)
        val fixed = from.move(at, focus)
        val wanted = fixed.move(focus, focus, -6f).copy(revision = 39)
        val limit = area.limitZoomOut(fixed, wanted, MainlandCoverage::margins)
        assertEquals(wanted.version, limit.version)
        assertTrue(limit.position.zoom > wanted.position.zoom)
        assertTrue(limit.position.zoom < fixed.position.zoom)
        assertEquals(Coverage.INSIDE, area.check(limit, fixed).keep)
        val wider = limit.move(focus, focus, -.02f)
        assertEquals(Coverage.MIXED, area.check(wider, fixed).keep)
        assertEquals(focus.x, limit.project(point).x, .05f)
        assertEquals(focus.y, limit.project(point).y, .05f)
    }

    @Test fun aZoomAtAStableHeadingStillStopsBeforeAnExcludedArea() = runBlocking {
        val area = cover(land)
        val focus = ScreenPoint(351f, 711f)
        for (bearing in listOf(45f, 90f, 270f, 359f)) {
            val from = camera(13f, 1, GeoPoint(6.0, 6.0), bearing = bearing)
            val target = from.move(focus, focus, -9f)
            val result = area.limitZoomOut(from, target, MainlandCoverage::margins)
            assertTrue(result.position.zoom > target.position.zoom)
            assertEquals(bearing, result.position.bearing)
            assertEquals(Coverage.INSIDE, area.check(result, from).keep)
            val rotating = target.copy(position = target.position.copy(bearing = 35f))
            assertSame(rotating, area.limitZoomOut(from, rotating, MainlandCoverage::margins))
        }
    }

    @Test fun zoomLimitCannotTrapAPanOrKeepAnUnverifiedOrResizedMap() = runBlocking {
        val area = cover(land)
        val from = camera(14f, 1, GeoPoint(6.0, 6.0))
        val inside = camera(10f, 2, from.position.center)
        val outside = camera(5f, 3, from.position.center)
        val pan = camera(10f, 4, GeoPoint(6.0, 13.0))
        val resize = camera(5f, 5, from.position.center, layoutVersion = 3)
        suspend fun limit(to: BusinessCamera, index: ViewportCoverage = area) =
            index.limitZoomOut(from, to, MainlandCoverage::margins)
        assertSame(inside, limit(inside))
        assertSame(pan, limit(pan))
        assertSame(resize, limit(resize))
        assertSame(outside, limit(outside, ViewportCoverage.unavailable))
        assertSame(outside, limit(outside, cover(land, Area(AreaKind.EXCLUDED, cut))))
        assertSame(outside, limit(outside, cover(land, Area(AreaKind.SPECIAL, box(7,7,8,8)))))
    }

    @Test fun useFullHeightExtraMarginsAndSweptPathWithCameraAndLayoutVersions() = runBlocking {
        val a = camera(15f, 15, GeoPoint(6.0, 6.0), layoutVersion = 8)
        val b = camera(15f, 16, GeoPoint(6.0, 9.0))
        val full = requireNotNull(a.footprint(0f))
        // Center y=600, so even the 1080 pixels behind the card count toward the southern edge.
        assertTrue(6.0 - full.south > (full.north - 6.0) * 2.5)
        assertTrue(camera(bearing = 90f).footprint(0f)!!.east > camera().footprint(0f)!!.east)
        val west = requireNotNull(a.footprint(150f)).west
        val edge = listOf(GeoPoint(0.0, west), GeoPoint(0.0, 12.0), GeoPoint(12.0, 12.0),
            GeoPoint(12.0, west), GeoPoint(0.0, west))
        val margins = Margins(200f, 100f)
        val result = cover(land.copy(shell = edge)).check(a) { margins }
        assertEquals(ViewVersion(15, 8), result.version)
        assertEquals(Coverage.MIXED, result.entry)
        assertEquals(Coverage.INSIDE, result.keep)
        val border = cover(land, Area(AreaKind.EXCLUDED, box(7,4,8,8)))
        assertEquals(Coverage.INSIDE, border.check(b) { margins }.keep)
        val jump = border.check(b, a) { margins }
        assertEquals(Coverage.MIXED, jump.keep)
        assertEquals(Coverage.INSIDE, jump.entry)
    }
}
