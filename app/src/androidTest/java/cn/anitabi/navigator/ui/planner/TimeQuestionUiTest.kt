package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.setContentIn
import java.time.LocalDate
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

    private fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
