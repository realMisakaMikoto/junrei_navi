package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** Positions are distances from the bottom end, never from the text's baseline. */
class CornerButtonsTest {
    private fun steps(count: Int, room: Int) = cornerSteps(count, room, side = 48, step = 48 + 8)

    private val inOneRow = listOf(IntOffset(2, 0), IntOffset(1, 0), IntOffset(0, 0))

    @Test fun rectangularToolsAllowLongerVoiceLabelAndLeaveEightPixelsBetweenColumns() {
        val buttons = listOf(IntSize(62, 60), IntSize(78, 64), IntSize(62, 60))
        assertEquals(listOf(IntOffset(148, 60), IntOffset(78, 136), IntOffset(62, 60)),
            cornerPositions(buttons, room = 136, gap = 8))
        assertEquals(listOf(IntOffset(218, 60), IntOffset(148, 64), IntOffset(62, 60)),
            cornerPositions(buttons, room = 132, gap = 8))
    }

    @Test fun overviewLeavesMarkerRoomNextToWideAndWrappedTools() {
        val margin = overviewMargins(canComeBack = true, controls = DpSize(82.dp, 74.dp))
        assertEquals(114.dp, margin.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(106.dp, margin.calculateBottomPadding())
    }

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
