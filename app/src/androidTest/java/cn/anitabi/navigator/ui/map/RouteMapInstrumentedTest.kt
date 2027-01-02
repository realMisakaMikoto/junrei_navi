package cn.anitabi.navigator.ui.map

import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.MemoryDiscoveryCache
import cn.anitabi.navigator.SyntheticDiscoveryFixture
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.journal.Book
import cn.anitabi.navigator.ui.journal.BookPages
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.navigation.NavigationActions
import cn.anitabi.navigator.ui.navigation.NavigationScreen
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.copy.MapCopy
import cn.anitabi.navigator.ui.captureFrontendReview
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.discovery.map.NativeMap
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.discovery.map.discoveryUserLocationColor
import cn.anitabi.navigator.ui.settings.MapSources
import cn.anitabi.navigator.ui.tapOnScreen
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/**
 * The real camera of a route map and fingers on it, on a phone held upright. The places are public
 * ones in Tokyo. Checks both the camera and the markers the user can actually see.
 */
class RouteMapInstrumentedTest {
    @get:Rule val composeRule = createComposeRule()

    private val page = StateRestorationTester(composeRule)

    /** Read whenever the page is made; a change is seen by the next page, as when the phone is turned. */
    private var isOnItsSide = false
    private lateinit var root: View
    private lateinit var colors: RouteColors
    private var places by mutableStateOf(listOf(station, palace))
    private var card by mutableStateOf(0.dp)
    private var banner by mutableStateOf(0.dp)
    private var day = false
    private var guidance by mutableStateOf<MapGuidance?>(null)

    /** Another lifecycle than that of the test's own page. */
    private var newLife by mutableStateOf<LifecycleOwner?>(null)
    private var moves = 0
    private val touches = mutableListOf<Boolean>()

    /** Every zoom the camera has been at. */
    private val zooms = mutableListOf<Double>()

