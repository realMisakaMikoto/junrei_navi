package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import cn.anitabi.navigator.ui.copy.CommonCopy
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.RideProgress
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.captureFrontendReview
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Replay a synthetic 805 journey through the real phone sheet, including the last 15 m walk. */
@RunWith(AndroidJUnit4::class)
class TransitProgressInstrumentedTest {
    @get:Rule val ui = createComposeRule()
    private val start = GeoPoint(31.2310, 121.4900)
    private val board = GeoPoint(31.2320, 121.4900)
    private val through = GeoPoint(31.2290, 121.4940)
    private val leave = GeoPoint(31.2260, 121.4980)
    private val end = PilgrimagePoint("91::a", "中山东二路新开河路", GeoPoint(31.2261, 121.4980))
    private val ride = TransitLegDetails(
        "BUS", line = "805路", direction = "新北门", departureStop = "河南中路延安东路",
        arrivalStop = "中山东二路新开河路", lineColor = "#286CE2", stopCount = 2,
        intermediateStops = listOf(RideStop("新北门", coordinate = through)),
        firstDeparture = "07:30", lastDeparture = "19:00",
    )
    private val path = listOf(
        TourLeg(start, board, TravelMode.WALK, listOf(start, board), emptyList(), 99.0, 120.0, "TEST_ONLY"),
        TourLeg(board, leave, TravelMode.TRANSIT, listOf(board, through, leave), emptyList(), 1200.0, 420.0, "TEST_ONLY", transit = ride),
        TourLeg(leave, end.coordinate, TravelMode.WALK, listOf(leave, end.coordinate), emptyList(),
            15.0, 25.0, "TEST_ONLY", destinationPointId = end.id),
    )
    private val plan = TourPlan("test-805", Anime(91, "TEST_ONLY"), listOf(end), listOf(end), path,
        TravelMode.TRANSIT, RouteObjective.FASTEST, EndPolicy.OPEN, 565.0, emptyList(), initialStart = start)
    private fun reading(index: Int, bus: RideProgress? = null) = NavigationRuntimeState(
        plan = plan, isRunning = true, progress = NavigationProgress(plan.id, index, state = NavigationState.NAVIGATING),
        currentLocation = path[index].from, currentLocationAccuracyMeters = 5.0,
        remainingDistanceMeters = path.drop(index).sumOf { it.distanceMeters }, currentTargetDistanceMeters = path[index].distanceMeters,
        instruction = bus?.label ?: "步行到${if (index == 0) ride.departureStop else end.name}",
        rideProgress = bus, rideKey = bus?.let { "805" },
        boarding = if (bus?.onBoard == true) Boarding.ABOARD else Boarding.UNKNOWN,
        routePosition = RoutePosition(path[index].from, path[index].distanceMeters * .45,
            path[index].distanceMeters, 0.0, 0, 0f),
    )
    private var state by mutableStateOf(reading(0))
    private val aboard = RideProgress(1, 0, 2, true, .45f, lastName = ride.departureStop, nextName = "新北门")
    private val atStop = aboard.copy(stop = 1, fraction = 0f, lastName = "新北门", nextName = ride.arrivalStop)

    @Test fun onlyTheCurrentRideOrWalkOwnsOneCursor() {
        ui.setContent {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                NavigationScreen(plan, state, NavigationActions(onConfirmRide = { _, _ -> })) { _, _, _ ->
                    Box(Modifier.fillMaxSize().background(LocalAppColors.current.surfaceMuted))
                }
            }
        }
        ui.letButtonsSettle()
        ui.onRoot().captureFrontendReview("walk-medium")
        val handle = ui.onNodeWithTag(TestTags.SHEET_HANDLE)
        repeat(2) {
            if (handle.fetchSemanticsNode().config[SemanticsProperties.StateDescription] != CommonCopy.UNFOLDED) {
                handle.performClick()
                ui.waitForIdle()
            }
        }
        step("walk-to-bus", reading(0))
        step("waiting-for-bus", reading(1, aboard.copy(onBoard = false, fraction = 0f)))
        step("bus-first-section", reading(1, aboard))
        ui.onNodeWithText("下一站 新北门", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithContentDescription("已过河南中路延安东路，下一站新北门", substring = true,
            useUnmergedTree = true).assertExists()
        step("bus-at-xinbeimen", reading(1, atStop))
        ui.onNodeWithText("当前站 新北门", useUnmergedTree = true).assertIsDisplayed()
        step("bus-second-section", reading(1, atStop.copy(fraction = .5f)))
        step("bus-at-exit", reading(1, atStop.copy(stop = 2, lastName = ride.arrivalStop, nextName = null)))
        step("walk-to-spot", reading(2))
        ui.onNodeWithText("步行 15 米", substring = true, useUnmergedTree = true).assertExists()
    }

    private fun step(name: String, reading: NavigationRuntimeState) {
        ui.runOnIdle { state = reading }
        ui.waitForIdle()
        ui.onRoot().captureFrontendReview(name)
        val bus = reading.rideProgress != null
        ui.onAllNodesWithTag("walk-progress", useUnmergedTree = true).assertCountEquals(if (bus) 0 else 1)
        ui.onAllNodesWithTag("ride-progress", useUnmergedTree = true).assertCountEquals(if (bus) 1 else 0)
        ui.onNodeWithTag(if (bus) "ride-progress" else "walk-progress", useUnmergedTree = true).assertIsDisplayed()
    }
}
