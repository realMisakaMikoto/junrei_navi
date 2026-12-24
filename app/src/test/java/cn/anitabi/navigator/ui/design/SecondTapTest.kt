package cn.anitabi.navigator.ui.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondTapTest {
    private var isFull by mutableStateOf(false)
    private var isMeant = false

    /** A button that fills the trip and, once it is full, empties it again. */
    private fun tap() {
        if (isMeant) isFull = !isFull
    }

    @Test
    fun theSecondTapOfTwoDoesNotUndoTheFirst() = test { frame ->
        tap()
        frame()
        assertTrue(isFull)
        listOf(100L, 150L, 200L).forEach { pause ->
            advanceTimeBy(pause)
            tap()
            frame()
            assertTrue("$pause later", isFull)
        }
        // Whoever has read the new words and taps means them.
        advanceTimeBy(100)
        frame()
        tap()
        frame()
        assertFalse(isFull)

        // The way back is guarded in the same manner.
        advanceTimeBy(200)
        tap()
        frame()
        assertFalse(isFull)
    }

    @Test
    fun aButtonThatHasJustComeIntoViewTakesTheFirstTap() = test { frame ->
        assertTrue(isMeant)
        tap()
        frame()
        assertEquals(true, isFull)
    }

    @Test
    fun aChangeThatIsTakenBackAtOnceLeavesTheButtonAsItWas() = test { frame ->
        isFull = true
        frame()
        assertFalse(isMeant)
        advanceTimeBy(100)
        isFull = false
        frame()
        assertTrue(isMeant)
        advanceTimeBy(1_000)
        frame()
        assertTrue(isMeant)
    }

    @Test
    fun aButtonThatComesWithItsPageWaitsOutTheTapThatOpenedThePage() = test(comesWithPage = true) { frame ->
        assertFalse(isMeant)
        tap()
        advanceTimeBy(400)
        frame()
        assertFalse(isMeant)
        assertFalse(isFull)

        advanceTimeBy(200)
        frame()
        assertTrue(isMeant)
    }

    private fun test(comesWithPage: Boolean = false, body: TestScope.(frame: () -> Unit) -> Unit) =
        effectsTest({ isMeant = hasSettledOn(isFull, comesWithPage) }, body)
}
