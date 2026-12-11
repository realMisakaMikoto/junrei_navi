package cn.anitabi.navigator.ui.discovery.map

import android.animation.ValueAnimator
import android.graphics.Color
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.TestAnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.ui.map.isAmapNativeMapLibraryAvailable
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import com.google.android.gms.maps.GoogleMap
import com.google.android.libraries.navigation.NavigationView
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Each map's part in a switch between AMap and Google, on the real SDKs: the leaving map flies out
 * and captures itself, the arriving map opens with the same place at its content centre. Synthetic
 * coordinates. The round trip needs an ARM device with AMap's native library.
 */
class DiscoveryProviderHandoffNativeTest {
    @get:Rule val composeRule = createComposeRule()
    private val application = ApplicationProvider.getApplicationContext<TestAnitabiApplication>()
    private var privacyWasReady = false

    @Before fun rememberPrivacy() { privacyWasReady = application.container.amapPrivacyGate.isReady }

    @After fun restorePrivacy() {
        if (!privacyWasReady) InstrumentationRegistry.getInstrumentation().runOnMainSync {
            application.container.amapPrivacyGate.revoke()
        }
    }

    @Test fun googleDepartureFliesOutThenCapturesTheMap() {
        val harness = settled(MapProvider.GOOGLE, TOKYO)
        val departed = depart(harness, SHANGHAI)
        val native = nativeMap(harness)
        composeRule.runOnIdle {
            val bridge = requireNotNull(departed.bridge) { "A departure must say where it stopped" }
            if (ValueAnimator.areAnimatorsEnabled()) assertTrue("Leaving flies out", bridge.zoom < START_ZOOM - 1f)
            assertCentred(native, native.project(bridge.center))
            val cover = requireNotNull(departed.cover) { "A departure must capture the map" }
            assertTrue("The capture is the map's size", cover.width > 0 && cover.height > 0)
        }
    }

