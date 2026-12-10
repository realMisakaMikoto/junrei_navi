package cn.anitabi.navigator.ui.design

import cn.anitabi.navigator.ui.discovery.subjectColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkColorTest {
    @Test
    fun keepsAWorkColorThatAlreadyContrasts() {
        val argb = WorkColors.resolveArgb("#2a6f97", 101, dark = false)
        assertEquals(0xFF2A6F97.toInt(), argb)
    }

    @Test
    fun fallsBackToTheStablePaletteWhenColorIsMissingOrInvalid() {
        assertEquals(subjectColor(null, 103), WorkColors.resolveArgb(null, 103, dark = false))
        assertEquals(subjectColor(null, 103), WorkColors.resolveArgb("#12", 103, dark = false))
    }

    @Test
    fun darkensPaleColorsOnLightSurfaces() {
        val argb = WorkColors.resolveArgb("#f4e9a8", 1, dark = false)
        assertTrue(WorkColors.contrast(argb, 0xFFFFFFFF.toInt()) >= WorkColors.MIN_CONTRAST)
    }

    @Test
    fun lightensDeepColorsOnDarkSurfaces() {
        val argb = WorkColors.resolveArgb("#1b1f3a", 1, dark = true)
        assertTrue(WorkColors.contrast(argb, 0xFF1E1E20.toInt()) >= WorkColors.MIN_CONTRAST)
    }

    @Test
    fun everyFallbackPaletteColorIsUsableInBothThemes() {
        for (id in 0L until 5L) {
            for (dark in listOf(false, true)) {
                val surface = if (dark) 0xFF1E1E20.toInt() else 0xFFFFFFFF.toInt()
                val argb = WorkColors.resolveArgb(null, id, dark)
                assertTrue("id=$id dark=$dark", WorkColors.contrast(argb, surface) >= WorkColors.MIN_CONTRAST)
            }
        }
    }

    @Test
    fun resultIsAlwaysOpaque() {
        val argb = WorkColors.resolveArgb("#ffffff", 7, dark = false)
        assertEquals(0xFF, (argb ushr 24) and 0xff)
    }
}
