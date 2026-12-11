package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.TestAnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTraceConfig
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.map.OfficialAmapCoordinateConverter
import cn.anitabi.navigator.ui.map.AmapMapView
import cn.anitabi.navigator.ui.map.isAmapNativeMapLibraryAvailable
import cn.anitabi.navigator.ui.map.NavigationMapView
import cn.anitabi.navigator.ui.map.animateCameraRespectingMotion
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.ErrorResult
import com.amap.api.maps.MapView as AmapNativeView
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.libraries.navigation.NavigationView
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
/**
 * Real SDK views/projection/dot and cover pixels/input; all point metadata and image pixels are authored fixtures.
 * Dot rendering does not certify authenticated base tiles; that is a separate provider availability check.
 */
@OptIn(DelicateCoilApi::class)
class DiscoveryNativeMapInstrumentedTest : DiscoveryNativeMapFixture() {
    @Test
    fun googleProjectionAndBitmapAnchorSurvivePresentationChanges() = verifyProvider(MapProvider.GOOGLE)

    @Test
    fun googleReadyViewportSpanRequiresAcceptedCurrentTokenAndIncludesDebounce() {
        // Compose schedules LaunchedEffect delays in virtual time; this tests span placement, not device speed.
        val trace = DiscoveryLoadTrace(DiscoveryLoadTraceConfig(enabled = true),
            nanoTime = { composeRule.mainClock.currentTime * 1_000_000L })
        val harness = Harness(MapProvider.GOOGLE, trace)
        val receivedToken = AtomicReference<DiscoveryViewportToken>()
        harness.viewportToken = DiscoveryViewportToken(dataVersion = "synthetic-ready", generation = 1)
        harness.viewportCalculated = { token, ids ->
            receivedToken.set(token)
            token == harness.viewportToken && ids == setOf(POINT_ID)
        }
        show(harness)
        awaitPoint(harness)
        composeRule.waitUntil(10_000) {
            trace.snapshot().stageEvents.any {
                it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION && it.outcome == DiscoveryLoadOutcome.OBSERVED
            }
        }
        val accepted = trace.snapshot().stageEvents.single { it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION }
        val indexReady = trace.snapshot().stageEvents.single { it.phase == DiscoveryLoadPhase.INDEX_BUILD }
        assertEquals(harness.viewportToken, receivedToken.get())
        assertEquals(1L, accepted.itemCount)
        assertTrue("Ready input timing must retain the existing debounce", requireNotNull(accepted.durationNanos) >= 300_000_000L)
        assertTrue("Index preparation must precede ready input", accepted.offsetNanos - accepted.durationNanos!! >= indexReady.offsetNanos)
        val beforeRejection = composeRule.runOnIdle {
            val lastSequence = trace.snapshot().events.last().sequence
            harness.viewportCalculated = { token, _ -> receivedToken.set(token); false }
            harness.viewportToken = harness.viewportToken!!.copy(generation = 2)
            lastSequence
        }
        composeRule.waitUntil(10_000) {
            val snapshot = trace.snapshot()
            receivedToken.get() == harness.viewportToken && snapshot.events.any {
                it.sequence > beforeRejection && it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION &&
                    it.outcome == DiscoveryLoadOutcome.CANCELLED
            } && snapshot.pendingSpans.none { it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION }
        }
        val rejected = trace.snapshot()
        assertEquals(harness.viewportToken, receivedToken.get())
        assertFalse(rejected.events.any {
            it.sequence > beforeRejection && it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION &&
                it.outcome == DiscoveryLoadOutcome.OBSERVED
        })
        assertTrue(rejected.pendingSpans.none { it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION })
    }

