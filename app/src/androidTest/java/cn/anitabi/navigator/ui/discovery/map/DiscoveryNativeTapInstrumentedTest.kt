package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/**
 * Platform finger taps on a dot, as a real fingertip makes them: a couple of pixels of wobble before
 * lifting. The points are republished every 200 ms, as a background detail sync does, so a tap can
 * never wait for the view to settle. Public city-centre coordinates in Japan and China.
 */
class DiscoveryNativeTapInstrumentedTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun japanFingerTapsOpenThePlaceWhilePointsRepublish() = tapsWhileRepublishing(JAPAN)

    @Test fun chinaFingerTapsOpenThePlaceWhilePointsRepublish() = tapsWhileRepublishing(CHINA)

    @Test fun japanTapRightAfterAPanOpensThePlace() = tapAfterPan(JAPAN)

    @Test fun chinaTapRightAfterAPanOpensThePlace() = tapAfterPan(CHINA)

    @Test fun aTapOnANativeVectorDotOffersTheWholeDenseStackInDrawOrder() {
        val ids = List(128) { "903::" + it.toString().padStart(3, '0') }
        val harness = settledHarness(CHINA, ids, zoom = INDIVIDUAL_DOT_ZOOM + .25f)
        val native = nativeMap(harness)
        awaitDot(harness, native)
        NativeTouch.jitteredTap(dotOnScreen(harness, native))
        composeRule.waitUntil(5_000) { harness.overlaps.isNotEmpty() || harness.clicks.isNotEmpty() }
        composeRule.runOnIdle {
            assertEquals(listOf(ids.reversed()), harness.overlaps)
            assertTrue(harness.clicks.isEmpty())
            assertEquals(0, harness.manualMoves)
        }
    }

    private fun tapsWhileRepublishing(source: GeoPoint) {
        val harness = settledHarness(source)
        val native = nativeMap(harness)
        val republisher = Republisher(harness).also { it.start() }
        try {
            awaitDot(harness, native)
            repeat(TAP_ROUNDS) { assertOneTap(harness, native) }
            assertTrue("The fixture must actually republish during the taps", harness.republished >= TAP_ROUNDS)
        } finally {
            republisher.stop()
        }
    }

    private fun tapAfterPan(source: GeoPoint) {
        val harness = settledHarness(source)
        val native = nativeMap(harness)
        val republisher = Republisher(harness).also { it.start() }
        try {
            awaitDot(harness, native)
            val origin = screenOrigin(native)
            val start = origin + Offset(native.view.width / 2f, native.view.height / 4f)
            val idles = harness.idles
            NativeTouch.swipe(start, start - Offset(native.view.width / 8f, 0f), steps = 12, stepMillis = 25L)
            composeRule.waitUntil(10_000) { harness.idles > idles }
            // Straight away: well inside the view's settle delay, before any view read could finish.
            assertOneTap(harness, native)
        } finally {
            republisher.stop()
        }
    }

    /** One fingertip tap on the dot opens exactly that place, once, and is never taken for a map move. */
    private fun assertOneTap(harness: Harness, native: NativeMap) {
        val (clicks, moves) = composeRule.runOnIdle { harness.clicks.size to harness.manualMoves }
        val at = dotOnScreen(harness, native)
        NativeTouch.jitteredTap(at)
        composeRule.waitUntil(5_000) { harness.clicks.size > clicks }
        SystemClock.sleep(DUPLICATE_WINDOW_MILLIS)
        composeRule.runOnIdle {
            assertEquals("A tap opens its place exactly once", listOf(POINT_ID), harness.clicks.drop(clicks))
            assertTrue("A tap must not open the neighbouring place", harness.overlaps.isEmpty())
            assertEquals("A tap is not a map move, so the open card stays", moves, harness.manualMoves)
        }
    }

    private fun dotOnScreen(harness: Harness, native: NativeMap): Offset {
        val origin = screenOrigin(native)
        val dot = composeRule.runOnIdle { native.project(native.display(harness.source)) }
        assertTrue("The dot must still be on the map to be tapped",
            dot.x in 0f..native.view.width.toFloat() && dot.y in 0f..native.view.height.toFloat())
        return origin + Offset(dot.x, dot.y)
    }

    /** The dot layer is drawn when the dot's own colour shows at its centre. */
    private fun awaitDot(harness: Harness, native: NativeMap) {
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native SDK unavailable; this is a failed live map check" }
            val at = dotOnScreen(harness, native)
            val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return@waitUntil false
            try {
                (-2..2).any { dx -> (-2..2).any { dy ->
                    val x = at.x.toInt() + dx
                    val y = at.y.toInt() + dy
                    x in 0 until screenshot.width && y in 0 until screenshot.height && near(screenshot.getPixel(x, y), Color.MAGENTA)
                } }
            } finally { screenshot.recycle() }
        }
    }

    private fun near(actual: Int, expected: Int) = abs(Color.red(actual) - Color.red(expected)) <= 12 &&
        abs(Color.green(actual) - Color.green(expected)) <= 12 && abs(Color.blue(actual) - Color.blue(expected)) <= 12

    private fun screenOrigin(native: NativeMap): Offset {
        val location = IntArray(2).also { composeRule.runOnIdle { native.view.getLocationOnScreen(it) } }
        return Offset(location[0].toFloat(), location[1].toFloat())
    }

    private fun settledHarness(source: GeoPoint, stack: List<String> = emptyList(), zoom: Float = STREET_ZOOM): Harness {
        val harness = Harness(source, zoom)
        if (stack.isNotEmpty()) {
            val (dot, neighbour) = harness.points
            harness.points = stack.map { dot.copy(id = it) } + neighbour
        }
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
                    dataVersion = "synthetic-tap", points = harness.points,
                    selectedIds = emptySet(), focusedPointId = null,
                    imagesEnabled = false, darkTheme = false, padding = PADDING, cameraCommand = harness.command,
                    onVisibleIdsChanged = {},
                    onPointClick = { harness.clicks = harness.clicks + it },
                    onOverlapClick = { harness.overlaps = harness.overlaps + listOf(it.toList()) },
                    onCameraChanged = { harness.idles++ },
                    onManualMove = { harness.manualMoves++ },
                    onUnavailable = { harness.unavailable = true },
                    onCameraCommandApplied = { sequence, _ -> harness.applied += sequence; harness.command = null },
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

    /** Republishes the same places with new details on the main thread, as a background sync does. */
    private class Republisher(private val harness: Harness) : Runnable {
        private val handler = Handler(Looper.getMainLooper())

        override fun run() {
            val revision = harness.republished + 1
            harness.points = harness.points.map { it.copy(title = "Synthetic detail $revision") }
            harness.republished = revision
            handler.postDelayed(this, REPUBLISH_MILLIS)
        }

        fun start() { handler.postDelayed(this, REPUBLISH_MILLIS) }

        fun stop() = InstrumentationRegistry.getInstrumentation().runOnMainSync { handler.removeCallbacks(this) }
    }

    private class Harness(val source: GeoPoint, zoom: Float) {
        lateinit var root: View
        // About 450 m north: far outside the touch radius at street zoom, near enough to be on screen.
        private val neighbour = source.copy(latitude = source.latitude + .004)
        var points by mutableStateOf(listOf(
            DiscoveryMapPoint(POINT_ID, 903L, source, "", Color.MAGENTA),
            DiscoveryMapPoint(NEIGHBOUR_ID, 904L, neighbour, "", Color.CYAN),
        ))
        var command by mutableStateOf<DiscoveryCameraCommand?>(
            DiscoveryCameraCommand.Restore(1L, DiscoveryCameraPosition(source, zoom)),
        )
        @Volatile var map: MapLibreMap? = null
        @Volatile var applied = emptyList<Long>()
        @Volatile var clicks = emptyList<String>()
        @Volatile var overlaps = emptyList<List<String>>()
        @Volatile var idles = 0
        @Volatile var manualMoves = 0
        @Volatile var republished = 0
        @Volatile var unavailable = false
    }

    private companion object {
        /** Public city centres. */
        val JAPAN = GeoPoint(35.6812, 139.7671)
        val CHINA = GeoPoint(31.2304, 121.4737)
        const val POINT_ID = "synthetic::tap-target"
        const val NEIGHBOUR_ID = "synthetic::tap-neighbour"
        const val STREET_ZOOM = 15f
        const val TAP_ROUNDS = 5
        const val REPUBLISH_MILLIS = 200L
        /** A second delivery of the same tap would arrive well within this. */
        const val DUPLICATE_WINDOW_MILLIS = 600L
        val PADDING = DiscoveryMapPadding(left = 0, top = 48, right = 0, bottom = 600)
    }
}
