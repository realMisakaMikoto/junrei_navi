package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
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
    fun `half a split screen is a low window, a whole phone is none`() {
        assertEquals(CardPlace.BELOW_LOW_MAP, cardPlace(isBesideMap = false, windowHeight = 440.dp))
        assertEquals(CardPlace.BELOW_MAP, cardPlace(isBesideMap = false, windowHeight = 640.dp))
        assertEquals("a phone on its side", CardPlace.BESIDE_MAP, cardPlace(isBesideMap = true, windowHeight = 360.dp))
    }

    @Test
    fun `large text in a low window takes their room`() {
        assertTrue(isTooLowForFooter(360.dp, 1.3f))
        assertTrue(isTooLowForFooter(411.dp, 1.5f))
        assertTrue(isTooLowForFooter(480.dp, 2f))
    }

    @Test
    fun `the two lines of buttons of a trip in a map app need more room the larger the text`() {
        assertFalse("a phone on its side", isTooLowForFooter(360.dp, 1f, isInMapApp = true))
        assertTrue("half a split screen", isTooLowForFooter(440.dp, 1.3f, isInMapApp = true))
        assertFalse("one line fits there", isTooLowForFooter(440.dp, 1.3f))
        assertTrue("a small phone with the largest text", isTooLowForFooter(640.dp, 2f, isInMapApp = true))
        assertFalse("a tall phone with the largest text", isTooLowForFooter(780.dp, 2f, isInMapApp = true))
    }
}
