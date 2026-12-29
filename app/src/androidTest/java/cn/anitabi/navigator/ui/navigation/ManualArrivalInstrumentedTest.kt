package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ManualArrivalInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val origin = GeoPoint(35.0, 139.0)
    private val point = PilgrimagePoint("901::p", "测试站", GeoPoint(35.005, 139.0))
    private val road = TourLeg(origin, point.coordinate, TravelMode.WALK, listOf(origin, point.coordinate),
        emptyList(), 660.0, 550.0, "TEST_ONLY", destinationPointId = point.id)
    private val plan = TourPlan("undo-test", Anime(901, "Synthetic"), listOf(point), listOf(point), listOf(road),
        TravelMode.WALK, RouteObjective.FASTEST, EndPolicy.OPEN, 550.0, emptyList(), initialStart = origin)

    @Test fun aDistantTapCanBeUndoneBeforeItAdvancesAnything() {
        val state = NavigationRuntimeState(plan, NavigationProgress(plan.id, state = NavigationState.NAVIGATING),
            currentTargetDistanceMeters = 660.0, isRunning = true)
        var confirmed = 0
        compose.setContent {
            AnitabiTheme {
                val tap = rememberManualArrival(plan, state) { confirmed++ }
                InkButton("我已到达", tap)
            }
        }
        compose.onNodeWithText("我已到达").performClick()
        compose.onNodeWithText("660 米", substring = true).assertIsDisplayed()
        compose.letButtonsSettle()
        compose.onNodeWithText("撤销").performClick()
        compose.onNodeWithText("确认到达").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, confirmed) }
        compose.onNodeWithText("我已到达").performClick()
        compose.letButtonsSettle()
        compose.onNodeWithText("确认到达").performClick()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }
}
