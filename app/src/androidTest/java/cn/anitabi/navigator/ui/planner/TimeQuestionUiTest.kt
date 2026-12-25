package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.setContentIn
import cn.anitabi.navigator.ui.tapOnScreen
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The day and the time of a ride, also in a window as low as that of a phone lying on its side. */
@OptIn(ExperimentalMaterial3Api::class)
class TimeQuestionUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun theLastDayOfAMonthIsScrolledToInALowWindow() {
        lateinit var calendar: DatePickerState
        composeRule.setContentIn(width = 360.dp, height = 240.dp) {
            calendar = rememberDatePickerState(initialSelectedDateMillis = LocalDate.of(2027, 3, 1).utcMillis())
            DayCalendar(calendar)
        }

        repeat(3) { composeRule.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() } }
        // Neither month beside this one has a day of that number.
        composeRule.onNode(hasText("31", substring = true) and hasClickAction()).assertIsDisplayed().performClick()

        composeRule.runOnIdle { assertEquals(LocalDate.of(2027, 3, 31).utcMillis(), calendar.selectedDateMillis) }
    }

    @Test
    fun theTimeIsTypedWhereTheDialWouldBeCut() {
        var height by mutableStateOf(220.dp)
        composeRule.setContentIn(width = 472.dp, height = 480.dp) {
            Box(Modifier.height(height).clipToBounds()) { ClockFace(rememberTimePickerState(9, 30, is24Hour = false)) }
        }
        composeRule.onAllNodes(hasSetTextAction()).assertCountEquals(2)

        height = 372.dp
        composeRule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val lowestHour = composeRule.onNode(hasContentDescription("6", substring = true) and hasClickAction())
            .assertIsDisplayed().fetchSemanticsNode()
        assertEquals("The dial is cut", lowestHour.size.height.toFloat(), lowestHour.boundsInRoot.height, 1f)
    }

    /** Turning the phone makes the page anew, and the card stands beside the map then. */
    @Test
    fun theQuestionAndTheDayChosenInItOutliveATurnOfThePhone() {
        val inThreeDays = LocalDate.now(ZoneOffset.UTC).plusDays(3)
        val answers = mutableListOf<LocalDate>()
        val page = StateRestorationTester(composeRule)
        var isUpright by mutableStateOf(true)
        page.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                AnitabiTheme {
                    val window = if (isUpright) Modifier.requiredSize(360.dp, 760.dp) else Modifier.requiredSize(760.dp, 360.dp)
                    // The bars of the test device are no part of this window.
                    Box(window.consumeWindowInsets(WindowInsets.safeDrawing)) {
                        PlannerScreen(departingOn(inThreeDays), PlannerActions(onTransitScheduleChange = { _, day, _ -> answers += day }))
                    }
                }
            }
        }
        fun turn() {
            isUpright = !isUpright
            composeRule.waitForIdle()
            page.emulateSavedInstanceStateRestore()
            composeRule.letButtonsSettle()
        }
        composeRule.onNodeWithText(PlannerCopy.TIME).performScrollTo().performClick()
        composeRule.onNodeWithText(PlannerCopy.DEPART_AT).performClick()

        turn()
        composeRule.onNodeWithText(PlannerCopy.NEXT).assertIsDisplayed().performClick()
        turn()
        composeRule.onNodeWithText(PlannerCopy.CONFIRM).assertIsDisplayed().performClick()

        composeRule.runOnIdle { assertEquals(listOf(inThreeDays), answers) }
        composeRule.onNodeWithText(PlannerCopy.CONFIRM).assertDoesNotExist()
        composeRule.onNodeWithText(PlannerCopy.GENERATE).assertIsDisplayed()
    }

    @Test
    fun aTapBesideTheQuestionThrowsNothingAwayThatWasSet() {
        val inThreeDays = LocalDate.now(ZoneOffset.UTC).plusDays(3)
        val events = mutableListOf<String>()
        composeRule.setContent {
            AnitabiTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) { Box(Modifier.align(Alignment.TopCenter).size(16.dp).testTag(BESIDE)) }
                TimeQuestion(
                    departingOn(inThreeDays), TransitTimeMode.DEPART_AT,
                    onDismiss = { events += "closed" }, onAnswer = { day, time -> events += "$day $time" },
                )
            }
        }

        listOf(PlannerCopy.NEXT, PlannerCopy.CONFIRM).forEach { onward ->
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(BESIDE).tapOnScreen()
            composeRule.onNodeWithText(onward).assertIsDisplayed().performClick()
        }
        composeRule.runOnIdle { assertEquals(listOf("$inThreeDays ${LocalTime.NOON}"), events) }
    }

    private fun departingOn(day: LocalDate) = PlannerUiState(
        anime = Anime(7, "Synthetic work"),
        selectedPoints = List(2) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) },
        mode = TravelMode.TRANSIT,
        transitTimeMode = TransitTimeMode.DEPART_AT,
        transitDate = day,
        transitTime = LocalTime.NOON,
    )

    private fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private companion object {
        const val BESIDE = "beside the question"
    }
}
