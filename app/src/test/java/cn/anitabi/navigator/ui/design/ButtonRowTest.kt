package cn.anitabi.navigator.ui.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The line is 312 wide: a narrow phone of 360 dp without its margins and the gap of two buttons. */
class ButtonRowTest {
    @Test
    fun `short buttons are equally wide`() {
        assertEquals(listOf(156, 156), shareWidth(listOf(120, 90), 312))
    }

    @Test
    fun `a long button takes room from a short one`() {
        assertEquals(listOf(180, 132), shareWidth(listOf(180, 100), 312))
        assertEquals(listOf(132, 180), shareWidth(listOf(100, 180), 312))
    }

    @Test
    fun `buttons that need more than the line has do not share it`() {
        assertEquals(listOf(200, 112), shareWidth(listOf(200, 112), 312))
        assertNull(shareWidth(listOf(200, 113), 312))
    }

    @Test
    fun `the parts fill the line and none gets less than it needs`() {
        for (room in 300..330) for (long in 100..200 step 7) {
            val needs = listOf(60, long, 40)
            val widths = checkNotNull(shareWidth(needs, room))
            assertEquals(room, widths.sum())
            assertTrue("$needs got $widths of $room", needs.zip(widths).all { (need, width) -> width >= need })
        }
    }

    @Test
    fun `a single button has the line for itself`() {
        assertEquals(listOf(312), shareWidth(listOf(100), 312))
        assertNull(shareWidth(listOf(400), 312))
        assertEquals(emptyList<Int>(), shareWidth(emptyList(), 312))
    }
}
