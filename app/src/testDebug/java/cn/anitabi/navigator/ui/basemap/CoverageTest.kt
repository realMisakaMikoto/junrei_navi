package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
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

    @Test fun holdingAStillViewRequiresItsOwnFreshContainmentAndTheSameLayout() = runBlocking {
        val old = camera(17f, 2, GeoPoint(6.0, 6.0), layoutVersion = 4)
        val wider = camera(5f, 3, old.position.center, layoutVersion = 4)
        val margins = Margins(200f, 100f)
        val index = cover(land)
        val change = index.check(wider, margins, old)
        assertEquals(Coverage.MIXED, change.keep)
        assertEquals(old.version, change.permittedPrevious)
        assertNull(index.check(wider.copy(layout = wider.layout.copy(version = 5)), margins, old).permittedPrevious)
        assertNull(ViewportCoverage.unavailable.check(wider, margins, old).permittedPrevious)
        val hole = cover(land, Area(AreaKind.EXCLUDED, box(5,5,7,7)))
        assertNull(hole.check(wider, margins, old).permittedPrevious)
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
        val result = cover(land.copy(shell = edge)).check(a, margins)
        assertEquals(ViewVersion(15, 8), result.version)
        assertEquals(Coverage.MIXED, result.entry)
        assertEquals(Coverage.INSIDE, result.keep)
        val border = cover(land, Area(AreaKind.EXCLUDED, box(7,4,8,8)))
        assertEquals(Coverage.INSIDE, border.check(b, margins).keep)
        assertEquals(Coverage.MIXED, border.check(b, margins, a).keep)
    }
}