    @Test fun googleArrivalOpensAtTheBridgeCentredInContent() {
        val harness = Harness(MapProvider.GOOGLE, OSAKA)
        harness.command = null
        harness.handoff = arrival(harness, DiscoveryCameraPosition(OSAKA, BRIDGE_ZOOM))
        show(harness)
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native SDK unavailable; this is a failed live map check" }
            harness.arrived == listOf(ARRIVAL)
        }
        val native = nativeMap(harness)
        composeRule.runOnIdle {
            assertEquals("Opens at the bridge, not the overview", BRIDGE_ZOOM, native.camera().zoom, .01f)
            assertCentred(native, native.project(OSAKA))
        }
    }

    @Test fun amapToGoogleAndBackKeepsThePlaceAtTheContentCentre() {
        assumeTrue("AMap native library needs a supported ABI", isAmapNativeMapLibraryAvailable(application))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            assertTrue(application.container.amapPrivacyGate.prepareIfAllowed(true))
        }
        val harness = settled(MapProvider.AMAP, SHANGHAI)
        val toGoogle = requireNotNull(depart(harness, TOKYO).bridge)
        arriveOn(harness, MapProvider.GOOGLE, toGoogle)
        assertOpenedAt(nativeMap(harness), toGoogle)
        val toAmap = requireNotNull(depart(harness, SHANGHAI).bridge)
        arriveOn(harness, MapProvider.AMAP, toAmap)
        assertOpenedAt(nativeMap(harness), toAmap)
    }

    private fun assertOpenedAt(native: NativeMap, bridge: DiscoveryCameraPosition) = composeRule.runOnIdle {
        assertCentred(native, native.project(native.display(bridge.center)))
        assertEquals("Both maps share one zoom scale", bridge.zoom, native.camera().zoom, .05f)
    }

    /** Asks the map on screen to leave towards [destination] and returns its report. */
    private fun depart(harness: Harness, destination: GeoPoint): DiscoveryDeparted {
        val sequence = ++harness.sequence
        composeRule.runOnIdle {
            harness.departed = null
            harness.handoff = DiscoveryMapHandoff(
                departure = DiscoveryDeparture(sequence, destination, 15f),
                onDeparted = { harness.departed = it },
            )
        }
        composeRule.waitUntil(10_000) { harness.departed != null }
        val report = requireNotNull(harness.departed)
        assertEquals(sequence, report.sequence)
        return report
    }

    /** Replaces the map with [provider]'s, opening at [bridge]; one SDK view is attached throughout. */
    private fun arriveOn(harness: Harness, provider: MapProvider, bridge: DiscoveryCameraPosition) {
        composeRule.runOnIdle {
            harness.arrived = emptyList()
            harness.googleMap = null
            harness.handoff = arrival(harness, bridge)
            harness.provider = provider
        }
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native SDK unavailable; this is a failed live map check" }
            check(NativeMap.attached(harness.root).size <= 1) { "Only one live map may exist" }
            harness.arrived == listOf(ARRIVAL)
        }
    }

    private fun arrival(harness: Harness, bridge: DiscoveryCameraPosition) = DiscoveryMapHandoff(
        arrival = DiscoveryArrival(ARRIVAL, bridge),
        onArrived = { harness.arrived += it },
    )

    private fun assertCentred(native: NativeMap, point: ScreenPoint) {
        val content = PADDING.content(native.view.width, native.view.height).center
        assertTrue("$point must sit at the content centre $content", abs(point.x - content.x) <= 3f && abs(point.y - content.y) <= 3f)
    }

    private fun settled(provider: MapProvider, start: GeoPoint): Harness {
        val harness = Harness(provider, start)
        show(harness)
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native SDK unavailable; this is a failed live map check" }
            harness.applied == listOf(1L) && harness.idles > 0
        }
        return harness
    }

    private fun show(harness: Harness) {
        composeRule.setContent {
            val root = LocalView.current.rootView
            SideEffect { harness.root = root }
            AnitabiTheme {
                DiscoveryMap(
                    dataVersion = "synthetic-handoff", points = harness.points(),
                    provider = harness.provider, privacyReady = true, selectedIds = emptySet(), focusedPointId = null,
                    imagesEnabled = false, darkTheme = false, padding = PADDING, cameraCommand = harness.command,
                    onVisibleIdsChanged = {}, onPointClick = {}, onOverlapClick = {},
                    onCameraChanged = { harness.idles++ }, onManualMove = {},
                    onUnavailable = { harness.unavailable = true },
                    onCameraCommandApplied = { sequence, _ -> harness.applied += sequence; harness.command = null },
                    motion = { true },
                    handoff = harness.handoff,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    private fun nativeMap(harness: Harness): NativeMap {
        val view = composeRule.runOnIdle { NativeMap.attached(harness.root).single() }
        if (view is NavigationView) {
            composeRule.runOnIdle { view.getMapAsync { harness.googleMap = it } }
            composeRule.waitUntil(10_000) { harness.googleMap != null }
        }
        return composeRule.runOnIdle { NativeMap.of(view, harness.googleMap, application) }
    }

    private class Harness(initialProvider: MapProvider, start: GeoPoint) {
        lateinit var root: View
        var provider by mutableStateOf(initialProvider)
        var command by mutableStateOf<DiscoveryCameraCommand?>(
            DiscoveryCameraCommand.Restore(1L, DiscoveryCameraPosition(start, START_ZOOM, provider = initialProvider)),
        )
        var handoff by mutableStateOf<DiscoveryMapHandoff?>(null)
        var sequence = 1L
        @Volatile var googleMap: GoogleMap? = null
        @Volatile var departed: DiscoveryDeparted? = null
        @Volatile var arrived = emptyList<Long>()
        @Volatile var applied = emptyList<Long>()
        @Volatile var idles = 0
        @Volatile var unavailable = false

        fun points() = listOf(DiscoveryMapPoint("synthetic::handoff-$provider", 905L, SHANGHAI, provider, "", Color.MAGENTA))
    }

    private companion object {
        const val START_ZOOM = 12f
        const val BRIDGE_ZOOM = 6f
        const val ARRIVAL = 50L
        val TOKYO = GeoPoint(35.6812, 139.7671)
        val OSAKA = GeoPoint(34.7025, 135.4959)
        val SHANGHAI = GeoPoint(31.2304, 121.4737)
        val PADDING = DiscoveryMapPadding(left = 0, top = 48, right = 0, bottom = 600)
    }
}
