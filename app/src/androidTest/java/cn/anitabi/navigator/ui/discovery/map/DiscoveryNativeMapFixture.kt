package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Rect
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
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTraceConfig
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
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
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
/**
 * Shared fixture for the native map checks: real SDK views and projection, authored points and
 * image pixels. Marker rendering does not certify authenticated base tiles.
 */
@OptIn(DelicateCoilApi::class)
abstract class DiscoveryNativeMapFixture {
    @get:Rule val composeRule = createComposeRule()

    protected val application = ApplicationProvider.getApplicationContext<TestAnitabiApplication>()
    protected lateinit var previousLoader: ImageLoader
    protected lateinit var fixtureLoader: ImageLoader
    protected val imageRequests = AtomicInteger()
    @Volatile protected var imageGate: CompletableDeferred<Unit>? = null
    @Volatile protected var failImage = false

    @Before
    fun prepareFixtureImages() {
        previousLoader = SingletonImageLoader.get(application)
        fixtureLoader = ImageLoader.Builder(application).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    check(chain.request.data == AnitabiImageReference.request(SYNTHETIC_IMAGE_URL, AnitabiImageVariant.THUMBNAIL)) { "Unexpected fixture image request" }
                    imageRequests.incrementAndGet()
                    imageGate?.await()
                    if (failImage) return ErrorResult(image = null, request = chain.request, throwable = IllegalStateException("Synthetic image failure"))
                    val image = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(IMAGE_COLOR) }
                    return SuccessResult(image = image.asImage(), request = chain.request, dataSource = DataSource.MEMORY)
                }
            })
        }.build()
        SingletonImageLoader.setUnsafe(fixtureLoader)
    }

    @After
    fun restoreImageLoader() {
        imageGate?.cancel()
        SingletonImageLoader.setUnsafe(previousLoader)
        fixtureLoader.shutdown()
    }

    protected fun show(harness: Harness) {
        composeRule.setContent {
            val root = LocalView.current.rootView
            val presentationRevision = harness.presentationRevision
            SideEffect { harness.root = root }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, harness.fontScale),
                LocalDiscoveryTrace provides harness.trace) {
              AnitabiTheme(if (harness.dark) AppAppearance.DARK else AppAppearance.LIGHT) {
                if (harness.showMap) DiscoveryMap(
                    dataVersion = "synthetic-native", points = harness.points,
                    selectedIds = harness.selected, focusedPointId = harness.focused,
                    imagesEnabled = harness.imagesEnabled, darkTheme = harness.dark,
                    controlAreas = harness.controls,
                    padding = harness.padding, cameraCommand = harness.cameraCommand,
                    onVisibleIdsChanged = {
                        harness.visible = it; harness.visibleRevision = presentationRevision
                        harness.visibleIdleCount = harness.cameraIdleCount
                    },
                    onPointClick = { harness.clicks += it; harness.pointClick?.invoke(it) },
                    onSubjectClick = { harness.subjectClicks += it },
                    onOverlapClick = { harness.overlapClick(it) }, onCameraChanged = { harness.cameraIdleCount++ },
                    onManualMove = { harness.idleAtLastManualMove = harness.cameraIdleCount; harness.manualMoves++ },
                    onUnavailable = { harness.unavailable = true },
                    onCameraCommandApplied = { sequence, _ -> harness.applied += sequence },
                    viewportToken = harness.viewportToken,
                    onViewportCalculated = { token, ids -> harness.viewportCalculated(token, ids) },
                    modifier = Modifier.fillMaxSize().testTag(MAP_TAG),
                )
              }
            }
        }
    }

    protected fun awaitPoint(harness: Harness) {
        composeRule.waitUntil(30_000) {
            check(!harness.unavailable) { "Native map unavailable; this is a failed live SDK check" }
            harness.applied == listOf(1L) && harness.visible == setOf(POINT_ID)
        }
        composeRule.runOnIdle { assertEquals(1, nativeViews(harness.root).size) }
    }

    protected fun nativeView(harness: Harness): View = composeRule.runOnIdle { nativeViews(harness.root).single() }

    protected fun awaitPresentation(harness: Harness) {
        val revision = composeRule.runOnIdle { harness.presentationRevision }
        composeRule.waitUntil(10_000) {
            check(!harness.unavailable) { "Native map unavailable during presentation update" }
            harness.visibleRevision == revision && harness.visible == setOf(POINT_ID)
        }
    }

    protected fun awaitTheme(harness: Harness, view: View, dark: Boolean) {
        awaitMapTheme(sdkOf(harness, view), dark)
    }

    protected fun awaitMapTheme(map: MapLibreMap, dark: Boolean) {
        // Both OpenMapTiles styles share a name. Check the active background paint directly.
        val paper = Color.parseColor(if (dark) "#20242A" else "#F2EFE9")
        val name = if (dark) DARK_STYLE_NAME else LIGHT_STYLE_NAME
        composeRule.waitUntil(10_000) {
            composeRule.runOnIdle {
                val style = map.style?.takeIf { it.isFullyLoaded } ?: return@runOnIdle false
                val layer = style.getLayerAs<org.maplibre.android.style.layers.BackgroundLayer>("paper")
                if (layer != null) layer.backgroundColorAsInt == paper else style.json.contains(name)
            }
        }
    }

    /** Resolves the MapLibre map of [view] once and keeps it on the harness. */
    protected fun sdkOf(harness: Harness, view: View): MapLibreMap {
        harness.map?.let { return it }
        check(view is MapView) { "Expected the MapLibre map view" }
        var resolved: MapLibreMap? = null
        composeRule.runOnIdle { view.getMapAsync { resolved = it } }
        composeRule.waitUntil(10_000) { resolved != null }
        return requireNotNull(resolved).also { harness.map = it }
    }

    protected fun projection(harness: Harness, view: View): () -> ScreenPoint {
        val map = sdkOf(harness, view)
        val source = harness.points.first().coordinate
        return { map.projection.toScreenLocation(LatLng(source.latitude, source.longitude)).let { ScreenPoint(it.x, it.y) } }
    }

    protected fun assertStable(harness: Harness, view: View, project: () -> ScreenPoint, anchor: ScreenPoint, source: GeoPoint) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertSame(view, nativeViews(harness.root).single())
            assertTrue("Metadata/theme/selection must retain the native geographic anchor", near(anchor, project()))
            assertTrue("Source WGS84 fixture must remain unchanged", source == harness.points.first().coordinate)
            assertEquals(listOf(1L), harness.applied)
            assertEquals(setOf(POINT_ID), harness.visible)
        }
    }

    /** Called on Main; moves the camera by screen pixels the way a drag would, keeping zoom and padding. */
    protected fun scrollBy(sdk: MapLibreMap, dx: Float, dy: Float) {
        val camera = sdk.cameraPosition
        val centre = sdk.projection.toScreenLocation(requireNotNull(camera.target))
        val target = sdk.projection.fromScreenLocation(android.graphics.PointF(centre.x + dx, centre.y + dy))
        sdk.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(camera).target(target).build()))
    }

    /** Called on Main; compare target displacement in SDK pixels without logging geographic values. */
    protected fun assertCameraRetained(sdk: MapLibreMap, expected: CameraPosition) {
        val actual = sdk.cameraPosition
        val before = sdk.projection.toScreenLocation(requireNotNull(expected.target))
        val after = sdk.projection.toScreenLocation(requireNotNull(actual.target))
        assertTrue("Metadata/image completion must retain the camera target",
            abs(before.x - after.x) <= 3 && abs(before.y - after.y) <= 3)
        assertEquals("Metadata/image completion must retain zoom", expected.zoom, actual.zoom, .001)
        assertEquals(expected.bearing, actual.bearing, .001)
        assertEquals(expected.tilt, actual.tilt, .001)
    }

    protected fun clickAnchor(harness: Harness, anchor: ScreenPoint) {
        composeRule.runOnIdle { harness.clicks = emptyList() }
        // A real native touch must reach the SDK marker listener; no semantic click is substituted.
        composeRule.onNodeWithTag(MAP_TAG).performTouchInput { click(Offset(anchor.x, anchor.y)) }
        composeRule.waitUntil(5_000) { harness.clicks.isNotEmpty() }
        composeRule.runOnIdle { assertEquals(listOf(POINT_ID), harness.clicks) }
    }

    protected fun clickCover(harness: Harness, anchor: ScreenPoint) {
        composeRule.runOnIdle { harness.clicks = emptyList(); harness.subjectClicks = emptyList() }
        composeRule.onNodeWithTag(MAP_TAG).performTouchInput { click(Offset(anchor.x, anchor.y)) }
        composeRule.waitUntil(5_000) { harness.subjectClicks.isNotEmpty() }
        composeRule.runOnIdle {
            assertEquals(listOf(SUBJECT_ID), harness.subjectClicks)
            assertTrue("A cover opens its work, not the place under it", harness.clicks.isEmpty())
        }
    }

    protected fun awaitColor(harness: Harness, view: View, point: ScreenPoint, color: Int, stage: String, matches: Boolean = true) {
        val location = IntArray(2)
        var latest: Bitmap? = null
        var attempts = 0
        // UiAutomation includes SurfaceView pixels, unlike a Compose-only capture.
        try {
            composeRule.waitUntil(15_000) {
                composeRule.runOnIdle { view.getLocationOnScreen(location) }
                val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    ?: return@waitUntil false
                latest?.recycle()
                latest = screenshot
                attempts++
                val x = location[0] + point.x.roundToInt()
                val y = location[1] + point.y.roundToInt()
                val present = (-2..2).any { dx -> (-2..2).any { dy ->
                    x + dx in 0 until screenshot.width && y + dy in 0 until screenshot.height &&
                        sameColor(screenshot.getPixel(x + dx, y + dy), color)
                } }
                present == matches
            }
        } catch (failure: Throwable) {
            latest?.let { screenshot ->
                runCatching { saveRenderFailure(harness, view, screenshot, location, point, color, stage, attempts) }
                    .onFailure { failure.addSuppressed(AssertionError("Render diagnostics failed: ${it.javaClass.simpleName}")) }
            }
            throw failure
        } finally {
            latest?.recycle()
        }
    }

    protected fun saveRenderFailure(harness: Harness, view: View, screenshot: Bitmap, location: IntArray,
        point: ScreenPoint, color: Int, stage: String, attempts: Int) {
        val bounds = Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        if (!bounds.intersect(0, 0, screenshot.width, screenshot.height)) return
        val crop = Bitmap.createBitmap(screenshot, bounds.left, bounds.top, bounds.width(), bounds.height())
        try {
            val directory = File(requireNotNull(application.getExternalFilesDir(null)), "frontend-review").apply { mkdirs() }
            val name = "native-maplibre-$stage-failure"
            // Only this fixture-owned map viewport is retained; no device chrome or user UI.
            File(directory, "$name.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val expectedX = location[0] + point.x.roundToInt() - bounds.left
            val expectedY = location[1] + point.y.roundToInt() - bounds.top
            var matchingPixels = 0
            var nearestDistanceSquared = Long.MAX_VALUE
            var nearestDx = 0
            var nearestDy = 0
            for (y in 0 until crop.height) for (x in 0 until crop.width) {
                if (!sameColor(crop.getPixel(x, y), color)) continue
                matchingPixels++
                val dx = x - expectedX
                val dy = y - expectedY
                val distanceSquared = dx.toLong() * dx + dy.toLong() * dy
                if (distanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = distanceSquared; nearestDx = dx; nearestDy = dy
                }
            }
            val viewStats = composeRule.runOnIdle {
                "viewWidth=${view.width}\nviewHeight=${view.height}\n" +
                    "viewDensity=${view.resources.displayMetrics.density}\nhardwareAccelerated=${view.isHardwareAccelerated}\n" +
                    "attached=${view.isAttachedToWindow}\nshown=${view.isShown}\n" +
                    "visibleRevision=${harness.visibleRevision}\npresentationRevision=${harness.presentationRevision}\n"
            }
            File(directory, "$name.txt").writeText(viewStats +
                "screenWidth=${screenshot.width}\nscreenHeight=${screenshot.height}\nattempts=$attempts\n" +
                "imageRequests=${imageRequests.get()}\nmatchingPixels=$matchingPixels\n" +
                "nearestDx=$nearestDx\nnearestDy=$nearestDy\n")
        } finally { if (crop !== screenshot) crop.recycle() }
    }

    protected class Harness(val trace: DiscoveryLoadTrace = DiscoveryLoadTrace()) {
        lateinit var root: View
        var points by mutableStateOf(fixturePoints())
        var selected by mutableStateOf(emptySet<String>())
        var focused by mutableStateOf<String?>(null)
        var imagesEnabled by mutableStateOf(true)
        var controls by mutableStateOf(emptyList<ScreenRect>())
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var showMap by mutableStateOf(true)
        var padding by mutableStateOf(PADDING)
        var cameraCommand by mutableStateOf<DiscoveryCameraCommand>(DiscoveryCameraCommand.Focus(1L, POINT_ID))
        var presentationRevision by mutableStateOf(0)
        var viewportToken by mutableStateOf<DiscoveryViewportToken?>(null)
        var viewportCalculated: (DiscoveryViewportToken, Set<String>) -> Boolean = { _, _ -> false }
        var map: MapLibreMap? = null
        var pointClick: ((String) -> Unit)? = null
        var overlapClick: (List<String>) -> Unit = { error("Unexpected synthetic overlap") }
        @Volatile var visible = emptySet<String>()
        @Volatile var clicks = emptyList<String>()
        @Volatile var subjectClicks = emptyList<Long>()
        @Volatile var applied = emptyList<Long>()
        @Volatile var unavailable = false
        @Volatile var visibleRevision = -1
        @Volatile var manualMoves = 0
        @Volatile var idleAtLastManualMove = -1
        @Volatile var cameraIdleCount = 0
        @Volatile var visibleIdleCount = -1
    }

    companion object {
        const val POINT_ID = "synthetic::native-anchor"
        const val SUBJECT_ID = 901L
        const val WORK_TITLE = "Synthetic work"
        const val REGION_ZOOM = 10f
        const val MAP_TAG = "native-discovery-map"
        const val SYNTHETIC_IMAGE_URL = "https://image.anitabi.cn/synthetic-instrumentation-only.png"
        const val POINT_COLOR = 0xffd000d0.toInt()
        const val IMAGE_COLOR = 0xff00ccd0.toInt()
        val PADDING = DiscoveryMapPadding(left = 24, top = 48, right = 12, bottom = 120)

        const val LIGHT_STYLE_NAME = "Anitabi Navigator light"
        const val DARK_STYLE_NAME = "Anitabi Navigator dark"

        // Authored test grid, never downloaded source coordinates or a user's location.
        fun fixturePoints() = listOf(DiscoveryMapPoint(POINT_ID, SUBJECT_ID, GeoPoint(0.0, 0.0), "", POINT_COLOR))

        fun nativeViews(root: View): List<View> = buildList {
            if (root is MapView) add(root)
            else if (root is ViewGroup) repeat(root.childCount) { addAll(nativeViews(root.getChildAt(it))) }
        }

        fun near(first: ScreenPoint, second: ScreenPoint) = abs(first.x - second.x) <= 3f && abs(first.y - second.y) <= 3f
        fun sameColor(actual: Int, expected: Int) = abs(Color.red(actual) - Color.red(expected)) < 25 &&
            abs(Color.green(actual) - Color.green(expected)) < 25 && abs(Color.blue(actual) - Color.blue(expected)) < 25
    }
}