    @Test
    fun googleReadyViewportSpanClosesWhenMapDetachesDuringDebounce() {
        val trace = DiscoveryLoadTrace(DiscoveryLoadTraceConfig(enabled = true),
            nanoTime = { composeRule.mainClock.currentTime * 1_000_000L })
        val harness = Harness(MapProvider.GOOGLE, trace)
        val callbacks = AtomicInteger()
        harness.viewportCalculated = { _, _ -> callbacks.incrementAndGet(); true }
        show(harness)
        awaitPoint(harness)
        composeRule.mainClock.autoAdvance = false
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                harness.viewportToken = DiscoveryViewportToken(dataVersion = "synthetic-ready", generation = 1)
            }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            assertTrue(trace.snapshot().pendingSpans.any { it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION })
            InstrumentationRegistry.getInstrumentation().runOnMainSync { harness.showMap = false }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            assertEquals(0, callbacks.get())
            val cancelled = trace.snapshot()
            assertTrue(cancelled.events.any {
                it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION && it.outcome == DiscoveryLoadOutcome.CANCELLED
            })
            assertTrue(cancelled.pendingSpans.none { it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION })
            assertFalse(cancelled.events.any {
                it.phase == DiscoveryLoadPhase.READY_VIEWPORT_SELECTION && it.outcome == DiscoveryLoadOutcome.OBSERVED
            })
        } finally { composeRule.mainClock.autoAdvance = true }
        composeRule.runOnIdle { assertTrue(nativeViews(harness.root).isEmpty()) }
    }

    @Test
    fun googleTapOnStackedDotsListsEveryMemberWithoutMovingTheCamera() {
        val harness = Harness(MapProvider.GOOGLE)
        val source = harness.points.first()
        val overlaps = mutableListOf<List<String>>()
        harness.points = listOf(source, source.copy(id = "synthetic::overlap-second"), source.copy(id = "synthetic::overlap-third"))
        harness.imagesEnabled = false
        harness.cameraCommand = DiscoveryCameraCommand.Restore(1L, DiscoveryCameraPosition(source.coordinate, 15f))
        harness.overlapClick = { overlaps += it.toList() }
        val expected = harness.points.mapTo(hashSetOf()) { it.id }
        show(harness)
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native map unavailable for stacked dots" }
            harness.applied == listOf(1L) && harness.visible == expected
        }
        val view = nativeView(harness)
        val project = projection(harness, view)
        val sdk = requireNotNull(harness.googleMap)
        val anchor = composeRule.runOnIdle { project() }
        awaitColor(harness, view, anchor, POINT_COLOR, "stacked-dots")
        val camera = composeRule.runOnIdle { sdk.cameraPosition }
        composeRule.onNodeWithTag(MAP_TAG).performTouchInput { click(Offset(anchor.x, anchor.y)) }
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { overlaps.isNotEmpty() } }
        composeRule.runOnIdle {
            assertEquals("One native tap must deliver every stacked member exactly once",
                listOf(expected.sorted()), overlaps.map { it.sorted() })
            assertTrue("Stacked dots must not masquerade as a single point click", harness.clicks.isEmpty())
            assertGoogleCameraRetained(sdk, camera)
            assertTrue("Stacked dots must retain source coordinates", harness.points.all { it.coordinate == source.coordinate })
            assertSame(view, nativeViews(harness.root).single())
        }
    }

    @Test
    fun googleMinimalFocusKeepsVisibleTapStillAndOnlyUncoversHiddenPoint() {
        val harness = Harness(MapProvider.GOOGLE)
        harness.imagesEnabled = false
        val sourceBits = harness.points.map { it.coordinate.latitude.toRawBits() to it.coordinate.longitude.toRawBits() }
        show(harness)
        awaitPoint(harness)
        val view = nativeView(harness)
        val project = projection(harness, view)
        val sdk = requireNotNull(harness.googleMap)
        val density = view.resources.displayMetrics.density
        val idleBeforeOffset = harness.cameraIdleCount
        composeRule.runOnIdle { sdk.moveCamera(CameraUpdateFactory.scrollBy(-40f * density, 0f)) }
        composeRule.waitUntil(15_000) {
            harness.cameraIdleCount > idleBeforeOffset && harness.visibleIdleCount == harness.cameraIdleCount &&
                harness.visible == setOf(POINT_ID)
        }
        val visibleAnchor = composeRule.runOnIdle { project() }
        val visibleCamera = composeRule.runOnIdle { sdk.cameraPosition }
        composeRule.runOnIdle {
            val content = harness.padding.content(view.width, view.height)
            assertTrue("The off-centre fixture must already be inside the safe visible area", content.inset(28f * density).contains(visibleAnchor))
            assertFalse("An already-centred fixture would not detect an unnecessary refocus", near(content.center, visibleAnchor))
            harness.pointClick = { id ->
                harness.cameraCommand = DiscoveryCameraCommand.Focus(2L, id, minimallyPan = true)
                harness.presentationRevision++
            }
        }
        awaitColor(harness, view, visibleAnchor, POINT_COLOR, "minimal-visible-before-tap")
        clickAnchor(harness, visibleAnchor)
        awaitPresentation(harness)
        composeRule.runOnIdle {
            assertEquals(listOf(1L, 2L), harness.applied)
            assertGoogleCameraRetained(sdk, visibleCamera)
            assertTrue("Tapping an unobscured point must not recenter it", near(visibleAnchor, project()))
            harness.pointClick = null
            harness.padding = PADDING.copy(bottom = (view.height * .4f).roundToInt())
            harness.presentationRevision++
        }
        composeRule.waitUntil(10_000) { harness.visibleRevision == harness.presentationRevision }
        val idleBeforeCover = harness.cameraIdleCount
        composeRule.runOnIdle {
            val content = harness.padding.content(view.width, view.height)
            val coveredY = content.bottom + 20f * density
            sdk.moveCamera(CameraUpdateFactory.scrollBy(0f, project().y - coveredY))
        }
        composeRule.waitUntil(15_000) {
            check(!harness.unavailable) { "Native covered-point fixture unavailable" }
            harness.cameraIdleCount > idleBeforeCover && harness.visibleIdleCount == harness.cameraIdleCount && harness.visible.isEmpty()
        }
        val coveredAnchor = composeRule.runOnIdle { project() }
        val coveredZoom = composeRule.runOnIdle { sdk.cameraPosition.zoom }
        val expectedAnchor = composeRule.runOnIdle {
            val content = harness.padding.content(view.width, view.height)
            assertFalse("The fixture point must actually be covered by measured padding", content.contains(coveredAnchor))
            val pan = focusPan(coveredAnchor, content.inset(28f * density), minimallyPan = true)
            assertTrue("Only the covered vertical axis should need movement", abs(pan.x) <= 3f && pan.y > 0f)
            harness.cameraCommand = DiscoveryCameraCommand.Focus(3L, POINT_ID, minimallyPan = true)
            harness.presentationRevision++
            ScreenPoint(coveredAnchor.x - pan.x, coveredAnchor.y - pan.y)
        }
        awaitPresentation(harness)
        val uncoveredAnchor = composeRule.runOnIdle {
            val actual = project()
            assertEquals(listOf(1L, 2L, 3L), harness.applied)
            assertTrue("Native minimum pan must match the safe-edge pixel reference", near(expectedAnchor, actual))
            assertFalse("Uncovering a point must not reframe it at the content centre", near(actual, harness.padding.content(view.width, view.height).center))
            assertEquals("Minimum pan must retain zoom", coveredZoom, sdk.cameraPosition.zoom, .001f)
            assertTrue("Minimum pan must preserve every source Double bit",
                sourceBits == harness.points.map { it.coordinate.latitude.toRawBits() to it.coordinate.longitude.toRawBits() })
            assertSame(view, nativeViews(harness.root).single())
            actual
        }
        awaitColor(harness, view, uncoveredAnchor, POINT_COLOR, "minimal-uncovered-dot")
        clickAnchor(harness, uncoveredAnchor)
    }

    @Test
    fun googleFitAllIncludesDateLineMembersAndDistantOutlierInsidePadding() {
        // Authored geometry only: three neighbours straddle the date line and one point is far away.
        val points = listOf(
            DiscoveryMapPoint("synthetic::date-east", 901L, GeoPoint(3.125000000000004, 179.25000000000003),
                MapProvider.GOOGLE, "", POINT_COLOR),
            DiscoveryMapPoint("synthetic::date-west", 901L, GeoPoint(4.250000000000008, -179.12500000000003),
                MapProvider.GOOGLE, "", POINT_COLOR),
            DiscoveryMapPoint("synthetic::date-near", 901L, GeoPoint(5.375000000000012, 178.75000000000006),
                MapProvider.GOOGLE, "", POINT_COLOR),
            DiscoveryMapPoint(POINT_ID, 901L, GeoPoint(-28.625000000000004, 145.37500000000003),
                MapProvider.GOOGLE, "", POINT_COLOR),
        )
        val sourceBits = points.map { it.coordinate.latitude.toRawBits() to it.coordinate.longitude.toRawBits() }
        val dateLineIds = points.dropLast(1).mapTo(hashSetOf()) { it.id }
        val allIds = points.mapTo(hashSetOf()) { it.id }
        val harness = Harness(MapProvider.GOOGLE).apply {
            this.points = points
            imagesEnabled = false
            cameraCommand = DiscoveryCameraCommand.FitAll(1L, dateLineIds)
        }
        show(harness)
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native map unavailable during date-line fit" }
            harness.applied == listOf(1L) && harness.visible == dateLineIds
        }
        val view = nativeView(harness) as NavigationView
        var readyMap: GoogleMap? = null
        composeRule.runOnIdle { view.getMapAsync { readyMap = it } }
        composeRule.waitUntil(10_000) { readyMap != null }
        val sdk = requireNotNull(readyMap)
        val outlier = points.last().coordinate.let { LatLng(it.latitude, it.longitude) }
        val nearZoom = composeRule.runOnIdle {
            val bounds = sdk.projection.visibleRegion.latLngBounds
            assertTrue("The tight date-line viewport must cross the antimeridian",
                bounds.southwest.longitude > bounds.northeast.longitude)
            assertFalse("The distant outlier must start outside the tight viewport", bounds.contains(outlier))
            sdk.cameraPosition.zoom
        }
        composeRule.runOnIdle {
            harness.padding = DiscoveryMapPadding(left = (view.width * .18f).roundToInt(),
                top = (view.height * .12f).roundToInt(), right = (view.width * .08f).roundToInt(),
                bottom = (view.height * .30f).roundToInt())
            harness.cameraCommand = DiscoveryCameraCommand.FitAll(2L)
        }
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native map unavailable during full fit" }
            harness.applied == listOf(1L, 2L) && harness.visible == allIds &&
                harness.visibleIdleCount == harness.cameraIdleCount
        }
        val outlierAnchor = composeRule.runOnIdle {
            val content = harness.padding.content(view.width, view.height)
            val projection = sdk.projection
            val bounds = projection.visibleRegion.latLngBounds
            assertTrue("FitAll must zoom out to include the distant outlier", sdk.cameraPosition.zoom < nearZoom)
            assertTrue("Full framing must retain the date-line crossing", bounds.southwest.longitude > bounds.northeast.longitude)
            points.forEach { point ->
                val position = LatLng(point.coordinate.latitude, point.coordinate.longitude)
                val screen = projection.toScreenLocation(position)
                assertTrue("Every original member must be inside the SDK visible bounds", bounds.contains(position))
                assertTrue("Every original member must fit inside measured panel padding",
                    content.contains(ScreenPoint(screen.x.toFloat(), screen.y.toFloat())))
            }
            assertTrue("FitAll must preserve every source Double bit",
                sourceBits == harness.points.map { it.coordinate.latitude.toRawBits() to it.coordinate.longitude.toRawBits() })
            assertSame(view, nativeViews(harness.root).single())
            projection.toScreenLocation(outlier).let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }
        }
        awaitColor(harness, view, outlierAnchor, POINT_COLOR, "fit-all-outlier-dot")
        clickAnchor(harness, outlierAnchor)
    }

    @Test
    fun googleFailedCoverKeepsTheWorkTappableWithoutRepeatedRequests() {
        failImage = true
        val harness = Harness(MapProvider.GOOGLE)
        harness.points = harness.points.map { it.copy(subjectTitle = WORK_TITLE, subjectImageUrl = SYNTHETIC_IMAGE_URL) }
        harness.cameraCommand = DiscoveryCameraCommand.Restore(1L, DiscoveryCameraPosition(harness.points.first().coordinate, REGION_ZOOM))
        show(harness)
        awaitPoint(harness)
        composeRule.waitUntil(10_000) { imageRequests.get() == 1 }
        val view = nativeView(harness)
        val project = projection(harness, view)
        val anchor = composeRule.runOnIdle { project() }
        val density = view.resources.displayMetrics.density
        // Without its cover the work shows its colour disc, still standing on its point.
        awaitColor(harness, view, ScreenPoint(anchor.x - 12f * density, anchor.y), POINT_COLOR, "failed-cover-disc")
        clickCover(harness, anchor)
        composeRule.runOnIdle { harness.selected = setOf(POINT_ID); harness.dark = true; harness.presentationRevision++ }
        awaitPresentation(harness)
        awaitTheme(harness, view, true)
        awaitColor(harness, view, anchor, POINT_COLOR, "failed-cover-selected-highlight")
        composeRule.runOnIdle {
            assertEquals("A failed cover must retain its indexed member", setOf(POINT_ID), harness.visible)
            assertEquals("Presentation changes must respect the failure cache", 1, imageRequests.get())
            assertSame(view, nativeViews(harness.root).single())
        }
        // The picked place's highlight sits above the cover and opens the place.
        clickAnchor(harness, anchor)
    }

    @Test
    fun googleBrowsingThemeChangesInPlaceAndDisabledMotionMovesImmediately() {
        var dark by mutableStateOf(false)
        var sdk: GoogleMap? = null
        var root: View? = null
        var unavailable = false
        composeRule.setContent {
            val currentRoot = LocalView.current.rootView
            SideEffect { root = currentRoot }
            AnitabiTheme(if (dark) AppAppearance.DARK else AppAppearance.LIGHT) {
                NavigationMapView(
                    onMapReady = { sdk = it },
                    onUnavailable = { unavailable = true }, modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitUntil(30_000) {
            check(!unavailable) { "Native browsing map unavailable" }
            sdk != null
        }
        val view = composeRule.runOnIdle { nativeViews(requireNotNull(root)).single() as NavigationView }
        composeRule.runOnIdle { dark = true }
        composeRule.waitUntil(10_000) {
            composeRule.runOnIdle { sdk!!.mapColorScheme == MapColorScheme.DARK }
        }
        composeRule.runOnIdle { dark = false }
        composeRule.waitUntil(10_000) {
            composeRule.runOnIdle { sdk!!.mapColorScheme == MapColorScheme.LIGHT }
        }
        composeRule.runOnIdle {
            assertSame("Appearance changes must retain the active browsing view", view, nativeViews(requireNotNull(root)).single())
            assertFalse("Run the reduced-motion case with emulator animations disabled", ValueAnimator.areAnimatorsEnabled())
            val map = requireNotNull(sdk)
            val zoom = (map.cameraPosition.zoom + 1f).coerceAtMost(map.maxZoomLevel)
            map.animateCameraRespectingMotion(CameraUpdateFactory.zoomTo(zoom))
            assertEquals("Disabled motion must update synchronously", zoom, map.cameraPosition.zoom, .001f)
        }
    }

    @Test
    fun googleGestureSurvivesLateCoverAndMeasuredPanelPadding() {
        val harness = Harness(MapProvider.GOOGLE)
        // Region zoom, so the work shows a cover: its colour disc first, the image once it loads.
        harness.cameraCommand = DiscoveryCameraCommand.Restore(1L, DiscoveryCameraPosition(harness.points.first().coordinate, REGION_ZOOM))
        show(harness)
        awaitPoint(harness)
        val view = nativeView(harness)
        val project = projection(harness, view)
        val sdk = requireNotNull(harness.googleMap)
        val sourceCoordinates = harness.points.associate { it.id to it.coordinate }
        val initialAnchor = composeRule.runOnIdle { project() }
        val initialCamera = composeRule.runOnIdle { sdk.cameraPosition }
        val density = view.resources.displayMetrics.density
        awaitColor(harness, view, initialAnchor, POINT_COLOR, "gesture-initial-dot")
        val idleBeforeDrag = harness.cameraIdleCount
        val movesBeforeDrag = harness.manualMoves
        composeRule.onNodeWithTag(MAP_TAG).performTouchInput {
            val start = Offset(width * .25f, height * .7f)
            val end = Offset(width * .39f, start.y)
            down(start)
            repeat(12) { step -> moveTo(start + (end - start) * ((step + 1) / 12f), 40L) }
            // End with a stationary event, so the regression observes a completed drag instead of a fling.
            moveTo(end, 300L)
            up()
        }
        composeRule.waitUntil(15_000) {
            check(!harness.unavailable) { "Native map unavailable after drag" }
            harness.manualMoves > movesBeforeDrag && harness.cameraIdleCount > idleBeforeDrag &&
                harness.cameraIdleCount > harness.idleAtLastManualMove &&
                harness.visibleIdleCount == harness.cameraIdleCount && harness.visible == setOf(POINT_ID)
        }
        val draggedCamera = composeRule.runOnIdle { sdk.cameraPosition }
        val draggedAnchor = composeRule.runOnIdle { project() }
        val draggedMoves = harness.manualMoves
        composeRule.runOnIdle {
            assertTrue("The injected native drag must visibly change map framing",
                abs(draggedAnchor.x - initialAnchor.x) > 24f * density)
            assertEquals("A one-finger drag must retain zoom", initialCamera.zoom, draggedCamera.zoom, .001f)
        }
        awaitColor(harness, view, draggedAnchor, POINT_COLOR, "gesture-dragged-dot")

        val gate = CompletableDeferred<Unit>()
        imageGate = gate
        val requestsBeforeMetadata = imageRequests.get()
        composeRule.runOnIdle {
            harness.points = harness.points.map { it.copy(title = "Synthetic delayed metadata", subjectImageUrl = SYNTHETIC_IMAGE_URL) }
            harness.presentationRevision++
        }
        awaitPresentation(harness)
        composeRule.waitUntil(10_000) { imageRequests.get() > requestsBeforeMetadata }
        assertFalse("The fixture image must still be pending while the panel changes", gate.isCompleted)
        composeRule.runOnIdle {
            assertGoogleCameraRetained(sdk, draggedCamera)
            assertTrue("Metadata must retain the dragged geographic anchor", near(draggedAnchor, project()))
            harness.padding = PADDING.copy(bottom = (view.height * .3f).roundToInt())
            harness.presentationRevision++
        }
        awaitPresentation(harness)
        val paddedAnchor = composeRule.runOnIdle { project() }
        val paddedCamera = composeRule.runOnIdle { sdk.cameraPosition }
        composeRule.runOnIdle {
            val originalCentre = PADDING.content(view.width, view.height).center
            val paddedCentre = harness.padding.content(view.width, view.height).center
            assertEquals("Measured panel padding must not refit or reset zoom", draggedCamera.zoom, paddedCamera.zoom, .001f)
            assertEquals(draggedCamera.bearing, paddedCamera.bearing, .001f)
            assertEquals(draggedCamera.tilt, paddedCamera.tilt, .001f)
            // Only bottom padding changes. Permit its vertical translation without losing the horizontal drag.
            assertEquals("Panel padding must preserve the user's horizontal framing",
                draggedAnchor.x - originalCentre.x, paddedAnchor.x - paddedCentre.x, 3f)
            assertTrue("Panel changes must not return the marker to its initial framing",
                abs(paddedAnchor.x - paddedCentre.x) > 24f * density)
        }
        gate.complete(Unit)
        awaitColor(harness, view, paddedAnchor, IMAGE_COLOR, "gesture-late-cover")
        composeRule.runOnIdle {
            assertGoogleCameraRetained(sdk, paddedCamera)
            assertTrue("The completed image must retain the padded geographic anchor", near(paddedAnchor, project()))
            assertSame(view, nativeViews(harness.root).single())
            assertEquals("Automatic focus must not be applied again", listOf(1L), harness.applied)
            assertEquals("Presentation updates must not synthesize gestures", draggedMoves, harness.manualMoves)
            assertTrue("Source coordinates must survive gesture and presentation changes unchanged",
                sourceCoordinates == harness.points.associate { it.id to it.coordinate })
        }
        clickCover(harness, paddedAnchor)
    }

    @Test
    fun amapProjectionAndBitmapAnchorSurvivePresentationChanges() = verifyProvider(MapProvider.AMAP)

    @Test
    fun unsupportedAmapAbiReportsUnavailableWithoutConstructingSdkView() {
        assertFalse("Run this fixture only on an ABI without the AMap native library",
            isAmapNativeMapLibraryAvailable(application))
        prepareAmap()
        val root = AtomicReference<View?>()
        val unavailable = AtomicBoolean(false)
        val ready = AtomicBoolean(false)
        composeRule.setContent {
            val currentRoot = LocalView.current.rootView
            SideEffect { root.set(currentRoot) }
            AnitabiTheme {
                AmapMapView(privacyReady = true, onMapReady = { ready.set(true) },
                    onUnavailable = { unavailable.set(true) }, modifier = Modifier.fillMaxSize())
            }
        }
        composeRule.waitUntil(10_000) { unavailable.get() }
        composeRule.runOnIdle {
            assertFalse("An unsupported native library must never deliver a map", ready.get())
            assertTrue("No native SDK View may be attached on the unsupported ABI",
                nativeViews(requireNotNull(root.get())).isEmpty())
        }
    }

    @Test
    fun amapWorkCoverExposesItsTitleToNativeAccessibility() {
        prepareAmap()
        val harness = Harness(MapProvider.AMAP)
        harness.points = harness.points.map { it.copy(subjectTitle = WORK_TITLE) }
        // The WGS84 fixture is within a few pixels of its display position at region zoom.
        harness.cameraCommand = DiscoveryCameraCommand.Restore(1L,
            DiscoveryCameraPosition(harness.points.first().coordinate, REGION_ZOOM, provider = MapProvider.AMAP))
        show(harness)
        awaitPoint(harness)
        val view = nativeView(harness) as AmapNativeView
        composeRule.waitUntil(10_000) {
            composeRule.runOnIdle { view.map.mapScreenMarkers.any { it.title == WORK_TITLE } }
        }
        // Dots are tile pixels, not markers: the work's cover is the only native marker.
        composeRule.runOnIdle { assertEquals(1, view.map.mapScreenMarkers.size) }
    }

    @Test
    fun switchingProvidersAndLeavingMapRetainsOnlyOneAttachedSdkView() {
        prepareAmap()
        val harness = Harness(MapProvider.GOOGLE)
        show(harness)
        awaitPoint(harness)
        val first = nativeView(harness)
        composeRule.runOnIdle {
            harness.provider = MapProvider.AMAP
            harness.points = fixturePoints(MapProvider.AMAP)
            harness.visible = emptySet()
            harness.applied = emptyList()
        }
        awaitPoint(harness)
        composeRule.runOnIdle {
            val second = nativeViews(harness.root).single()
            assertTrue(second is AmapNativeView)
            assertFalse(first.isAttachedToWindow)
            harness.showMap = false
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertTrue(nativeViews(harness.root).isEmpty()) }
    }

    private fun verifyProvider(provider: MapProvider) {
        if (provider == MapProvider.AMAP) prepareAmap()
        val harness = Harness(provider)
        show(harness)
        awaitPoint(harness)
        val view = nativeView(harness)
        val projection = projection(harness, view)
        val originalSource = harness.points.first().coordinate
        val anchor = composeRule.runOnIdle { projection() }
        composeRule.runOnIdle {
            val expected = PADDING.content(view.width, view.height).center
            assertTrue("Native projection must place the point in the measured content centre", near(anchor, expected))
        }
        awaitTheme(harness, view, dark = false)
        // At street zoom the point is a tile dot, opened by a plain map tap.
        awaitColor(harness, view, anchor, POINT_COLOR, "initial-dot")
        clickAnchor(harness, anchor)

        // Picked and open: a highlight above the dot, which still opens the place.
        composeRule.runOnIdle {
            harness.dark = true
            harness.selected = setOf(POINT_ID)
            harness.focused = POINT_ID
            harness.points = harness.points.map { it.copy(title = "Synthetic updated metadata") }
            harness.presentationRevision++
        }
        awaitPresentation(harness)
        awaitTheme(harness, view, dark = true)
        awaitColor(harness, view, anchor, POINT_COLOR, "dark-selected-dot")
        assertStable(harness, view, projection, anchor, originalSource)
        clickAnchor(harness, anchor)

        // At region zoom the work stands on its point as a cover, which opens the work.
        val density = application.resources.displayMetrics.density
        composeRule.runOnIdle {
            harness.dark = false
            harness.selected = emptySet()
            harness.focused = null
            harness.points = harness.points.map { it.copy(subjectTitle = WORK_TITLE, subjectImageUrl = SYNTHETIC_IMAGE_URL) }
            harness.cameraCommand = DiscoveryCameraCommand.Restore(2L, regionCamera(harness, view))
            harness.presentationRevision++
        }
        composeRule.waitUntil(15_000) { harness.applied == listOf(1L, 2L) }
        awaitPresentation(harness)
        val cover = composeRule.runOnIdle { projection() }
        composeRule.waitUntil(10_000) { imageRequests.get() > 0 }
        awaitColor(harness, view, cover, IMAGE_COLOR, "work-cover")
        clickCover(harness, cover)

        // Covers off: the work's colour disc stands in for its cover.
        composeRule.runOnIdle { harness.imagesEnabled = false; harness.presentationRevision++ }
        awaitPresentation(harness)
        val disc = ScreenPoint(cover.x - 12f * density, cover.y)
        awaitColor(harness, view, cover, IMAGE_COLOR, "cover-off", matches = false)
        awaitColor(harness, view, disc, POINT_COLOR, "colour-disc")
        clickCover(harness, cover)

        // Larger text grows the name, never moves the cover off its point.
        composeRule.runOnIdle { harness.fontScale = 2f; harness.presentationRevision++ }
        awaitPresentation(harness)
        awaitColor(harness, view, disc, POINT_COLOR, "enlarged-colour-disc")
        composeRule.runOnIdle {
            assertTrue("Font changes must keep the cover on its point", near(cover, projection()))
            assertEquals("Covers off and font changes must not request images again", 1, imageRequests.get())
        }
        clickCover(harness, cover)
    }

    /** The current camera at region zoom, in the SDK's own display coordinates. */
    private fun regionCamera(harness: Harness, view: View): DiscoveryCameraPosition = when (view) {
        is NavigationView -> requireNotNull(harness.googleMap).cameraPosition.target
            .let { DiscoveryCameraPosition(GeoPoint(it.latitude, it.longitude), REGION_ZOOM, provider = MapProvider.GOOGLE) }
        is AmapNativeView -> view.map.cameraPosition.target
            .let { DiscoveryCameraPosition(GeoPoint(it.latitude, it.longitude), REGION_ZOOM, provider = MapProvider.AMAP) }
        else -> error("Expected an actual provider SDK view")
    }
}
