package cn.anitabi.navigator.ui.discovery.map

import android.animation.ValueAnimator
import android.graphics.Color
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.TestAnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.ui.map.OfficialAmapCoordinateConverter
import cn.anitabi.navigator.ui.map.isAmapNativeMapLibraryAvailable
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import com.amap.api.maps.MapView as AmapNativeView
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.libraries.navigation.NavigationView
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Real SDK camera animation with motion injected on. Synthetic coordinates; this checks the flight
 * shape and where it lands, not tile content. AMap cases need an ARM device with its native library.
 */
class DiscoveryCameraFlightNativeTest {
    @get:Rule val composeRule = createComposeRule()
    private val application = ApplicationProvider.getApplicationContext<TestAnitabiApplication>()
    private var privacyWasReady = false

    @Before fun rememberPrivacy() { privacyWasReady = application.container.amapPrivacyGate.isReady }

    @After fun restorePrivacy() {
        if (!privacyWasReady) InstrumentationRegistry.getInstrumentation().runOnMainSync {
            application.container.amapPrivacyGate.revoke()
        }
    }

    @Test fun googleFarLocateZoomsOutThenLandsInTheContent() = farLocate(MapProvider.GOOGLE)

    @Test fun amapFarLocateZoomsOutThenLandsInTheContent() = farLocate(MapProvider.AMAP)

    @Test fun googleGestureMidFlightNeverReportsArrival() = interrupted(MapProvider.GOOGLE)

    @Test fun amapGestureMidFlightNeverReportsArrival() = interrupted(MapProvider.AMAP)

    private fun farLocate(provider: MapProvider) {
        val harness = settledHarness(provider)
        val native = nativeMap(harness)
        val zooms = recordZooms(native) {
            composeRule.runOnIdle { harness.command = locate(harness) }
            composeRule.waitUntil(15_000) { 2L in harness.applied }
        }
        composeRule.runOnIdle {
            val camera = native.camera()
            assertEquals(16f, camera.zoom, .01f)
            val landed = native.project(native.display(harness.target))
            val content = PADDING.content(native.view.width, native.view.height).center
            assertTrue("Flight must land in the content centre", abs(landed.x - content.x) <= 2f && abs(landed.y - content.y) <= 2f)
        }
        if (ValueAnimator.areAnimatorsEnabled()) {
            assertTrue("A far flight first shows both ends", zooms.min() < START_ZOOM - 1f)
        }
    }

    private fun interrupted(provider: MapProvider) {
        assumeTrue("Needs system animations to interrupt a flight", ValueAnimator.areAnimatorsEnabled())
        val harness = settledHarness(provider)
        val native = nativeMap(harness)
        val start = composeRule.runOnIdle { native.camera() }
        composeRule.runOnIdle { harness.command = locate(harness) }
        composeRule.waitUntil(5_000) {
            composeRule.runOnIdle { native.camera().let { abs(it.zoom - start.zoom) > .05f || it.center != start.center } }
        }
        val origin = IntArray(2).also { composeRule.runOnIdle { native.view.getLocationOnScreen(it) } }
        val center = Offset(origin[0] + native.view.width / 2f, origin[1] + native.view.height / 2f)
        NativeTouch.swipe(center, center + Offset(native.view.width / 4f, 0f), steps = 10, stepMillis = 20L)
        composeRule.waitUntil(5_000) { harness.manualMoves > 0 }
        Thread.sleep(FLIGHT_SETTLE_MILLIS)
        composeRule.runOnIdle { assertFalse("An interrupted flight must not report arrival", 2L in harness.applied) }
    }

