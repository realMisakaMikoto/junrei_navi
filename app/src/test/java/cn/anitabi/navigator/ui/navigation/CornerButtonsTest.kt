package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.unit.IntOffset
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the round buttons stand above the card. A button is 48 high, and 8 lie between two of them. */
class CornerButtonsTest {
    private fun steps(count: Int, room: Int) = cornerSteps(count, room, side = 48, step = 48 + 8)

    private val inOneRow = listOf(IntOffset(2, 0), IntOffset(1, 0), IntOffset(0, 0))

    @Test
    fun `with enough height they stand one above the other and the last one is the lowest`() {
        assertEquals(listOf(IntOffset(0, 2), IntOffset(0, 1), IntOffset(0, 0)), steps(count = 3, room = 160))
        assertEquals(listOf(IntOffset(0, 0)), steps(count = 1, room = 2_000))
    }

    @Test
    fun `what does not fit above the others stands beside them`() {
        assertEquals(listOf(IntOffset(1, 0), IntOffset(0, 1), IntOffset(0, 0)), steps(count = 3, room = 159))
        assertEquals(inOneRow, steps(count = 3, room = 103))
    }

    @Test
    fun `without room for even one they stand in one row`() {
        assertEquals(inOneRow, steps(count = 3, room = 47))
        assertEquals(inOneRow, steps(count = 3, room = 0))
    }
}
