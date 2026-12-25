package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.map.MAX_FRAME_ZOOM
import cn.anitabi.navigator.ui.map.MapLibreMapView
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

/** What only the real map can show of its adapter: how close it frames, that it lies flat, where places are, and a change of style. */
class DiscoveryNativeAdapterInstrumentedTest : DiscoveryNativeMapFixture() {
    @Test
    fun placesAFewMetresApartAreFramedWithTheStreetAroundThem() {
        val harness = Harness()
        val source = harness.points.single()
        harness.points = listOf(source, source.copy(id = "synthetic::next-door", coordinate = GeoPoint(.00005, .00005)))
        harness.imagesEnabled = false
        harness.cameraCommand = DiscoveryCameraCommand.FitAll(1L)
        val both = harness.points.mapTo(hashSetOf()) { it.id }
        show(harness)
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native map unavailable while framing two neighbours" }
            harness.applied == listOf(1L) && harness.visible == both
        }
        val sdk = sdkOf(harness, nativeView(harness))
        composeRule.runOnIdle { assertEquals(MAX_FRAME_ZOOM, sdk.cameraPosition.zoom, .001) }
    }

    @Test
    fun aViewThatWasKeptTiltedComesBackFlatAndStaysFlat() {
        val harness = Harness()
        val kept = DiscoveryCameraPosition(ORIGIN, 15f, bearing = 30f, tilt = 40f)
        harness.cameraCommand = DiscoveryCameraCommand.Restore(1L, kept)
        show(harness)
        awaitPoint(harness)
        val sdk = sdkOf(harness, nativeView(harness))
        composeRule.runOnIdle {
            assertEquals(0.0, sdk.cameraPosition.tilt, .001)
            assertEquals("Only the tilt goes", 30.0, sdk.cameraPosition.bearing, .001)
            assertFalse(sdk.uiSettings.isTiltGesturesEnabled)
        }
    }

    @Test
    fun markersThatChangeBetweenTwoStylesAreOnTheNewOne() {
        var sdk: MapLibreMap? = null
        var adapter: MapLibreDiscoveryMapAdapter? = null
        var styles = 0
        composeRule.setContent {
            AnitabiTheme {
                MapLibreMapView(
                    darkTheme = false,
                    onMapReady = { map ->
                        sdk = map
                        adapter = MapLibreDiscoveryMapAdapter(map).apply { restore(DiscoveryCameraPosition(ORIGIN, 15f)) }
                    },
                    onStyleLoaded = { _, style -> requireNotNull(adapter).attach(style); styles++ },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitUntil(30_000) { composeRule.runOnIdle { styles == 1 } }
        val map = requireNotNull(sdk)
        val discovery = requireNotNull(adapter)
        val artwork = discoveryHighlightArtwork(POINT_COLOR, selected = true, density = 2f, dark = false)
        fun markersAtTheOrigin(): Set<String> = composeRule.runOnIdle {
            val screen = map.projection.toScreenLocation(LatLng(ORIGIN.latitude, ORIGIN.longitude))
            map.queryRenderedFeatures(screen, MapLibreDiscoveryMapAdapter.MARKER_LAYER)
                .mapTo(hashSetOf()) { it.getStringProperty("id") }
        }
        composeRule.runOnIdle { discovery.upsert("before", ORIGIN, "", artwork, selected = true) }
        composeRule.waitUntil(10_000) { markersAtTheOrigin() == setOf("before") }

        composeRule.runOnIdle {
            // The old style is gone at once. The new one is read from a file, so it comes in a later turn.
            map.setStyle(Style.Builder().fromUri(STYLE_FILE)) { discovery.attach(it); styles++ }
            discovery.upsert("after", ORIGIN, "", artwork, selected = true)
            discovery.remove("before")
            assertEquals("The markers have to change while there is no style", 1, styles)
        }
        composeRule.waitUntil(10_000) { markersAtTheOrigin() == setOf("after") }
        composeRule.runOnIdle { assertEquals(2, styles) }
    }

    @Test
    fun placesAreWorkedOutWhereTheMapShowsThem() {
        var adapter: MapLibreDiscoveryMapAdapter? = null
        var isReady = false
        var room = IntSize.Zero
        composeRule.setContent {
            AnitabiTheme {
                MapLibreMapView(
                    darkTheme = false,
                    onMapReady = { map -> adapter = MapLibreDiscoveryMapAdapter(map) },
                    onStyleLoaded = { _, style -> requireNotNull(adapter).attach(style); isReady = true },
                    modifier = Modifier.fillMaxSize().onSizeChanged { room = it },
                )
            }
        }
        composeRule.waitUntil(30_000) { composeRule.runOnIdle { isReady && room != IntSize.Zero } }
        val map = requireNotNull(adapter)
        val session = DiscoveryMapSession(map)
        val views = listOf(ORIGIN to 15f, GeoPoint(35.68, 139.77) to 12.5f, GeoPoint(-17.0, 179.0) to 5f, GeoPoint(52.52, 13.4) to 3f)
        views.forEach { (center, zoom) ->
            listOf(0f, 33f, 270f).forEach { bearing ->
                composeRule.runOnIdle {
                    map.configure(false, DiscoveryMapPadding(top = 60, bottom = room.height / 2), room.width, room.height)
                    map.restore(DiscoveryCameraPosition(center, zoom, bearing))
                    val answer = session.flatProjector(composeRule.density.density)
                    // Places all over the screen, those under the card as well.
                    for (across in 0..4) for (down in 0..4) {
                        val place = requireNotNull(map.fromScreen(ScreenPoint(room.width * across / 4f, room.height * down / 4f)))
                        val shown = map.project(place)
                        val worked = answer(place)
                        assertEquals("x of $across, $down at zoom $zoom turned by $bearing", shown.x, worked.x, 1.5f)
                        assertEquals("y of $across, $down at zoom $zoom turned by $bearing", shown.y, worked.y, 1.5f)
                    }
                }
            }
        }
    }

    private companion object {
        val ORIGIN = GeoPoint(0.0, 0.0)
        const val STYLE_FILE = "asset://map/style-light.json"
    }
}