    private fun settledHarness(provider: MapProvider): Harness {
        if (provider == MapProvider.AMAP) {
            assumeTrue("AMap native library needs a supported ABI", isAmapNativeMapLibraryAvailable(application))
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                assertTrue(application.container.amapPrivacyGate.prepareIfAllowed(true))
            }
        }
        val harness = Harness(provider)
        show(harness)
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native SDK unavailable; this is a failed live map check" }
            harness.applied == listOf(1L) && harness.idles > 0
        }
        return harness
    }

    private fun locate(harness: Harness) = DiscoveryCameraCommand.Locate(2L, harness.target, zoom = 16f, animate = true)

    /** Samples the native camera zoom on every frame while [block] runs. */
    private fun recordZooms(native: NativeMap, block: () -> Unit): List<Float> {
        val zooms = mutableListOf<Float>()
        var recording = true
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val frame = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!recording) return
                zooms += native.camera().zoom
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(frame) }
        val recorded = mutableListOf<Float>()
        try { block() } finally {
            instrumentation.runOnMainSync {
                recording = false
                recorded += zooms
            }
        }
        return recorded
    }

    private fun show(harness: Harness) {
        composeRule.setContent {
            val root = LocalView.current.rootView
            SideEffect { harness.root = root }
            AnitabiTheme {
                DiscoveryMap(
                    dataVersion = "synthetic-flight-${harness.provider}", points = harness.points,
                    provider = harness.provider, privacyReady = true, selectedIds = emptySet(), focusedPointId = null,
                    imagesEnabled = false, darkTheme = false, padding = PADDING, cameraCommand = harness.command,
                    onVisibleIdsChanged = {}, onPointClick = {}, onOverlapClick = {},
                    onCameraChanged = { harness.idles++ },
                    onManualMove = { harness.manualMoves++; harness.command = null },
                    onUnavailable = { harness.unavailable = true },
                    onCameraCommandApplied = { sequence, _ -> harness.applied += sequence; harness.command = null },
                    motion = { true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    private fun nativeMap(harness: Harness): NativeMap {
        val view = composeRule.runOnIdle { nativeViews(harness.root).single() }
        return when (view) {
            is NavigationView -> {
                composeRule.runOnIdle { view.getMapAsync { harness.googleMap = it } }
                composeRule.waitUntil(10_000) { harness.googleMap != null }
                val map = requireNotNull(harness.googleMap)
                NativeMap(view, { it }, { point ->
                    map.projection.toScreenLocation(LatLng(point.latitude, point.longitude)).let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }
                }, { map.cameraPosition.let { DiscoveryCameraPosition(GeoPoint(it.target.latitude, it.target.longitude), it.zoom) } })
            }
            is AmapNativeView -> {
                val converter = composeRule.runOnIdle { OfficialAmapCoordinateConverter(application) }
                NativeMap(view, { converter.convert(it).let { GeoPoint(it.latitude, it.longitude) } }, { point ->
                    view.map.projection.toScreenLocation(com.amap.api.maps.model.LatLng(point.latitude, point.longitude))
                        .let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }
                }, { view.map.cameraPosition.let { DiscoveryCameraPosition(GeoPoint(it.target.latitude, it.target.longitude), it.zoom) } })
            }
            else -> error("Expected an actual provider SDK view")
        }
    }

    private data class NativeMap(
        val view: View,
        val display: (GeoPoint) -> GeoPoint,
        val project: (GeoPoint) -> ScreenPoint,
        val camera: () -> DiscoveryCameraPosition,
    )

    private class Harness(val provider: MapProvider) {
        lateinit var root: View
        val start = if (provider == MapProvider.GOOGLE) GeoPoint(35.6812, 139.7671) else GeoPoint(31.2304, 121.4737)
        val target = if (provider == MapProvider.GOOGLE) GeoPoint(34.7025, 135.4959) else GeoPoint(39.9042, 116.4074)
        val points = listOf(DiscoveryMapPoint("synthetic::flight-start", 902L, start, provider, "", Color.MAGENTA))
        var command by mutableStateOf<DiscoveryCameraCommand?>(
            DiscoveryCameraCommand.Restore(1L, DiscoveryCameraPosition(start, START_ZOOM, provider = provider)),
        )
        @Volatile var googleMap: GoogleMap? = null
        @Volatile var applied = emptyList<Long>()
        @Volatile var idles = 0
        @Volatile var manualMoves = 0
        @Volatile var unavailable = false
    }

    private companion object {
        const val START_ZOOM = 15f
        const val FLIGHT_SETTLE_MILLIS = 3_000L
        val PADDING = DiscoveryMapPadding(left = 0, top = 48, right = 0, bottom = 600)
        fun nativeViews(root: View): List<View> = buildList {
            if (root is NavigationView || root is AmapNativeView) add(root)
            else if (root is ViewGroup) repeat(root.childCount) { addAll(nativeViews(root.getChildAt(it))) }
        }
    }
}
