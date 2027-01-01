package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.map.LocalRouteMapHost
import cn.anitabi.navigator.ui.map.RouteMapHost
import cn.anitabi.navigator.ui.setContentIn
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What floats on the map under guidance, without the card and the map it floats on. */
class NavigationOverlayTest {
    @get:Rule val composeRule = createComposeRule()

    private val map = GuidanceMapState(GuidanceView.FOLLOW)
    private var state by mutableStateOf(onTheWay())
    private var insets by mutableStateOf(SheetInsets(liveBottom = 0.dp, settledBottom = 0.dp, start = 0.dp, expanded = false))
    private val buttons = listOf(TestTags.NAVIGATION_ORIENTATION, TestTags.NAVIGATION_VOICE, TestTags.NAVIGATION_OVERVIEW)

    /** The heights the map was told to keep clear for the banner. */
    private val told = mutableListOf<Dp>()

    @Test
    fun routeHostReceivesTheMeasuredRecenterObstacleOnlyWhileItIsShown() {
        val trip = plan()
        val gap = SheetInsets(liveBottom = 238.dp, settledBottom = 238.dp, start = 0.dp, expanded = false)
        var obstacles = emptyList<ScreenRect>()
        val host = RouteMapHost { page, modifier ->
            SideEffect { obstacles = page.creditObstacles }
            Box(modifier)
            null
        }
        map.movedByUser()
        composeRule.setContentIn(380.dp, 760.dp, 1.2f) {
            Box(Modifier.fillMaxSize().testTag(WINDOW)) {
                CompositionLocalProvider(LocalRouteMapHost provides host) {
                    NavigationBackground(trip, state, NavigationKind.ROAD, guidanceMapPadding(gap, 0.dp), map, false)
                }
                NavigationOverlay(trip, state, NavigationKind.ROAD, map, GuidanceSettings(), gap, false) {}
            }
        }
        val origin = composeRule.onNodeWithTag(WINDOW).fetchSemanticsNode().boundsInRoot.topLeft
        val button = composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertIsDisplayed()
        val center = button.fetchSemanticsNode().boundsInRoot.center - origin
        val point = ScreenPoint(center.x, center.y)
        composeRule.runOnIdle { assertTrue(obstacles.any { it.contains(point) }) }
        button.performClick()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(GuidanceView.FOLLOW, map.view)
            assertTrue(obstacles.none { it.contains(point) })
        }
    }

    @Test
    fun onItsSideNothingLiesUnderTheBarsOfThePhone() {
        // The card stands at the start, three buttons at the end and a thin bar at the bottom.
        val insets = SheetInsets(liveBottom = 24.dp, settledBottom = 24.dp, start = 380.dp, expanded = false, end = 48.dp)
        map.movedByUser()
        show(width = 780.dp, height = 360.dp, insets, wide = true)
        val window = bounds(WINDOW)
        (buttons + TestTags.NAVIGATION_RECENTER + TestTags.NAVIGATION_BANNER).forEach { tag ->
            val shown = bounds(tag)
            assertTrue("$tag at $shown lies under the panel", shown.left >= window.left + insets.start)
            assertTrue("$tag at $shown lies under the buttons of the phone", shown.right <= window.right - insets.end)
            assertTrue("$tag at $shown lies under the bar at the bottom", shown.bottom <= window.bottom - insets.liveBottom)
        }
    }

    @Test
    fun aCutoutBesideTheBottomCardStaysClearToo() {
        val insets = SheetInsets(liveBottom = 300.dp, settledBottom = 300.dp, start = 0.dp, expanded = false, end = 40.dp)
        show(width = 400.dp, height = 760.dp, insets, wide = false)
        val window = bounds(WINDOW)
        (buttons + TestTags.NAVIGATION_BANNER).forEach { tag ->
            val shown = bounds(tag)
            assertTrue("$tag at $shown", shown.right <= window.right - insets.end && shown.bottom <= window.bottom - insets.liveBottom)
        }
    }

    @Test
    fun inTheUpperHalfOfTheScreenNothingLiesOnAnotherThing() {
        map.movedByUser()
        show(411.dp, 400.dp, SheetInsets(liveBottom = 150.dp, settledBottom = 150.dp, start = 0.dp, expanded = false), wide = false)
        assertNothingOverlaps()
    }

    @Test
    fun onItsSideWithLargeTextNothingLiesOnAnotherThing() {
        map.movedByUser()
        state = onTheWay(LONG_TURN)
        val insets = SheetInsets(liveBottom = 24.dp, settledBottom = 24.dp, start = 380.dp, expanded = false)
        show(760.dp, 360.dp, insets, wide = true, fontScale = 1.3f)
        assertNothingOverlaps()
    }

    @Test
    fun withTheLargestTextTheWayBackToTheUserIsARoundButtonThatCanBeTapped() {
        // The turn takes all the height there is, and the words of the button would take two lines.
        map.showOverview()
        state = onTheWay(LONG_TURN)
        val insets = SheetInsets(liveBottom = 24.dp, settledBottom = 24.dp, start = 380.dp, expanded = false)
        show(760.dp, 360.dp, insets, wide = true, fontScale = 2f)
        composeRule.onNodeWithText(GuidanceCopy.RECENTER).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(GuidanceCopy.RECENTER).assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        composeRule.runOnIdle { assertEquals(GuidanceView.FOLLOW, map.view) }
    }

    @Test
    fun theButtonsDoNotChangePlacesAtEveryTurn() {
        // High enough for all of them under a short banner, but not under a tall one.
        state = onTheWay(LONG_TURN)
        show(411.dp, 440.dp, SheetInsets(liveBottom = 150.dp, settledBottom = 150.dp, start = 0.dp, expanded = false), wide = false)
        val under = buttons.map(::bounds)
        val tall = bounds(TestTags.NAVIGATION_BANNER)
        state = onTheWay(then = null)
        composeRule.waitForIdle()
        assertTrue("The banner has to be lower now", bounds(TestTags.NAVIGATION_BANNER).bottom < tall.bottom)
        assertEquals(under, buttons.map(::bounds))
    }

    @Test
    fun theButtonsRideOnAMovingCardWithoutChangingPlaces() {
        // Under this banner there is room for all of them above the card at rest, but not further up.
        show(411.dp, 480.dp, SheetInsets(liveBottom = 150.dp, settledBottom = 150.dp, start = 0.dp, expanded = false), wide = false)
        val atRest = buttons.map(::bounds)
        insets = insets.copy(liveBottom = 210.dp)
        composeRule.waitForIdle()
        assertEquals(atRest.map { DpRect(it.left, it.top - 60.dp, it.right, it.bottom - 60.dp) }, buttons.map(::bounds))
    }

    @Test
    fun theBannerLeavesWhileTheCardIsFullyOpenAndTheMapBehindItDoesNotMove() {
        val half = SheetInsets(liveBottom = 300.dp, settledBottom = 300.dp, start = 0.dp, expanded = false)
        val full = SheetInsets(liveBottom = 700.dp, settledBottom = 700.dp, start = 0.dp, expanded = true)
        show(411.dp, 760.dp, half, wide = false)
        val low = bounds(TestTags.NAVIGATION_BANNER)
        composeRule.runOnIdle { told.clear() }

        insets = full
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertDoesNotExist()
        state = onTheWay(LONG_TURN)
        composeRule.runOnIdle { assertEquals(emptyList<Dp>(), told) }

        insets = half
        assertTrue("It says what is to be done now", bounds(TestTags.NAVIGATION_BANNER).bottom > low.bottom)
        composeRule.runOnIdle { assertTrue("$told", told.isNotEmpty() && told.none { it == 0.dp }) }
    }

    @Test
    fun aBannerThatEndsBehindTheCardGivesItsRoomBackOnceTheCardComesDown() {
        val half = SheetInsets(liveBottom = 300.dp, settledBottom = 300.dp, start = 0.dp, expanded = false)
        show(411.dp, 760.dp, half.copy(expanded = true), wide = false)
        state = onTheWay().copy(progress = NavigationProgress("synthetic-overlay", state = NavigationState.DWELLING))
        composeRule.runOnIdle { assertEquals(emptyList<Dp>(), told) }
        insets = half
        composeRule.runOnIdle { assertEquals(listOf(0.dp), told) }
    }

    @Test
    fun besideTheSidePanelTheBannerStays() {
        val insets = SheetInsets(liveBottom = 24.dp, settledBottom = 24.dp, start = 380.dp, expanded = true)
        show(width = 780.dp, height = 360.dp, insets, wide = true)
        bounds(TestTags.NAVIGATION_BANNER)
    }

    @Test
    fun turningThePhoneDoesNotTakeTheMapBackToTheUser() {
        val page = StateRestorationTester(composeRule)
        // Read whenever the page is made, and a phone that is turned makes it anew.
        var isOnItsSide = false
        lateinit var shown: GuidanceMapState
        page.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                AnitabiTheme {
                    val window = if (isOnItsSide) DpSize(800.dp, 360.dp) else DpSize(411.dp, 800.dp)
                    Box(Modifier.requiredSize(window).consumeWindowInsets(WindowInsets.safeDrawing)) {
                        NavigationScreen(plan(), state, NavigationActions()) { _, _, map -> shown = map }
                    }
                }
            }
        }
        composeRule.runOnIdle { shown.movedByUser() }
        isOnItsSide = true
        page.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle { assertEquals(GuidanceView.FREE, shown.view) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).performClick()
        composeRule.runOnIdle { assertEquals(GuidanceView.FOLLOW, shown.view) }
    }

    @Test
    fun everyTapOnTheWholeWayAsksForIt() {
        show(400.dp, 760.dp, SheetInsets(liveBottom = 300.dp, settledBottom = 300.dp, start = 0.dp, expanded = false), wide = false)
        repeat(2) { composeRule.onNodeWithTag(TestTags.NAVIGATION_OVERVIEW).performClick() }
        composeRule.runOnIdle {
            assertEquals(GuidanceView.OVERVIEW, map.view)
            assertEquals(2, map.overviewRequest)
        }
    }

    private fun bounds(tag: String): DpRect = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()

    private fun assertNothingOverlaps() {
        // The banner's words lie inside its plate, which reaches this much further down.
        val plate = bounds(TestTags.NAVIGATION_BANNER).let { DpRect(it.left - 16.dp, it.top - 12.dp, it.right + 16.dp, it.bottom + 12.dp) }
        val shown = listOf(TestTags.NAVIGATION_BANNER to plate) + (buttons + TestTags.NAVIGATION_RECENTER).map { it to bounds(it) }
        shown.forEachIndexed { index, (tag, one) ->
            shown.drop(index + 1).forEach { (otherTag, other) ->
                val apart = one.right <= other.left || other.right <= one.left || one.bottom <= other.top || other.bottom <= one.top
                assertTrue("$tag at $one lies on $otherTag at $other", apart)
            }
        }
    }

    private fun show(width: Dp, height: Dp, insets: SheetInsets, wide: Boolean, fontScale: Float = 1f) {
        this.insets = insets
        composeRule.setContentIn(width, height, fontScale) {
            Box(Modifier.fillMaxSize().testTag(WINDOW)) {
                NavigationOverlay(plan(), state, NavigationKind.ROAD, map, GuidanceSettings(), this@NavigationOverlayTest.insets, wide) {
                    told += it
                }
            }
        }
    }

    private companion object {
        const val WINDOW = "window"
        const val TURN = "左转，进入合成路"
        const val LONG_TURN = "在合成一丁目路口左转，进入合成大道北段，再走到合成站前"
        val start = GeoPoint(35.0, 139.0)
        val place = PilgrimagePoint("a", "《合成作品》· 合成站一", GeoPoint(35.006, 139.0))

        fun onTheWay(turn: String = TURN, then: TurnKind? = TurnKind.RIGHT) = NavigationRuntimeState(
            plan = plan(),
            progress = NavigationProgress("synthetic-overlay", state = NavigationState.NAVIGATING),
            currentLocation = start,
            remainingDistanceMeters = 650.0,
            instruction = turn,
            isRunning = true,
            guidance = Guidance(TurnKind.LEFT, turn, 120.0, then = then, isInstructionAhead = true),
        )

        fun plan() = TourPlan(
            id = "synthetic-overlay", anime = Anime(1L, "Synthetic"), selectedPoints = listOf(place), orderedPoints = listOf(place),
            legs = listOf(
                TourLeg(
                    from = start, to = place.coordinate, mode = TravelMode.WALK, geometry = listOf(start, place.coordinate),
                    steps = emptyList(), distanceMeters = 650.0, durationSeconds = 540.0, source = "Synthetic presentation fixture",
                    destinationPointId = place.id,
                ),
            ),
            mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 540.0, attribution = emptyList(),
        )
    }
}
