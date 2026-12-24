package cn.anitabi.navigator.ui.design

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondTapTest {
    private val first = Touch(Offset(500f, 1_400f), atMillis = 10_000, layer = "list")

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

    private companion object {
        const val SAME_SPOT = 126f
    }
}
