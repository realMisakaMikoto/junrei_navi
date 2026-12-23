package cn.anitabi.navigator.ui.home

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeOverlayTest {
    @Test
    fun whatFloatsSharesTheRoomForItsShadows() {
        assertEquals(72.dp, roomFor(48.dp))
        assertEquals(132.dp, roomFor(48.dp * 2, count = 2))
    }

    @Test
    fun theControlsStandOneAboveTheOtherOnAWholePhone() {
        assertFalse(isTooLowForTwoControls(640.dp, 1f))
        assertFalse(isTooLowForTwoControls(640.dp, 1.5f))
        assertFalse(isTooLowForTwoControls(800.dp, 2f))
    }

    @Test
    fun theyStandSideBySideWhereTheCardLeavesLittle() {
        assertTrue("half of a split screen", isTooLowForTwoControls(450.dp, 1f))
        assertTrue("a small phone with the largest text", isTooLowForTwoControls(640.dp, 2f))
    }
}
