package cn.anitabi.navigator.ui.onboarding

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the mark stands on the first screen. */
class WelcomeLayoutTest {
    @Test
    fun `the mark goes beside the words on a phone on its side`() {
        assertTrue(isMarkBeside(width = 780.dp, height = 360.dp))
        assertTrue(isMarkBeside(width = 915.dp, height = 412.dp))
    }

    @Test
    fun `the mark stays above the words where the window is high enough`() {
        assertFalse(isMarkBeside(width = 360.dp, height = 640.dp))
        assertFalse(isMarkBeside(width = 1280.dp, height = 800.dp))
    }

    @Test
    fun `a window that is low and narrow keeps the words at their full width`() {
        assertFalse(isMarkBeside(width = 400.dp, height = 360.dp))
        assertFalse(isMarkBeside(width = 360.dp, height = 320.dp))
    }
}
