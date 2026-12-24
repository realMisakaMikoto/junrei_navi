package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapRestTest {
    private val rest = TapRest()

    @Test
    fun `the first thing shown takes a tap at once`() {
        assertTrue(rest.isOver(SHOWN_AT))
        rest.show("ball", SHOWN_AT)
        assertTrue(rest.isOver(SHOWN_AT))
    }

    @Test
    fun `what has just changed takes no tap for half a second`() {
        rest.show("ball", SHOWN_AT)
        rest.show("panel", SHOWN_AT + 5_000)

        assertFalse(rest.isOver(SHOWN_AT + 5_000))
        assertFalse("the second of two quick taps", rest.isOver(SHOWN_AT + 5_200))
        assertTrue(rest.isOver(SHOWN_AT + 5_600))
    }

    @Test
    fun `the same drawn again every second never refuses a tap`() {
        (0..5L).forEach { second ->
            rest.show("ball", SHOWN_AT + second * 1_000)
            assertTrue("$second", rest.isOver(SHOWN_AT + second * 1_000))
        }
    }

    /** The second tap on "确认到达" would end a stay that has just begun, or the whole trip at its last place. */
    @Test
    fun `each step of a trip in a map app is another one for the main button`() {
        val steps = listOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.DWELLING)
            .map { NavigationProgress("trip", state = it) }
            .plus(NavigationProgress("trip", state = NavigationState.NAVIGATING, legIndex = 1))
            .map { externalTripStep(it) to it.legIndex }

        assertEquals(steps.size, steps.toSet().size)
        steps.forEachIndexed { index, step ->
            val changedAt = SHOWN_AT + index * 1_000L
            rest.show(step, changedAt)
            assertEquals("$step", index == 0, rest.isOver(changedAt + 200))
            assertTrue("$step", rest.isOver(changedAt + 600))
        }
    }

    private companion object {
        const val SHOWN_AT = 100_000L
    }
}
