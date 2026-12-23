package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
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
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.setContentIn
import cn.anitabi.navigator.ui.sheet.SheetInsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What floats on the map under guidance, without the card and the map it floats on. */
class NavigationOverlayTest {
    @get:Rule val composeRule = createComposeRule()

    private val map = GuidanceMapState(GuidanceView.FOLLOW)
    private val buttons = listOf(TestTags.NAVIGATION_ORIENTATION, TestTags.NAVIGATION_VOICE, TestTags.NAVIGATION_OVERVIEW)

    @Test
    fun onItsSideNothingLiesUnderTheBarsOfThePhone() {
        // The card stands at the start, three buttons at the end and a thin bar at the bottom.
        val insets = SheetInsets(liveBottom = 24.dp, settledBottom = 24.dp, start = 380.dp, expanded = false, end = 48.dp)
        map.view = GuidanceView.FREE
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
    fun everyTapOnTheWholeWayAsksForIt() {
        show(400.dp, 760.dp, SheetInsets(liveBottom = 300.dp, settledBottom = 300.dp, start = 0.dp, expanded = false), wide = false)
        repeat(2) { composeRule.onNodeWithTag(TestTags.NAVIGATION_OVERVIEW).performClick() }
        composeRule.runOnIdle {
            assertEquals(GuidanceView.OVERVIEW, map.view)
            assertEquals(2, map.overviewRequest)
        }
    }

    private fun bounds(tag: String): DpRect = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()

    private fun show(width: Dp, height: Dp, insets: SheetInsets, wide: Boolean) = composeRule.setContentIn(width, height) {
        Box(Modifier.fillMaxSize().testTag(WINDOW)) {
            NavigationOverlay(plan(), onTheWay(), NavigationKind.ROAD, map, GuidanceSettings(), insets, wide) {}
        }
    }

    private companion object {
        const val WINDOW = "window"
        val start = GeoPoint(35.0, 139.0)
        val place = PilgrimagePoint("a", "《合成作品》· 合成站一", GeoPoint(35.006, 139.0))

        fun onTheWay() = NavigationRuntimeState(
            plan = plan(),
            progress = NavigationProgress("synthetic-overlay", state = NavigationState.NAVIGATING),
            currentLocation = start,
            remainingDistanceMeters = 650.0,
            instruction = "左转，进入合成路",
            isRunning = true,
            guidance = Guidance(TurnKind.LEFT, "左转，进入合成路", 120.0, then = TurnKind.RIGHT, isInstructionAhead = true),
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
