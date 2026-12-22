package cn.anitabi.navigator.ui.sheet

import androidx.compose.runtime.MonotonicFrameClock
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
        const val HALF = 920f
        const val WORK_HALF = 1_040f
        const val FULL = 1_850f
        const val FRAME_MILLIS = 16L

        /** Long enough for every movement of the card to end. */
        const val MANY = 120
    }
}
