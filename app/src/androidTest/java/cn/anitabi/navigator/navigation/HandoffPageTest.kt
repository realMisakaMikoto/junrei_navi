package cn.anitabi.navigator.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What lies over the map app between a tap on the floating window and what comes of it. */
@RunWith(AndroidJUnit4::class)
class HandoffPageTest {
    @get:Rule
    val rule = createComposeRule()

    private var state by mutableStateOf<HandoffUiState>(HandoffUiState.Working)
    private val answers = mutableListOf<String>()

    @Before
    fun nothingElseIsOnScreen() {
        appPagesOnScreen.value = 0
    }

    @Test
    fun aQuickStepShowsNothingAndLeavesTheFloatingWindow() {
        rule.mainClock.autoAdvance = false
        show()
        rule.mainClock.advanceTimeBy(QUICK_MILLIS)

        rule.onNodeWithText(ExternalMapCopy.WORKING).assertDoesNotExist()
        assertEquals(0, appPagesOnScreen.value)

        state = HandoffUiState.Done(isTripOver = false)
        rule.mainClock.advanceTimeBy(LONG_MILLIS)
        rule.onNodeWithText(ExternalMapCopy.WORKING).assertDoesNotExist()
        assertEquals(0, appPagesOnScreen.value)
    }

    @Test
    fun aStepThatTakesItsTimeSaysSo() {
        rule.mainClock.autoAdvance = false
        show()
        rule.mainClock.advanceTimeBy(LONG_MILLIS)

        rule.onNodeWithText(ExternalMapCopy.WORKING).assertIsDisplayed()
        assertEquals(1, appPagesOnScreen.value)
    }

    @Test
    fun aQuestionIsNotCoveredByTheFloatingWindow() {
        state = HandoffUiState.AskAboutEnding
        show()

        rule.onNodeWithText(ExternalMapCopy.END_TITLE).assertIsDisplayed()
        assertEquals(1, appPagesOnScreen.value)

        rule.letButtonsSettle()
        rule.onNodeWithText(ExternalMapCopy.KEEP_GOING).performClick()
        assertEquals(listOf("close"), answers)

        state = HandoffUiState.Done(isTripOver = false)
        rule.waitForIdle()
        assertEquals(0, appPagesOnScreen.value)
    }

    private fun show() = rule.setContent {
        AnitabiTheme {
            HandoffPage(
                state = state,
                onConfirm = { answers += "confirm" },
                onRetry = { answers += "retry" },
                onOpenApp = { answers += "app" },
                onClose = { answers += "close" },
            )
        }
    }

    private companion object {
        const val QUICK_MILLIS = 200L
        const val LONG_MILLIS = 1_000L
    }
}
