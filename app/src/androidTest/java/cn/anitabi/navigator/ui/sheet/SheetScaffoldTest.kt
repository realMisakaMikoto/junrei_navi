package cn.anitabi.navigator.ui.sheet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The card on its own, with a header, a word that counts how often it was tapped, and a list. */
class SheetScaffoldTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var layer by mutableStateOf("home")
    private var header by mutableStateOf(160.dp)
    private var footer by mutableStateOf<Dp?>(null)
    private var detent by mutableStateOf(PanelDetent.COLLAPSED)

    /** The layer that a tap on the word opens. */
    private var leadsTo: String? = null

    /** The corner of a button that floats over the map and opens a layer half way. */
    private var button by mutableStateOf<Offset?>(null)

    /** All the map was told about the card, from the first frame on. */
    private val told = mutableListOf<SheetInsets>()

    @Test fun aNewSmallCardIsAsTallAsItsHeaderAtOnceAndTellsTheMapNoOtherHeight() {
        composeRule.mainClock.autoAdvance = false
        show()
        composeRule.mainClock.advanceTimeBy(A_FEW_FRAMES)
        val first = height(TestTags.SHEET)
        assertEquals(header.value, height(HEADER).value, 1f)

        composeRule.mainClock.advanceTimeBy(3_000)
        assertEquals("it does not grow afterwards", height(TestTags.SHEET).value, first.value, 1f)
        assertEquals(listOf(0f, first.value), told.map { it.settledBottom.value }.distinct().map { Math.round(it).toFloat() })
    }

    @Test fun aNewHalfOpenCardHasRoomForItsFooterAtOnceAndTellsTheMapNoOtherHeight() {
        composeRule.mainClock.autoAdvance = false
        detent = PanelDetent.HALF
        footer = TALL_FOOTER
        show()
        composeRule.mainClock.advanceTimeBy(A_FEW_FRAMES)
        val first = height(TestTags.SHEET)
        assertTrue("$first has to be more than half of the page", first > PAGE.height / 2)

        composeRule.mainClock.advanceTimeBy(3_000)
        assertEquals("it does not grow afterwards", height(TestTags.SHEET).value, first.value, 1f)
        assertEquals(listOf(0f, first.value), told.map { it.settledBottom.value }.distinct().map { Math.round(it).toFloat() })
    }

    @Test fun aHeaderThatGrowsIsMeasuredInFullWhileTheCardIsStillLower() {
        show()
        composeRule.waitForIdle()
        val before = height(TestTags.SHEET)
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { header += GROWTH }
        composeRule.mainClock.advanceTimeBy(A_FEW_FRAMES)
        assertTrue("the card has not got there yet", height(TestTags.SHEET) < before + GROWTH)
        assertEquals(header.value, height(HEADER).value, 1f)

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals((before + GROWTH).value, height(TestTags.SHEET).value, 1f)
    }

    @Test fun aLayerWhoseHeaderIsAsTallAsTheLastOneIsToldToTheMapAsWell() {
        show()
        composeRule.waitForIdle()
        val before = told.last()
        composeRule.runOnUiThread { layer = "work" }
        composeRule.waitForIdle()
        assertEquals(before.copy(settledKey = "work"), told.last())
    }

    @Test fun aLayerIsNeverToldToTheMapWithTheHeightOfTheOneBefore() {
        show()
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            layer = "work"
            header -= SHRINKAGE
        }
        composeRule.waitForIdle()
        val heights = told.filter { it.settledKey == "work" }.map { it.settledBottom.value }.distinct()
        assertEquals("$heights", 1, heights.size)
        assertEquals(height(TestTags.SHEET).value, heights.single(), 1f)
    }

    @Test fun whatTheCardRemembersStaysWhenTheWindowGrowsAndShrinksAgain() {
        var wide by mutableStateOf(false)
        useHalfOpenCard { composeRule.setContent { Page(wide) } }
        listOf(true, false).forEach {
            composeRule.runOnUiThread { wide = it }
            assertItIsAsItWasLeft()
        }
    }

    @Test fun whatTheCardRemembersStaysWhenThePhoneIsTurned() {
        // Not a state: only the page that is built anew is to know of it, as after a real turn.
        var wide = false
        val page = StateRestorationTester(composeRule)
        useHalfOpenCard { page.setContent { Page(wide) } }
        listOf(true, false).forEach {
            wide = it
            page.emulateSavedInstanceStateRestore()
            assertItIsAsItWasLeft()
        }
    }

    @Test fun whatTheCardRemembersStaysWhenItIsFoldedAndOpenedAgain() {
        useHalfOpenCard { show() }
        composeRule.runOnUiThread { detent = PanelDetent.COLLAPSED }
        composeRule.onNodeWithTag(COUNTER).assertDoesNotExist()
        composeRule.runOnUiThread { detent = PanelDetent.HALF }
        assertItIsAsItWasLeft()
    }

    @Test fun theSecondOfTwoQuickTapsPressesNothingOfTheLayerTheFirstOneOpened() = assertSecondTapIsSwallowed(wide = false)

    @Test fun theSecondOfTwoQuickTapsPressesNothingBesideTheMapEither() = assertSecondTapIsSwallowed(wide = true)

    /** The word of the next layer comes up where the word that leads there was. */
    private fun assertSecondTapIsSwallowed(wide: Boolean) {
        header = LOW_HEADER
        detent = PanelDetent.HALF
        leadsTo = "work"
        composeRule.setContent { Page(wide) }
        val word = middleOfTheWord()
        composeRule.mainClock.autoAdvance = false

        tapTwice(word)
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithTag(COUNTER).assertTextEquals("work 0")

        tapTwice(word)
        composeRule.onNodeWithTag(COUNTER).assertTextEquals("work 2")
    }

    /** What floats over the map opens the card as well, and it comes up under the finger. */
    @Test fun theSecondOfTwoQuickTapsBesideTheCardPressesNothingOnTheCardThatCameUp() {
        header = LOW_HEADER
        detent = PanelDetent.HALF
        show()
        val word = middleOfTheWord()
        composeRule.runOnUiThread {
            detent = PanelDetent.COLLAPSED
            button = word - Offset(Size.touch.value / 2, Size.touch.value / 2)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false

        tapTwice(word, pause = 400)
        composeRule.onNodeWithTag(COUNTER).assertTextEquals("work 0")
        tapTwice(word)
        composeRule.onNodeWithTag(COUNTER).assertTextEquals("work 2")
    }

    /** Only the tap is held back, not the finger: whoever flicks a new list up at once moves it. */
    @Test fun aSwipeRightAfterTheTapThatOpenedTheLayerIsMeant() {
        header = LOW_HEADER
        detent = PanelDetent.HALF
        leadsTo = "work"
        show()
        val word = middleOfTheWord()
        composeRule.mainClock.autoAdvance = false
        composeRule.onRoot().performTouchInput { click(word) }
        composeRule.mainClock.advanceTimeBy(A_FEW_FRAMES)
        composeRule.onRoot().performTouchInput { swipe(word, word - Offset(0f, 300f)) }
        composeRule.mainClock.advanceTimeBy(1_000)

        composeRule.onNodeWithTag(COUNTER).assertTextEquals("work 0")
        assertEquals(PanelDetent.EXPANDED, detent)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun afterADoubleClickTheWheelOfAMouseStillTurnsTheList() {
        header = LOW_HEADER
        leadsTo = "work"
        composeRule.setContent { Page(wide = true) }
        val word = middleOfTheWord()
        composeRule.mainClock.autoAdvance = false
        repeat(2) {
            composeRule.onRoot().performMouseInput { click(word) }
            composeRule.mainClock.advanceTimeBy(A_FEW_FRAMES)
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithTag(COUNTER).assertTextEquals("work 0")

        composeRule.onNodeWithTag(LIST).performMouseInput {
            moveTo(center)
            scroll(20f)
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithText("row 0").assertIsNotDisplayed()
    }

    private fun middleOfTheWord(): Offset = composeRule.onNodeWithTag(COUNTER).fetchSemanticsNode().boundsInRoot.center

    private fun tapTwice(spot: Offset, pause: Long = A_FEW_FRAMES) = repeat(2) {
        composeRule.onRoot().performTouchInput { click(spot) }
        composeRule.mainClock.advanceTimeBy(pause)
    }

    /** A half-open card with room for its list, on the page that [setContent] shows: taps the word twice and scrolls down. */
    private fun useHalfOpenCard(setContent: () -> Unit) {
        header = LOW_HEADER
        detent = PanelDetent.HALF
        setContent()
        repeat(2) { composeRule.onNodeWithTag(COUNTER).performClick() }
        composeRule.onNodeWithTag(LIST).performScrollToIndex(FAR_ROW)
    }

    private fun assertItIsAsItWasLeft() {
        composeRule.onNodeWithTag(COUNTER).assertTextEquals("home 2")
        composeRule.onNodeWithText("row $FAR_ROW").assertIsDisplayed()
    }

    private fun height(tag: String): Dp = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { it.bottom - it.top }

    private fun show() = composeRule.setContent { Page(wide = false) }

    @Composable
    private fun Page(wide: Boolean) {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                Box(Modifier.requiredSize(PAGE)) {
                    SheetScaffold(
                        detent = detent,
                        onDetentChange = { detent = it },
                        mediumRatio = 0.5f,
                        wide = wide,
                        layerKey = layer,
                        background = { insets -> SideEffect { told += insets } },
                        header = headerOf(header),
                        body = bodyOf(layer),
                        footer = footer?.let(::footerOf),
                        overlay = { button?.let { Button(it) } },
                    )
                }
            }
        }
    }

    @Composable
    private fun Button(corner: Offset) = Box(
        Modifier.offset { corner.round() }.size(Size.touch).clickable {
            layer = "work"
            detent = PanelDetent.HALF
        },
    )

    // Made outside composition, as the parts of every layer are: only so is the one that leaves still drawn.
    private fun headerOf(height: Dp): @Composable ColumnScope.() -> Unit =
        { Box(Modifier.fillMaxWidth().height(height).testTag(HEADER)) }

    private fun footerOf(height: Dp): @Composable ColumnScope.() -> Unit = { Box(Modifier.height(height)) }

    private fun bodyOf(layer: String): @Composable ColumnScope.() -> Unit = {
        var taps by rememberSaveable { mutableIntStateOf(0) }
        Text("$layer $taps", Modifier.size(Size.touch).clickable { taps++; open(leadsTo) }.testTag(COUNTER))
        LazyColumn(Modifier.testTag(LIST)) { items(ROWS) { Text("row $it", Modifier.height(Size.touch)) } }
    }

    private fun open(next: String?) {
        if (next != null) layer = next
        leadsTo = null
    }

    private companion object {
        const val HEADER = "header"
        const val COUNTER = "counter"
        const val LIST = "list"
        const val ROWS = 60
        const val FAR_ROW = 30
        val PAGE = DpSize(360.dp, 720.dp)
        val GROWTH = 80.dp
        val SHRINKAGE = 70.dp
        val LOW_HEADER = 40.dp

        /** With it the header and one row of the list take more than the half of the page a half-open card has. */
        val TALL_FOOTER = 160.dp

        /** Enough to measure a header and to draw the card for it, and too short for a movement to end. */
        const val A_FEW_FRAMES = 100L
    }
}
