package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryDotLayerTest {
    @Test fun anOldLayerWaitsForTheNewOneToDrawThenGoQuiet() {
        val policy = DotLayerSwapPolicy
        assertFalse(policy.canRetireOld(addedAt = 0, firstTileAt = null, lastTileAt = null, now = 1_000))
        assertFalse(policy.canRetireOld(0, 100, 900, 1_000))
        assertTrue(policy.canRetireOld(0, 100, 900, 900 + DotLayerSwapPolicy.QUIET_MILLIS))
        assertTrue(policy.canRetireOld(0, null, null, DotLayerSwapPolicy.MAX_OVERLAP_MILLIS))
    }

    @Test fun showingANewLayerKeepsTheOldUntilTheSwapAndTapsUseTheNewest() {
        val map = OverlayRecorder()
        var now = 0L
        val layer = DiscoveryDotLayer(map) { now }
        val first = source("a")
        layer.show(first, key(1))
        assertSame(first.snapshot, layer.snapshot)
        assertFalse(layer.sweep())

        val second = source("b")
        layer.show(second, key(2))
        assertSame(second.snapshot, layer.snapshot)
        assertEquals(key(2), layer.key)
        assertTrue("old layer waits for the new one's tiles", layer.sweep())
        assertEquals(emptyList<Int>(), map.removed)

        map.tiles[1]()
        now = 300
        assertFalse(layer.sweep())
        assertEquals(listOf(0), map.removed)
        assertTrue(map.zIndexes[1] > map.zIndexes[0])
    }

    @Test fun clearingRemovesEveryLayer() {
        val map = OverlayRecorder()
        val layer = DiscoveryDotLayer(map) { 0L }
        layer.show(source("a"), key(1))
        layer.show(source("b"), key(2))
        layer.clear()
        assertEquals(setOf(0, 1), map.removed.toSet())
        assertSame(DiscoveryDotSnapshot.EMPTY, layer.snapshot)
        assertEquals(null, layer.key)
    }

    private fun key(signature: Long) = DiscoveryDotLayerKey(signature, dark = false, density = 2f, tileScreenPx = 512)
    private fun source(id: String) = DiscoveryDotSource(
        DiscoveryDotSnapshot.build(listOf(DiscoveryDotInput(id, 1, GeoPoint(35.0, 139.0), 1))),
        tileScreenPx = 512.0, bitmapPx = 512, density = 2f, strokeColor = 0,
    )

    /** Records overlays only; every other map call is out of scope here. */
    private class OverlayRecorder : DiscoveryMapAdapter {
        val removed = mutableListOf<Int>()
        val tiles = mutableListOf<() -> Unit>()
        val zIndexes = mutableListOf<Float>()
        override fun addDotOverlay(source: DiscoveryDotSource, zIndex: Float, onTile: () -> Unit): DiscoveryDotOverlay {
            val number = tiles.size
            tiles += onTile
            zIndexes += zIndex
            return DiscoveryDotOverlay { removed += number }
        }
        override val provider = MapProvider.GOOGLE
        override val maxZoom get() = unused()
        override val minZoom get() = unused()
        override val centresOnContent get() = unused()
        override fun displayCoordinate(id: String, source: GeoPoint) = unused()
        override fun sourceCoordinate(display: GeoPoint) = unused()
        override fun snapshot(onReady: (android.graphics.Bitmap?) -> Unit) = unused()
        override fun trimCoordinates(ids: Set<String>) = unused()
        override fun project(displayCoordinate: GeoPoint) = unused()
        override fun projector() = unused()
        override fun bounds() = unused()
        override fun camera() = unused()
        override fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int) = unused()
        override fun listen(onIdle: () -> Unit, onMove: () -> Unit, onGesture: () -> Unit, onMarker: (String) -> Unit, onMapTap: (ScreenPoint) -> Unit) = unused()
        override fun fromScreen(point: ScreenPoint) = unused()
        override fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean) = unused()
        override fun remove(id: String) = unused()
        override fun setUserLocation(displayCoordinate: GeoPoint?, headingDegrees: Float?, density: Float, dark: Boolean) = unused()
        override fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit) = unused()
        override fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean, onSettled: () -> Unit) = unused()
        override fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit) = unused()
        override fun resetBearing(onSettled: () -> Unit) = unused()
        override fun animate(center: GeoPoint, zoom: Float, durationMillis: Int, onFinish: () -> Unit, onCancel: () -> Unit) = unused()
        override fun nudge(coordinate: GeoPoint, content: ScreenRect, onSettled: () -> Unit) = unused()
        override fun stop() = unused()
        override fun close() = unused()
        private fun unused(): Nothing = throw UnsupportedOperationException("not part of the dot layer")
    }
}
