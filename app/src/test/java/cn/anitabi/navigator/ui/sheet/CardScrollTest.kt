package cn.anitabi.navigator.ui.sheet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A finger on the list of the bottom card, with a list that only knows how far it is scrolled. */
class CardScrollTest {
    private val heights =
        SheetStages.heights(container = 2000f, compactContent = 200f, mediumContent = 400f, mediumRatio = 0.46f, topGap = 150f)

    @Test
    fun aSwipeUpOpensAHalfOpenCardBeforeTheListScrolls() = card(heights.medium) {
        scroll.fingerDown()
        swipe(-400f)
        assertEquals(1_320f, card.px)
        assertEquals(0f, listOffset)
        // 530 more open the card fully, and what is left of the swipe is the list's.
        swipe(-800f)
        assertEquals(heights.expanded, card.px)
        assertEquals(270f, listOffset)
    }

    @Test
    fun atFullHeightTheListScrollsAndPullsTheCardDownOnlyFromItsTop() = card(heights.expanded) {
        scroll.fingerDown()
        swipe(-300f)
        assertEquals(heights.expanded, card.px)
        assertEquals(300f, listOffset)
        assertFalse(card.isHeld)

        swipe(100f)
        assertEquals(heights.expanded, card.px)
        assertEquals(200f, listOffset)

        swipe(500f)
        assertEquals(0f, listOffset)
        assertEquals(heights.expanded - 300f, card.px)
        assertTrue(card.isHeld)
    }

    @Test
    fun theCardFollowsTheFingerDownToItsSmallestStageAndNoFurther() = card(heights.medium) {
        scroll.fingerDown()
        swipe(5_000f)
        assertEquals(heights.compact, card.px)
    }

    @Test
    fun aSwipeThatEndsHalfWaySendsTheCardOnAndTheListStaysStill() = card(heights.medium) {
        scroll.fingerDown()
        swipe(-200f)
        val upward = Velocity(0f, -3_000f)
        assertEquals("nothing is left for the list", upward, scroll.onPreFling(upward))
        assertEquals(listOf(3_000f), releases)
    }

    @Test
    fun aSwipeThatOpenedTheCardFullyGoesOnInTheList() = card(heights.medium) {
        scroll.fingerDown()
        swipe(-1_200f)
        assertEquals("the list flings on", Velocity.Zero, scroll.onPreFling(Velocity(0f, -3_000f)))
        assertEquals(listOf(0f), releases)
    }

    @Test
    fun aSwipeThatNeverMovedTheCardIsTheListsAlone() = card(heights.expanded) {
        scroll.fingerDown()
        swipe(-300f)
        assertEquals(Velocity.Zero, scroll.onPreFling(Velocity(0f, -3_000f)))
        assertTrue(releases.isEmpty())
    }

    @Test
    fun aListScrolledWithoutAFingerLeavesTheCardAlone() = card(heights.medium) {
        // As a screen reader, a test or a mouse wheel scrolls: the same source, but nobody touches the card.
        swipe(-300f)
        assertEquals(heights.medium, card.px)
        assertEquals(300f, listOffset)
        swipe(500f)
        assertEquals(heights.medium, card.px)

        scroll.fingerDown()
        scroll.fingersGone()
        swipe(-300f)
        assertEquals(heights.medium, card.px)
    }

    @Test
    fun aFlingThatRunsOutAtTheTopLeavesTheCardOpen() = card(heights.expanded) {
        scroll.fingerDown()
        assertEquals(Offset.Zero, scroll.onPostScroll(Offset.Zero, Offset(0f, 80f), NestedScrollSource.SideEffect))
        assertEquals(heights.expanded, card.px)
    }

    @Test
    fun aRowThatScrollsSidewaysDoesNotMoveTheCard() = card(heights.medium) {
        scroll.fingerDown()
        assertEquals(Offset.Zero, scroll.onPreScroll(Offset(-60f, 0f), NestedScrollSource.UserInput))
        assertEquals(Offset.Zero, scroll.onPostScroll(Offset.Zero, Offset(60f, 0f), NestedScrollSource.UserInput))
        assertFalse(card.isHeld)
    }

    @Test
    fun aCardWhoseListWentAwayUnderTheFingerIsLetGoWithTheFinger() = card(heights.medium) {
        scroll.fingerDown()
        swipe(-200f)
        assertTrue(card.isHeld)
        scroll.fingersGone()
        assertEquals(listOf(0f), releases)
    }

    private fun card(height: Float, test: suspend Hand.() -> Unit) = runTest { Hand(this, height).test() }

    private inner class Hand(scope: TestScope, height: Float) {
        val card = CardHeight(height, scope.backgroundScope)
        val releases = mutableListOf<Float>()
        val scroll = CardScroll(card, { heights }) { growing ->
            releases += growing
            card.letGo(card.px, "layer")
        }

        /** How far the list is scrolled away from its top. */
        var listOffset = 0f

        /** Moves the finger by [dy], positive downward, the way a scrolling list passes it on. */
        fun swipe(dy: Float) {
            val before = scroll.onPreScroll(Offset(0f, dy), NestedScrollSource.UserInput).y
            val offered = dy - before
            val scrolled = listOffset.let { old -> (old - offered).coerceAtLeast(0f).also { listOffset = it } - old }
            scroll.onPostScroll(Offset(0f, -scrolled), Offset(0f, offered + scrolled), NestedScrollSource.UserInput)
        }
    }
}
