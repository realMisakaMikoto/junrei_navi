package cn.anitabi.navigator.ui.sheet

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.drawFor
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CardHeightTest {
    @Test
    fun aSlightDragOnTheWayToANewLayerStillEndsAtThatLayer() = runTest {
        val card = cardAt(HALF, "home")
        card.moveTo(WORK_HALF, "work")
        frames(3)
        assertTrue("${card.px} is on its way", card.px > HALF && card.px < WORK_HALF)

        card.dragTo(card.px - 4f)
        card.letGo(WORK_HALF, "work")
        frames(MANY)

        assertEquals(CardRest(WORK_HALF, "work"), card.rest)
        assertEquals(WORK_HALF, card.px)
    }

    @Test
    fun heightAndLayerAreToldTogetherAndOnlyWhenTheCardStandsStill() = runTest {
        val card = cardAt(HALF, "home")
        card.moveTo(WORK_HALF, "work")
        frames(3)
        assertEquals(CardRest(HALF, "home"), card.rest)
        frames(MANY)
        assertEquals(CardRest(WORK_HALF, "work"), card.rest)
    }

    @Test
    fun aLayerOfTheSameHeightIsToldAsWell() = runTest {
        val card = cardAt(HALF, "home")
        card.moveTo(HALF, "search")
        frames(MANY)
        assertEquals(CardRest(HALF, "search"), card.rest)
    }

    @Test
    fun stepsOfAFingerWithinOneFrameAddUp() = runTest {
        val card = cardAt(HALF, "home")
        repeat(5) { card.dragTo(card.px + 30f) }
        assertEquals(HALF + 150f, card.px)
        assertTrue(card.isHeld)
    }

    @Test
    fun aHeldCardStaysUnderTheFingerAndKeepsItsRest() = runTest {
        val card = cardAt(HALF, "home")
        card.moveTo(FULL, "home")
        frames(2)
        card.dragTo(1_000f)
        frames(MANY)
        assertEquals(1_000f, card.px)
        assertEquals(CardRest(HALF, "home"), card.rest)
        card.letGo(FULL, "home")
        assertFalse(card.isHeld)
    }

    @Test
    fun aHeldCardKnowsWhereTheFingerTookIt() = runTest {
        val card = cardAt(HALF, "home")
        assertEquals("nothing holds it", HALF, card.heldFrom)
        repeat(2) { card.dragTo(card.px + 90f) }
        assertEquals(HALF, card.heldFrom)

        card.letGo(FULL, "home")
        frames(3)
        val caughtAt = card.px
        assertTrue("$caughtAt is on its way", caughtAt > HALF + 180f && caughtAt < FULL)
        card.dragTo(caughtAt - 10f)
        assertEquals("the next finger took it further up", caughtAt, card.heldFrom)
    }

    @Test
    fun beingSentToTheSamePlaceAgainDoesNotStartOver() = runTest {
        val once = cardAt(HALF, "home")
        val twice = cardAt(HALF, "home")
        once.moveTo(FULL, "home")
        twice.moveTo(FULL, "home")
        frames(4)
        // The stage a finger asked for comes back from the screen's state a frame or two later.
        twice.moveTo(FULL, "home")
        frames(4)
        assertEquals(once.px, twice.px)
    }

    @Test
    fun aCardThatChangesItsMindGoesToTheLastPlace() = runTest {
        val card = cardAt(HALF, "home")
        card.moveTo(FULL, "home")
        frames(4)
        card.moveTo(HALF, "home")
        frames(MANY)
        assertEquals(HALF, card.px)
        assertEquals(CardRest(HALF, "home"), card.rest)
    }

    @Test
    fun theFirstCardIsThereAtOnce() = runTest {
        val card = CardHeight(0f, framedScope())
        card.moveTo(HALF, "home")
        assertEquals(HALF, card.px)
        assertEquals(CardRest(HALF, "home"), card.rest)
    }

    @Test
    fun aNewCardComesOnceItsHeaderHasBeenMeasuredAndRestsAtNoOtherHeight() {
        var heights by mutableStateOf<SheetHeights?>(null)
        lateinit var card: CardHeight
        effectsTest(content = { card = rememberCardHeight(PanelDetent.COLLAPSED, heights, "home") }) { frame ->
            drawFor(100, frame)
            assertEquals("the map would take a guess for the card's place", CardRest(), card.rest)

            heights = SheetHeights(COMPACT, HALF, FULL)
            frame()
            assertEquals("it is there at once", COMPACT, card.px)
            assertEquals(CardRest(COMPACT, "home"), card.rest)
        }
    }

    @Test
    fun aCardStaysWhereItIsWhileTheHeaderOfTheNextLayerIsMeasured() {
        var layer by mutableStateOf("home")
        var heights by mutableStateOf<SheetHeights?>(SheetHeights(COMPACT, HALF, FULL))
        lateinit var card: CardHeight
        effectsTest(content = { card = rememberCardHeight(PanelDetent.COLLAPSED, heights, layer) }) { frame ->
            frame()
            layer = "work"
            heights = null
            drawFor(100, frame)
            assertEquals(CardRest(COMPACT, "home"), card.rest)
            assertEquals(COMPACT, card.px)

            heights = SheetHeights(COMPACT + 60f, HALF, FULL)
            drawFor(MANY * FRAME_MILLIS, frame)
            assertEquals(CardRest(COMPACT + 60f, "work"), card.rest)
        }
    }

    private fun TestScope.cardAt(height: Float, layerKey: String): CardHeight =
        CardHeight(0f, framedScope()).apply { moveTo(height, layerKey) }

    private fun TestScope.framedScope() = backgroundScope + Frames(testScheduler)

    private fun TestScope.frames(count: Int) = advanceTimeBy(count * FRAME_MILLIS + 1)

    /** One frame every 16 milliseconds of the test's own time. */
    private class Frames(private val scheduler: TestCoroutineScheduler) : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            delay(FRAME_MILLIS)
            return onFrame(scheduler.currentTime * 1_000_000)
        }
    }

    private companion object {
        const val COMPACT = 240f
        const val HALF = 920f
        const val WORK_HALF = 1_040f
        const val FULL = 1_850f
        const val FRAME_MILLIS = 16L

        /** Long enough for every movement of the card to end. */
        const val MANY = 120
    }
}
