package cn.anitabi.navigator.ui.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.KeyCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.textLayout
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The shared parts at the normal and at twice the text size, as wide as a card is on a narrow phone. */
class LargeTextInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var textSize by mutableFloatStateOf(NORMAL)

    @Test
    fun twoButtonsShareALineOnlyWhileTheirWordsFitOnIt() {
        show {
            ButtonRow {
                OutlineButton(SavedTripCopy.REPLAN, {})
                InkButton(SavedTripCopy.CONTINUE, {})
            }
        }
        assertEquals(control(SavedTripCopy.REPLAN).top, control(SavedTripCopy.CONTINUE).top, 1f)
        assertEquals(control(SavedTripCopy.REPLAN).width, control(SavedTripCopy.CONTINUE).width, 1f)

        textSize = LARGE
        val (first, second) = control(SavedTripCopy.REPLAN) to control(SavedTripCopy.CONTINUE)
        assertTrue("$first $second", first.bottom < second.top)
        assertEquals(CARD, first.width, 1f)
        assertEquals(CARD, second.width, 1f)
        assertEquals(1, linesOf(SavedTripCopy.REPLAN))
    }

    @Test
    fun aLongButtonTakesRoomFromAShortOneInsteadOfBeingCut() {
        val open = ExternalMapCopy.openIn(ExternalMapApp.GOOGLE_MAPS)
        show {
            ButtonRow {
                InkButton(open, {})
                OutlineButton(NavigationCopy.ARRIVED, {}, icon = Icons.Rounded.Flag)
            }
        }
        assertEquals(control(open).top, control(NavigationCopy.ARRIVED).top, 1f)
        assertTrue(control(open).width > control(NavigationCopy.ARRIVED).width)
        listOf(open, NavigationCopy.ARRIVED).forEach { assertEquals(1, linesOf(it)) }
    }

    @Test
    fun aValueWithoutRoomBesideItsLabelStandsBelowIt() {
        show { RowGroup { SettingRow(KeyCopy.TITLE, {}, value = KeyCopy.OWN_SERVER) } }
        assertEquals(words(KeyCopy.TITLE).center.y, words(KeyCopy.OWN_SERVER).center.y, 1f)

        textSize = LARGE
        assertTrue(words(KeyCopy.TITLE).bottom <= words(KeyCopy.OWN_SERVER).top)
        listOf(KeyCopy.TITLE, KeyCopy.OWN_SERVER).forEach { assertEquals(1, linesOf(it)) }
    }

    @Test
    fun aLongActionLeavesTheNoteTheWholeWidth() {
        show { NoticeAction(NOTE, SettingsCopy.OPEN_SYSTEM_SETTINGS, {}) }
        assertTrue(control(SettingsCopy.OPEN_SYSTEM_SETTINGS).left >= words(NOTE).right)

        textSize = LARGE
        assertTrue(control(SettingsCopy.OPEN_SYSTEM_SETTINGS).top >= words(NOTE).bottom)
        linesOf(NOTE)
    }

    @Test
    fun theNameOfAWorkIsNotSqueezedByWhatCanBeDoneWithIt() {
        show {
            SheetHeader(
                WORK,
                closeLabel = CommonCopy.CLOSE,
                onClose = {},
                color = Color.Red,
                actions = { TextAction(SettingsCopy.UPDATE_PLACES, {}) },
            )
        }
        val cross = composeRule.onNodeWithTag(TestTags.SHEET_CLOSE)
        assertEquals(control(SettingsCopy.UPDATE_PLACES).center.y, cross.fetchSemanticsNode().boundsInRoot.center.y, 1f)

        textSize = LARGE
        linesOf(WORK)
        assertTrue(control(SettingsCopy.UPDATE_PLACES).top >= words(WORK).bottom)
        val size = cross.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("$size", size.width >= TOUCH && size.height >= TOUCH && size.bottom <= control(SettingsCopy.UPDATE_PLACES).top)
    }

    @Test
    fun everyChoiceIsWholeAndCanBePressed() {
        val options = listOf("推荐路线", "少走路", "少换乘")
        var chosen = 0
        show(LARGE) { Segmented(options, chosen, { chosen = it }) }

        options.forEachIndexed { index, option ->
            linesOf(option)
            val touch = composeRule.onNodeWithText(option).fetchSemanticsNode().touchBoundsInRoot
            assertTrue("$option $touch", touch.height >= TOUCH && touch.width >= TOUCH)
            composeRule.onNodeWithText(option).performClick()
            composeRule.runOnIdle { assertEquals(index, chosen) }
        }
    }

    @Test
    fun theNumberOfAStopIsWholeAlsoWithThreeDigits() {
        show { Column { listOf(8, 88, 108).forEach { TimelineRow(it, StopMark.AHEAD, first = false, last = false) {} } } }
        listOf(NORMAL, BIGGER, LARGE).forEach { size ->
            textSize = size
            listOf("8", "88", "108").forEach { number ->
                // A text that may be as wide as it likes always says of itself that it did overflow.
                val layout = composeRule.onNodeWithText(number).textLayout()
                assertTrue("Cut: $number at $size", layout.multiParagraph.maxIntrinsicWidth <= layout.size.width)
            }
        }
    }

    @Test
    fun thePicturesOfTwoChoicesDoNotTouch() {
        show {
            Column {
                listOf(WORK, NOTE).forEach { name ->
                    ChoiceRow(name, selected = false, onClick = {}, leading = { Box(Modifier.size(Size.thumb).testTag(name)) })
                }
            }
        }
        val (upper, lower) = listOf(WORK, NOTE).map { picture ->
            composeRule.onNodeWithTag(picture, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        }
        assertTrue("$upper $lower", lower.top - upper.bottom >= Space.s.value)
    }

    @Test
    fun aLongDialogScrollsBetweenItsTitleAndItsAnswers() {
        showDialog { Column { repeat(LINES) { Text(line(it)) } } }

        composeRule.onNodeWithText(line(LINES - 1)).assertIsNotDisplayed()
        composeRule.onNodeWithText(line(LINES - 1)).performScrollTo().assertIsDisplayed()
        listOf(WORK, CommonCopy.CLOSE).forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
    }

    /** Some lists brought their own scrolling before the dialog had any. */
    @Test
    fun aDialogBearsContentThatScrollsByItself() {
        showDialog { Column(Modifier.verticalScroll(rememberScrollState())) { repeat(LINES) { Text(line(it)) } } }

        composeRule.onNodeWithText(line(0)).assertIsDisplayed().performTouchInput { swipeUp(startY = 0f, endY = -400f) }
        composeRule.onNodeWithText(line(0)).assertIsNotDisplayed()
        composeRule.onNodeWithText(CommonCopy.CLOSE).assertIsDisplayed()
    }

    private fun show(size: Float = NORMAL, content: @Composable () -> Unit) {
        textSize = size
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, textSize)) {
                AnitabiTheme { Box(Modifier.requiredWidth(CARD.dp)) { content() } }
            }
        }
    }

    private fun showDialog(text: @Composable () -> Unit) = composeRule.setContent {
        AnitabiTheme {
            InkDialog({}, confirmButton = { DialogAction(CommonCopy.CLOSE, {}) }, title = { Text(WORK) }, text = text)
        }
    }

    /** Where the button, or whatever else is pressed as one, with these words is. */
    private fun control(text: String) = composeRule.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun words(text: String) =
        composeRule.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    /** How many lines these words take. Fails when any of them is missing. */
    private fun linesOf(text: String): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse("Cut: $text", layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized))
        return layout.lineCount
    }

    private fun line(index: Int) = "第 ${index + 1} 行"

    private companion object {
        const val NORMAL = 1f
        const val BIGGER = 1.3f
        const val LARGE = 2f
        /** A phone 360 dp wide without the margins of the card. */
        const val CARD = 320f
        const val TOUCH = 48f
        const val LINES = 100
        const val WORK = "虚构作品的完整名字"
        const val NOTE = "没有网络，先看已经存在手机上的地点"
    }
}
