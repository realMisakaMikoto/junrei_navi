package cn.anitabi.navigator.ui.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import cn.anitabi.navigator.ui.effectsTest
import java.io.File
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondTapTest {
    private var isFull by mutableStateOf(false)
    private var isMeant = false
    private val first = Touch(Offset(500f, 1_400f), atMillis = 10_000, layer = "list")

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

    /** A control that goes on and off in one place is easily built without the rest, and looks right until it is tapped twice. */
    @Test
    fun everythingThatGoesOnAndOffInOnePlaceRests() {
        val switches = File("src/main/java/cn/anitabi/navigator/ui").walkTopDown().filter { it.extension == "kt" }
            .flatMap { it.readText().replace("\r\n", "\n").split("\n}\n") }.filter(GOES_ON_AND_OFF::containsMatchIn).toList()
        assertTrue("the sources were not found", switches.isNotEmpty())
        assertEquals(emptyList<String>(), switches.filter { "hasSettledOn(" !in it }.map { FUNCTION.find(it)?.value })
    }

    @Test
    fun `the second of two quick taps on one spot is not meant for the layer the first one opened`() {
        assertTrue(first.copy(atMillis = 10_200, layer = "place").isSecondTapOf(first, SAME_SPOT))
        val besideIt = first.copy(spot = first.spot + Offset(30f, -40f), atMillis = 10_499, layer = "place")
        assertTrue("a finger does not come down on the same pixel", besideIt.isSecondTapOf(first, SAME_SPOT))
    }

    @Test
    fun `every other tap is meant`() {
        assertFalse("nothing new has come up", first.copy(atMillis = 10_200).isSecondTapOf(first, SAME_SPOT))
        assertFalse("there was time to look", first.copy(atMillis = 10_500, layer = "place").isSecondTapOf(first, SAME_SPOT))
        val elsewhere = first.copy(spot = first.spot + Offset(0f, 200f), atMillis = 10_200, layer = "place")
        assertFalse("it is aimed at something else", elsewhere.isSecondTapOf(first, SAME_SPOT))
    }

    @Test
    fun `the page remembers the first tap, wherever on it that was made`() {
        val taps = SecondTaps()
        fun tap(touch: Touch): Boolean {
            taps.noteDown(touch, SAME_SPOT)
            return taps.isSecond
        }

        assertFalse("nothing was tapped before", tap(first))
        assertTrue(tap(first.copy(atMillis = 10_200, layer = "place")))
        assertTrue("three quick taps are two too many", tap(first.copy(atMillis = 10_400, layer = "place")))
        assertFalse("counted from the first of them", tap(first.copy(atMillis = 10_600, layer = "place")))
        assertFalse("this one opened nothing", tap(first.copy(atMillis = 10_800, layer = "place")))
        assertTrue(tap(first.copy(atMillis = 11_000, layer = "picture")))
    }

    private fun test(comesWithPage: Boolean = false, body: TestScope.(frame: () -> Unit) -> Unit) =
        effectsTest({ isMeant = hasSettledOn(isFull, comesWithPage) }, body)

    private companion object {
        const val SAME_SPOT = 126f
        val FUNCTION = Regex("""fun \w+""")
        val GOES_ON_AND_OFF = Regex("""\.toggleable\(|\b(\w+) = !\1\b""")
    }
}