    @OptIn(DelicateCoilApi::class)
    @Test
    fun tappingANavigationStopOpensItsCardBeforeTheViewerAndKeepsTheMap() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val previous = SingletonImageLoader.get(context)
        val image = androidx.core.graphics.createBitmap(64, 48).apply { eraseColor(0xff417376.toInt()) }.asImage()
        val loader = ImageLoader.Builder(context).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain) =
                    SuccessResult(image, chain.request, DataSource.MEMORY)
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        try {
            card = CARD
            guidance = guiding(GuidanceView.OVERVIEW)
            places = listOf(station, palace, palace.copy(id = "other", name = "另一张")).mapIndexed { index, point ->
                point.copy(imageUrl = "https://image.anitabi.cn/points/synthetic-owner/picture-$index.png")
            }
            val map = show(navigation = true)
            awaitInSight(map)
            awaitInput()
            val camera = awaitRest(map)
            val at = composeRule.runOnIdle {
                val p = map.projection.toScreenLocation(LatLng(palace.coordinate.latitude, palace.coordinate.longitude))
                val corner = IntArray(2).also(nativeView()::getLocationOnScreen)
                Offset(p.x + corner[0], p.y + corner[1])
            }
            NativeTouch.jitteredTap(at)
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("第 2 站 · 皇居").fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithContentDescription(ImageCopy.CLOSE_VIEWER).assertDoesNotExist()
            composeRule.onNodeWithTag("scene_camera").assertIsDisplayed()
            composeRule.onNodeWithTag("scene_reference").captureFrontendReview("navigation-stop", nativeWindow = true)
            composeRule.onNodeWithTag("scene_reference").assertIsDisplayed().performClick()
            composeRule.onNodeWithContentDescription("下一张").performClick()
            composeRule.onNodeWithText("第 3 站 · 另一张", substring = true).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(ImageCopy.CLOSE_VIEWER).performClick()
            composeRule.onNodeWithText("第 3 站 · 另一张").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("返回导航").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("第 3 站 · 另一张").assertDoesNotExist()
            assertSame(map, awaitMap())
            composeRule.runOnIdle { assertTrue(map.cameraPosition.showsTheSameAs(camera)) }
        } finally {
            SingletonImageLoader.setUnsafe(previous)
            loader.shutdown()
        }
    }

    @Test
    fun routeNumberAndPositionRemainVisibleAfterPanning() {
        guidance = guiding(GuidanceView.OVERVIEW)
        val map = show()
        awaitInSight(map)
        fun checkMarkers() {
            awaitRest(map)
            val (user, stop, scale) = composeRule.runOnIdle {
                val projection = MapLibreStops(map)
                Triple(projection.project(station.coordinate), projection.project(palace.coordinate),
                    nativeView().resources.displayMetrics.density)
            }
            composeRule.waitUntil(8_000) {
                val image = composeRule.onNodeWithTag(MAP).captureToImage().toPixelMap()
                // The test uses an approximate position (a hollow ring). Sample the ring and
                // the solid part of the numbered stop, clear of the digit and its outline.
                val blue = image[(user.x + 5f * USER_SCALE * scale).toInt(), user.y.toInt()]
                val badge = image[(stop.x + 10f * scale).toInt(), stop.y.toInt()]
                blue.toArgb() == discoveryUserLocationColor(colors.isDark) && badge.toArgb() == colors.stopFill
            }
        }
        checkMarkers()
        val before = composeRule.runOnIdle { map.cameraPosition }
        composeRule.runOnIdle {
            val center = checkNotNull(before.target)
            val moved = LatLng(center.latitude + .001, center.longitude)
            map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(before).target(moved).build()))
        }
        awaitCamera(map) { !it.showsTheSameAs(before) }
        checkMarkers()
    }

    @Test
    fun aMeasuredHalfOpenDayKeepsAllItsStopsAboveTheBottomSheet() {
        day = true
        val map = show()
        awaitInSight(map)
        composeRule.runOnIdle {
            val view = nativeView()
            val height = (view.height / view.resources.displayMetrics.density).dp
            banner = height * .06f
            card = height * .76f
        }
        awaitInSight(map)
        awaitRest(map)
        composeRule.runOnIdle {
            val view = nativeView()
            places.forEach { stop ->
                val point = map.projection.toScreenLocation(LatLng(stop.coordinate.latitude, stop.coordinate.longitude))
                assertTrue(point.y in view.height * .06f..view.height * .24f)
            }
        }
    }

    @Test
    fun itOpensOnItsPlacesWithoutFlyingInFromTheWorld() {
        val map = show()
        // A card comes to rest a moment after its screen has opened.
        composeRule.runOnIdle { card = CARD }
        awaitInSight(map)
        composeRule.runOnIdle { assertTrue("It came by way of $zooms", zooms.none { it in WORLD_ZOOM..CITY_ZOOM }) }
    }

    @Test
    fun placesAFewMetresApartKeepTheStreetsAroundThem() {
        places = listOf(station, station.copy(id = "beside", coordinate = station.coordinate.copy(latitude = 35.68125)))
        card = CARD
        val map = show()
        awaitInSight(map)
        composeRule.runOnIdle { assertEquals(MAX_FRAME_ZOOM, map.cameraPosition.zoom, .01) }
    }

    @Test
    fun theMarkInTheCornerListsWhoseMapItIs() {
        show()
        val strip = composeRule.onNodeWithTag("map-credits")
        composeRule.waitUntil(10_000) { strip.isDisplayed() }
        strip.tapOnScreen()
        composeRule.onNodeWithText(MapCopy.SOURCES).assertIsDisplayed()
        MapSources.forEach { (name) -> composeRule.onNodeWithText(name).assertIsDisplayed() }
    }

    @Test
    fun aMapMovedByHandStaysUntilItIsAskedBack() {
        card = CARD
        val map = show()
        awaitInSight(map)
        composeRule.onNodeWithText(RouteMapCopy.ALL_PLACES).assertDoesNotExist()

        drag(map)
        composeRule.onNodeWithText(RouteMapCopy.ALL_PLACES).assertIsDisplayed()
        val strip = composeRule.onNodeWithTag("map-credits").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val pill = composeRule.onNodeWithText(RouteMapCopy.ALL_PLACES).fetchSemanticsNode().boundsInRoot
        assertFalse("$strip under $pill", strip.overlaps(pill))
        val left = composeRule.runOnIdle { map.cameraPosition }
        composeRule.runOnIdle { card = LOWER_CARD }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.runOnIdle { assertTrue("A card that moves must leave the map alone", map.cameraPosition.showsTheSameAs(left)) }

        composeRule.onNodeWithText(RouteMapCopy.ALL_PLACES).performClick()
        awaitInSight(map)
        composeRule.onNodeWithText(RouteMapCopy.ALL_PLACES).assertDoesNotExist()
    }

    @Test
    fun aMapMovedByHandLooksTheSameAfterThePhoneIsTurned() {
        card = CARD
        val upright = show()
        awaitInSight(upright)
        drag(upright)
        val left = composeRule.runOnIdle { upright.cameraPosition }

        isOnItsSide = true
        page.emulateSavedInstanceStateRestore()
        val onItsSide = awaitMap()
        awaitCamera(onItsSide) { it.showsTheSameAs(left) }
        composeRule.onNodeWithText(RouteMapCopy.ALL_PLACES).performClick()
        awaitInSight(onItsSide)
    }

    @Test
    fun theSameMapGoesOnWhenItsPageGetsANewLifecycle() {
        card = CARD
        val map = show()
        awaitInSight(map)
        drag(map)
        val left = composeRule.runOnIdle { map.cameraPosition }
        val view = composeRule.runOnIdle { nativeView() as MapView }

        composeRule.runOnIdle { newLife = PageInFront() }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertFalse("The map has come to its end", view.isDestroyed)
            assertSame(view, nativeView())
            assertTrue(map.cameraPosition.showsTheSameAs(left))
        }
    }

    private class PageInFront : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    @Test
    fun underGuidanceTooTheMapStaysWhereItWasMovedToWhenThePhoneIsTurned() {
        card = CARD
        guidance = guiding(GuidanceView.FOLLOW)
        val upright = show()
        val close = followFraming(TravelMode.WALK, isHeadingUp = false).zoom
        awaitCamera(upright) { it.zoom > close - .01 }
        drag(upright)
        val left = composeRule.runOnIdle {
            assertEquals(GuidanceView.FREE, guidance?.view)
            assertEquals("the finger came down and has left again", listOf(true, false), touches)
            upright.cameraPosition
        }

        isOnItsSide = true
        page.emulateSavedInstanceStateRestore()
        awaitCamera(awaitMap()) { it.showsTheSameAs(left) }
    }

    @Test
    fun aDoubleTapMovesTheMapAndTheWholeWayCanBeAskedForAgain() {
        card = CARD
        guidance = guiding(GuidanceView.OVERVIEW)
        val map = show()
        awaitInSight(map)
        awaitInput()
        val whole = awaitRest(map)

        composeRule.onNodeWithTag(MAP).performTouchInput { doubleClick(Offset(width / 2f, height / 4f)) }
        composeRule.waitUntil(5_000) { moves > 0 }
        awaitCamera(map) { it.zoom > whole.zoom + .9 }
        awaitRest(map)

        composeRule.runOnIdle { guidance = guidance?.copy(view = GuidanceView.OVERVIEW, overviewRequest = 1) }
        awaitCamera(map) { it.showsTheSameAs(whole) }
    }

    @Test
    fun aTapWithTwoFingersLeavesTheUserBehind() {
        card = CARD
        guidance = guiding(GuidanceView.FOLLOW)
        val map = show()
        val close = followFraming(TravelMode.WALK, isHeadingUp = false).zoom
        awaitCamera(map) { it.zoom > close - .01 }
        awaitInput()

        composeRule.onNodeWithTag(MAP).performTouchInput {
            down(0, Offset(width * .4f, height * .3f))
            down(1, Offset(width * .6f, height * .3f))
            up(0)
            up(1)
        }
        composeRule.waitUntil(5_000) { moves > 0 }
        awaitCamera(map) { it.zoom < close - .99 }
        val left = composeRule.runOnIdle { map.cameraPosition }
        composeRule.runOnIdle { guidance = guidance?.copy(location = palace.coordinate) }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.runOnIdle { assertTrue("The user walks on alone", map.cameraPosition.showsTheSameAs(left)) }
    }

    /** The camera can be positioned while the first texture is still disabled behind the loading view.
     * Touches beginning then must not be passed through to a view that becomes ready mid-gesture. */
    private fun awaitInput() {
        val opening = composeRule.runOnIdle { nativeView() }
        composeRule.waitUntil(10_000) {
            composeRule.runOnIdle {
                assertSame("The opening map must stay attached", opening, nativeView())
                val parent = opening.parent as android.view.ViewGroup
                opening.isShown && opening.isEnabled && parent.getChildAt(parent.childCount - 1) === opening
            }
        }
    }

    /** Pulls the map to the left and lets go of it where it is. */
    private fun drag(map: MapLibreMap) {
        awaitInput()
        val before = composeRule.runOnIdle { map.cameraPosition }
        val (corner, size) = composeRule.runOnIdle {
            val view = nativeView()
            val onScreen = IntArray(2).also(view::getLocationOnScreen)
            Offset(onScreen[0].toFloat(), onScreen[1].toFloat()) to Offset(view.width.toFloat(), view.height.toFloat())
        }
        val start = corner + Offset(size.x * .8f, size.y * .3f)
        NativeTouch.drag(start, start - Offset(size.x * .6f, 0f))
        // Native touch delivery finishes before the worker's coverage check and the new camera.
        // Prove the map itself moved before checking the button, a card change or restoration.
        awaitCamera(map) { !it.showsTheSameAs(before) }
        awaitRest(map)
    }

    /** A position without a direction, so that the sensors of the device have no part in it. */
    private fun guiding(view: GuidanceView) = MapGuidance(
        location = station.coordinate,
        framing = followFraming(TravelMode.WALK, isHeadingUp = false),
        isApproximate = true,
        view = view,
    )

    private fun show(navigation: Boolean = false): MapLibreMap {
        page.setContent {
            val window = LocalView.current.rootView
            SideEffect { root = window }
            CompositionLocalProvider(LocalLifecycleOwner provides (newLife ?: LocalLifecycleOwner.current)) {
                // As the card does, which stands below the map or beside it.
                AnitabiTheme {
                    val theme = routeColors()
                    SideEffect { colors = theme }
                    if (navigation) NavigationWithMap()
                    else if (isOnItsSide) Row { Map() } else Column { Map() }
                }
            }
        }
        return awaitMap()
    }

    @Composable
    private fun NavigationWithMap() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val app = remember { AppContainer(context, { TerritoryRegion.OTHER }, { "sample" }, SyntheticDiscoveryFixture,
            MemoryDiscoveryCache(SyntheticDiscoveryFixture.snapshot())) }
        val pages: BookPages = viewModel()
        val discovery: DiscoveryViewModel = viewModel {
            DiscoveryViewModel(app.discoveryRepository, app.discoveryPreferences, app.locationProvider, SavedStateHandle())
        }
        val search: SearchViewModel = viewModel { SearchViewModel(app.bangumiApi, app.pilgrimageRepository) }
        val scope = rememberCoroutineScope()
        val book = remember { Book(app, pages, scope, discovery, search, { false }, {}, {}) }
        val plan = remember {
            val leg = TourLeg(from = station.coordinate, to = palace.coordinate, mode = TravelMode.WALK,
                geometry = listOf(station.coordinate, palace.coordinate), steps = emptyList(), distanceMeters = 500.0,
                durationSeconds = 450.0, source = "Fixture", destinationPointId = palace.id)
            TourPlan("picture-test", Anime(901, "示例"), places, places, listOf(leg), TravelMode.WALK,
                RouteObjective.FASTEST, EndPolicy.OPEN, 450.0, emptyList())
        }
        val state = NavigationRuntimeState(plan, NavigationProgress(plan.id, state = NavigationState.NAVIGATING),
            currentLocation = station.coordinate, isRunning = true)
        CompositionLocalProvider(LocalBook provides book) {
            NavigationScreen(plan, state, NavigationActions()) { _, _, map -> Map { map.selectedStops = it } }
        }
    }

    @Composable
    private fun Map(select: ((List<String>) -> Unit)? = null) = RouteMap(
        if (guidance != null) RouteMapContent(places) else stopsMapContent(places),
        Modifier.fillMaxSize().testTag(MAP),
        PaddingValues(top = banner, bottom = card),
        guidance,
        onMovedByUser = {
            moves++
            guidance = guidance?.copy(view = GuidanceView.FREE)
        },
        onTouch = touches::add,
        onStopTap = select,
        keepAboveCard = day,
    )

    private fun awaitMap(): MapLibreMap {
        var ready: MapLibreMap? = null
        // The first render waits for key storage and the offline library off the UI thread.
        composeRule.waitUntil(10_000) {
            composeRule.runOnIdle { NativeMap.attached(root).isNotEmpty() }
        }
        composeRule.runOnIdle {
            (nativeView() as MapView).getMapAsync { map ->
                map.addOnCameraMoveListener { zooms += map.cameraPosition.zoom }
                ready = map
            }
        }
        composeRule.waitUntil(30_000) { ready != null }
        return checkNotNull(ready)
    }

    private fun nativeView(): View = NativeMap.attached(root).single()

    private fun awaitCamera(map: MapLibreMap, isThere: (CameraPosition) -> Boolean) =
        composeRule.waitUntil(15_000) { composeRule.runOnIdle { isThere(map.cameraPosition) } }

    /** Where the camera has come to rest: the places are in sight some time before that. */
    private fun awaitRest(map: MapLibreMap): CameraPosition {
        var last = composeRule.runOnIdle { map.cameraPosition }
        var looks = 0
        composeRule.waitUntil(15_000) {
            val now = composeRule.runOnIdle { map.cameraPosition }
            looks = if (now.showsTheSameAs(last)) looks + 1 else 0
            last = now
            looks > LOOKS_AT_REST
        }
        return last
    }

    /** Waits until all places stand in what the card leaves of the map, and the map is close to them. */
    private fun awaitInSight(map: MapLibreMap) = awaitCamera(map) { camera ->
        val view = nativeView()
        val density = view.resources.displayMetrics.density
        fun px(length: Dp) = length.value * density
        camera.zoom > CITY_ZOOM && places.all { place ->
            val at = map.projection.toScreenLocation(LatLng(place.coordinate.latitude, place.coordinate.longitude))
            at.x in px(EDGE)..view.width - px(EDGE) && at.y in px(EDGE)..view.height - px(card + EDGE)
        }
    }

    private fun CameraPosition.showsTheSameAs(other: CameraPosition): Boolean =
        abs(zoom - other.zoom) < .01 && checkNotNull(target).distanceTo(checkNotNull(other.target)) < 1

    private companion object {
        const val MAP = "route-map"
        const val WORLD_ZOOM = 4.0
        const val CITY_ZOOM = 10.0
        const val LOOKS_AT_REST = 10
        val CARD = 280.dp
        val LOWER_CARD = 120.dp

        /** Less than the room a frame keeps, but a marker is still whole there. */
        val EDGE = 24.dp
        val station = PilgrimagePoint("station", "东京站", GeoPoint(35.6812, 139.7671))
        val palace = PilgrimagePoint("palace", "皇居", GeoPoint(35.6852, 139.7528))
    }
}
