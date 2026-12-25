package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.navigation.ActiveTourEditUiState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.FutureStopsCopy
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The later stops of a trip that is under way, put into another order on the way. */
class FutureStopsEditorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var state by mutableStateOf(ActiveTourEditUiState())

    /** The stop that was passed lies under the finger by the second tap, and its button would take the first one back. */
    @Test
    fun twoTapsOnOneSpotBringTheLastStopToTheFront() {
        showEditor(count = 3)
        tapTwice(FutureStopsCopy.UP, number = 3)
        assertEquals(listOf(3, 1, 2), order())
        tapTwice(FutureStopsCopy.DOWN, number = 3)
        assertEquals(listOf(1, 2, 3), order())
    }

    @Test
    fun aStopFollowsTheFingerByItsHandle() {
        showEditor(count = 3)
        val step = row(1).fetchSemanticsNode().size.height.toFloat()
        row(1).performTouchInput {
            down(Offset(right - 20.dp.toPx(), centerY))
            pull(step * 1.4f)
            up()
        }
        assertEquals(listOf(2, 1, 3), order())
    }

    @Test
    fun aChosenEndStaysLastAndHasNothingToMoveItBy() {
        showEditor(count = 3, fixedEnd = 3)
        row(3).assertIsDisplayed()
        listOf(FutureStopsCopy.UP, FutureStopsCopy.DOWN, CommonCopy.REMOVE).forEach { composeRule.onNode(button(it, number = 3)).assertDoesNotExist() }
        row(1).performTouchInput {
            down(Offset(right - 20.dp.toPx(), centerY))
            pull(2_000f)
            up()
        }
        assertEquals(listOf(2, 1, 3), order())
    }

    /** What lies there after a stop was taken out is another one, and its button moves that one. */
    @Test
    fun aStopIsMovedByItsOwnButtonOnceAnotherWasTakenOut() {
        showEditor(count = 4)
        composeRule.onNode(button(FutureStopsCopy.DOWN, number = 1)).performClick()
        assertEquals(listOf(2, 1, 3, 4), order())
        composeRule.onNode(button(CommonCopy.REMOVE, number = 2)).performClick()
        composeRule.onNode(button(FutureStopsCopy.DOWN, number = 1)).performClick()
        assertEquals(listOf(3, 1, 4), order())
    }

    /** The next stop comes to lie where the first one was, and nothing says which one a second tap took out. */
    @Test
    fun twoTapsOnOneSpotTakeOutOneStop() {
        showEditor(count = 4)
        tapTwice(CommonCopy.REMOVE, number = 1)
        assertEquals(listOf(2, 3, 4), order())
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNode(button(CommonCopy.REMOVE, number = 2)).performClick()
        assertEquals(listOf(3, 4), order())
    }

    private fun showEditor(count: Int, fixedEnd: Int? = null) {
        state = ActiveTourEditUiState(
            isOpen = true,
            futurePoints = (1..count).map { PilgrimagePoint(id(it), name(it), GeoPoint(35.0 + it / 100.0, 135.0)) },
            fixedEndPointId = fixedEnd?.let(::id),
        )
        composeRule.setContent {
            AnitabiTheme {
                FutureStopsEditor(
                    state, onDismiss = {}, onAdd = {}, onSave = {},
                    onRemove = { gone -> state = state.copy(futurePoints = state.futurePoints.filter { it.id != gone }) },
                    onMove = { index, delta ->
                        val order = state.futurePoints.toMutableList().apply { add(index + delta, removeAt(index)) }
                        state = state.copy(futurePoints = order)
                    },
                )
            }
        }
        composeRule.letButtonsSettle()
    }

    /** Taps where the button of the stop lies now, whatever has come to lie there by the second tap. */
    private fun tapTwice(label: String, number: Int) {
        val dialog = composeRule.onNode(isDialog())
        val spot = composeRule.onNode(button(label, number)).fetchSemanticsNode().boundsInRoot.center -
            dialog.fetchSemanticsNode().boundsInRoot.topLeft
        repeat(2) {
            dialog.performTouchInput { click(spot) }
            composeRule.waitForIdle()
        }
    }

    private fun button(label: String, number: Int) = hasText(label) and hasAnyAncestor(hasText(name(number)))

    private fun row(number: Int) = composeRule.onNodeWithText(name(number))

    private fun id(number: Int) = "p$number"

    private fun name(number: Int) = "第${number}处"

    private fun order(): List<Int> = composeRule.runOnIdle { state.futurePoints.map { it.id.drop(1).toInt() } }

    private fun TouchInjectionScope.pull(distance: Float) {
        repeat(STEPS) { moveBy(Offset(0f, distance / STEPS)) }
    }

    private companion object {
        const val STEPS = 20
    }
}
