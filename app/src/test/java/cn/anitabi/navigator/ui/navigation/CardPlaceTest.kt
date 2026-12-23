package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardPlaceTest {
    @Test
    fun `the buttons stay at the foot of the card wherever they fit`() {
        assertFalse("a phone on its side", isTooLowForFooter(360.dp, 1f))
        assertFalse("half a split screen", isTooLowForFooter(370.dp, 1f))
        assertFalse("a small phone with the largest text", isTooLowForFooter(640.dp, 2f))
    }

    @Test
    fun `large text in a low window takes their room`() {
        assertTrue(isTooLowForFooter(360.dp, 1.3f))
        assertTrue(isTooLowForFooter(411.dp, 1.5f))
        assertTrue(isTooLowForFooter(480.dp, 2f))
    }
}
