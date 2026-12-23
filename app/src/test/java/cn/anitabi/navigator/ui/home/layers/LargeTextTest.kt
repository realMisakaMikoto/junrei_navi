package cn.anitabi.navigator.ui.home.layers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LargeTextTest {
    @Test fun `two buttons share the row while the words of both fit`() {
        assertEquals(156, shareOfRow(room = 320, count = 2, gap = 8, widest = 150))
        assertEquals("the words may fill the share", 156, shareOfRow(room = 320, count = 2, gap = 8, widest = 156))
    }

    @Test fun `one button that needs more than its share sends both below each other`() =
        assertNull(shareOfRow(room = 320, count = 2, gap = 8, widest = 157))

    @Test fun `a single button has the row to itself`() = assertEquals(320, shareOfRow(room = 320, count = 1, gap = 8, widest = 300))

    @Test fun `no button needs no share`() = assertNull(shareOfRow(room = 320, count = 0, gap = 8, widest = 0))
}
