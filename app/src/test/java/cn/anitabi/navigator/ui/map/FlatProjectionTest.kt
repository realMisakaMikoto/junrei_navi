package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.*
import org.junit.Assert.*
import org.junit.Test

class FlatProjectionTest {
    private val station = GeoPoint(35.6896, 139.7004)
    private val pivot = ScreenPoint(360f, 340f)
    private val pin = GeoPoint(35.6902, 139.7011)

    @Test fun aPinchOrRotationKeepsThePointUnderTheFinger() {
        for (angle in listOf(0f, 90f, 275f)) {
            val map = FlatProjection(DiscoveryCameraPosition(station, 15.5f, angle), pivot, 2f)
            val at = map.project(pin)
            val read = map.worldAt(at).toGeo()
            assertEquals(pin.latitude, read.latitude, 1e-6)
            assertEquals(pin.longitude, read.longitude, 1e-6)
            val moved = map.copy(pose = map.transform(at, 21f, -42f, 17f)).project(pin)
            assertEquals(at.x + 21, moved.x, .02f)
            assertEquals(at.y - 42, moved.y, .02f)
            assertTrue(map.bounds(720, 1280).contains(pin))
        }
    }

    @Test fun routeOverDateLineUsesTheShortWayAndOnlyRequestsLegalTiles() {
        val sites = listOf(GeoPoint(33.0, 179.9), GeoPoint(33.01, -179.8))
        val box = ScreenRect(10f, 20f, 710f, 1040f)
        val view = FlatProjection(fittedFlatCamera(sites, box, 2f), box.center, 2f)
        assertTrue(view.pose.zoom > 8)
        assertTrue(sites.all { view.bounds(720, 1280).contains(it) })
        val keys = view.tiles(720, 1280)
        assertTrue(keys.size in 1..10)
        assertTrue(keys.all { it.y in 0 until (1 shl it.zoom) })
    }

    @Test fun magnifyingAStreetUsesTheSameOfflineVectorAcrossAdjacentPieces() {
        val view = FlatProjection(DiscoveryCameraPosition(station, 19f), pivot, 2f)
        val keys = view.tiles(720, 1280)
        assertTrue(keys.size > 1)
        for (key in keys) {
            assertEquals(14, key.sourceZoom)
            assertEquals(16, key.parts)
            assertEquals("14/${key.x / 16}/${key.y / 16}.pbf", key.source)
            assertEquals(key.x % 16, key.column)
            assertEquals(key.y % 16, key.row)
        }
        assertEquals("14/16383/10.pbf", StreetTileKey(17, -1, 80).source)
        assertEquals("4/0/2.pbf", StreetTileKey(4, 16, 2).source)
        assertEquals(StreetTileKey(3, -1, 2), StreetTileKey(4, -1, 5).parent())
        assertNull(StreetTileKey(0, 0, 0).parent())
    }

    @Test fun longWalksKeepTheVisibleSectionInTravelOrderAtAnyZoom() {
        val view = ScreenRect(0f, 0f, 720f, 1280f)
        val here = ScreenPoint(230f, 400f)
        assertEquals(here to ScreenPoint(230f, 0f), view.clipSegment(here, ScreenPoint(230f, -80_000f)))
        assertEquals(ScreenPoint(720f, 400f) to ScreenPoint(0f, 400f),
            view.clipSegment(ScreenPoint(90_000f, 400f), ScreenPoint(-90_000f, 400f)))
        assertNull(view.clipSegment(ScreenPoint(-8f, 200f), ScreenPoint(-8f, 500f)))
        assertNull(view.clipSegment(ScreenPoint(10f, -300f), ScreenPoint(-300f, 10f)))
        assertEquals(here to here, view.clipSegment(here, here))
    }

    @Test fun structuredPointFeatureDecodesWithoutChangingItsAnchor() {
        val tile = VectorTileWriter("place", "name")
        tile.point(3101, 2902, "新宿駅")
        val bytes = requireNotNull(tile.bytes())
        var seen = 0
        readStreetTile(bytes) { layer, extent, attrs, geometry ->
            assertEquals("place", layer)
            assertEquals(4096, extent)
            assertEquals("新宿駅", attrs["name"])
            geometry.path({ x, y -> assertEquals(3101, x); assertEquals(2902, y); seen++ },
                { _, _ -> fail() }, { fail() })
        }
        assertEquals(1, seen)
        assertTrue(runCatching { readStreetTile(bytes.copyOf(bytes.size - 1)) { _, _, _, _ -> } }.isFailure)
        assertTrue(runCatching { TileBytes(ByteArray(100) { -1 }).number() }.isFailure)
    }
}
