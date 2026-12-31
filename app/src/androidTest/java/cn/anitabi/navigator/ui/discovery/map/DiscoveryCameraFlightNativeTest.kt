package cn.anitabi.navigator.ui.discovery.map

import android.animation.ValueAnimator
import android.graphics.Color
import android.view.Choreographer
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/**
 * Real MapLibre camera animation with motion injected on. Public city-centre coordinates; this checks
 * the flight shape and where it lands, not tile content. Japan and China share the one WGS-84 map.
 */
class DiscoveryCameraFlightNativeTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun japanFarLocateZoomsOutThenLandsInTheContent() = farLocate(Flight.JAPAN)

    @Test fun chinaFarLocateZoomsOutThenLandsInTheContent() = farLocate(Flight.CHINA)

    @Test fun gestureMidFlightNeverReportsArrival() = interrupted(Flight.JAPAN)

    @Test fun aFlightEndsWhereItWasGoingWhenTheCardChangesOnTheWay() {
        assumeTrue("Needs system animations to change the card in mid-flight", ValueAnimator.areAnimatorsEnabled())
        val harness = settledHarness(Flight.JAPAN)
        val native = nativeMap(harness)
        composeRule.runOnIdle { harness.command = locate(harness) }
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { native.camera().zoom < START_ZOOM - 1f } }
        composeRule.runOnIdle { harness.padding = HIGHER_CARD }
        composeRule.waitUntil(15_000) { 2L in harness.applied }
        composeRule.runOnIdle {
            assertEquals("The stop on the way is no arrival", listOf(1L, 2L), harness.applied)
            assertLanded(harness, native, HIGHER_CARD)
        }
    }

    private fun farLocate(flight: Flight) {
        val harness = settledHarness(flight)
        val native = nativeMap(harness)
        val zooms = recordZooms(native) {
            composeRule.runOnIdle { harness.command = locate(harness) }
            composeRule.waitUntil(15_000) { 2L in harness.applied }
        }
        composeRule.runOnIdle { assertLanded(harness, native, PADDING) }
        if (ValueAnimator.areAnimatorsEnabled()) {
            assertTrue("A far flight first shows both ends", zooms.min() < START_ZOOM - 1f)
        }
    }

    /** Called on Main, once the flight has been applied. */
    private fun assertLanded(harness: Harness, native: NativeMap, padding: DiscoveryMapPadding) {
        assertEquals(16f, native.camera().zoom, .01f)
        val landed = native.project(native.display(harness.target))
        val content = padding.content(native.view.width, native.view.height).center
        assertTrue("Flight must land in the content centre", abs(landed.x - content.x) <= 2f && abs(landed.y - content.y) <= 2f)
    }

    private fun interrupted(flight: Flight) {
        assumeTrue("Needs system animations to interrupt a flight", ValueAnimator.areAnimatorsEnabled())
        val harness = settledHarness(flight)
        val native = nativeMap(harness)
        val start = composeRule.runOnIdle { native.camera() }
        composeRule.runOnIdle { harness.command = locate(harness) }
        composeRule.waitUntil(5_000) {
            composeRule.runOnIdle { native.camera().let { abs(it.zoom - start.zoom) > .05f || it.center != start.center } }
        }
        val origin = IntArray(2).also { composeRule.runOnIdle { native.view.getLocationOnScreen(it) } }
        // With a tall card on a small screen the physical midpoint can be on the attribution
        // button. Interrupt the flight on the map in the same content area used for landing.
        val content = harness.padding.content(native.view.width, native.view.height).center
        val center = Offset(origin[0] + content.x, origin[1] + content.y)
        NativeTouch.swipe(center, center + Offset(native.view.width / 4f, 0f), steps = 10, stepMillis = 20L)
        composeRule.waitUntil(5_000) { harness.manualMoves > 0 }
        Thread.sleep(FLIGHT_SETTLE_MILLIS)
        composeRule.runOnIdle {
            assertFalse("An interrupted flight must not report arrival", 2L in harness.applied)
            harness.command = DiscoveryCameraCommand.Locate(3L, harness.target, zoom = 16f, animate = true)
        }
        composeRule.waitUntil(15_000) { 3L in harness.applied }
        composeRule.runOnIdle {
            assertEquals(listOf(1L, 3L), harness.applied)
            assertLanded(harness, native, PADDING)
        }
    }

    private fun settledHarness(flight: Flight): Harness {
        val harness = Harness(flight)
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
                    dataVersion = "synthetic-flight-${harness.flight}", points = harness.points,
                    selectedIds = emptySet(), focusedPointId = null,
                    imagesEnabled = false, darkTheme = false, padding = harness.padding, cameraCommand = harness.command,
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
        val view = composeRule.runOnIdle { NativeMap.attached(harness.root).single() as MapView }
        composeRule.runOnIdle { view.getMapAsync { harness.map = it } }
        composeRule.waitUntil(10_000) { harness.map != null }
        return composeRule.runOnIdle { NativeMap.of(view, harness.map) }
    }

    /** Public city centres, far enough apart that the camera flies rather than pans. */
    private enum class Flight(val start: GeoPoint, val target: GeoPoint) {
        JAPAN(GeoPoint(35.6812, 139.7671), GeoPoint(34.7025, 135.4959)),
        CHINA(GeoPoint(31.2304, 121.4737), GeoPoint(39.9042, 116.4074)),
    }

    private class Harness(val flight: Flight) {
        lateinit var root: View
        val start = flight.start
        val target = flight.target
        val points = listOf(DiscoveryMapPoint("synthetic::flight-start", 902L, start, "", Color.MAGENTA))
        var command by mutableStateOf<DiscoveryCameraCommand?>(
            DiscoveryCameraCommand.Restore(1L, DiscoveryCameraPosition(start, START_ZOOM)),
        )
        var padding by mutableStateOf(PADDING)
        @Volatile var map: MapLibreMap? = null
        @Volatile var applied = emptyList<Long>()
        @Volatile var idles = 0
        @Volatile var manualMoves = 0
        @Volatile var unavailable = false
    }

    private companion object {
        const val START_ZOOM = 15f
        const val FLIGHT_SETTLE_MILLIS = 3_000L
        val PADDING = DiscoveryMapPadding(left = 0, top = 48, right = 0, bottom = 600)
        val HIGHER_CARD = DiscoveryMapPadding(left = 0, top = 48, right = 0, bottom = 900)
    }
}
