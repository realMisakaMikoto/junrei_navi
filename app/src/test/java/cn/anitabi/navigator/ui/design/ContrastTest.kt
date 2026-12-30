package cn.anitabi.navigator.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertTrue
import org.junit.Test

/** Words need 4.5:1 against what they stand on, signs and large shapes 3:1 (WCAG 2.2, 1.4.3 and 1.4.11). */
class ContrastTest {
    private val palettes = mapOf("light" to LightAppColors, "dark" to DarkAppColors)

    @Test
    fun `words can be read on every kind of paper`() = palettes.forEach { (name, c) ->
        val papers = mapOf("surface" to c.surface, "surfaceMuted" to c.surfaceMuted, "surfaceStrong" to c.surfaceStrong)
        papers.forEach { (paper, color) ->
            assertWords("$name ink on $paper", c.ink, color)
            assertWords("$name inkMuted on $paper", c.inkMuted, color)
            assertSign("$name button edge on $paper", c.actionOutline, color)
        }
        // A warning stands on the card or in a block of rows.
        assertWords("$name warning on surface", c.warning, c.surface)
        assertWords("$name warning on surfaceMuted", c.warning, c.surfaceMuted)
    }

    @Test
    fun `words on a filled control can be read, also while it cannot be used`() = palettes.forEach { (name, c) ->
        listOf(true, false).forEach { enabled ->
            assertWords("$name capsule, enabled $enabled", c.capsule(enabled))
            assertWords("$name chosen chip, enabled $enabled", c.chip(selected = true, enabled))
        }
        assertWords("$name chip", c.chip(selected = false, enabled = true))
    }

    @Test
    fun `signs stand out from the paper they are on`() = palettes.forEach { (name, c) ->
        assertSign("$name faint sign on surface", c.inkFaint, c.surface)
        assertSign("$name faint sign on surfaceMuted", c.inkFaint, c.surfaceMuted)
        assertSign("$name location on surface", c.location, c.surface)
    }

    /** The check of a place that is in the trip has the color of the paper and lies on the color of its work. */
    @Test
    fun `paper stands out on the color of every work`() = palettes.forEach { (name, c) ->
        val steps = listOf(0x00, 0x33, 0x66, 0x99, 0xCC, 0xFF)
        for (red in steps) for (green in steps) for (blue in steps) {
            val hex = "#%02x%02x%02x".format(red, green, blue)
            assertSign("$name paper on $hex", c.surface, WorkColors.resolve(hex, 1, c.isDark))
        }
    }

    private fun assertWords(what: String, paint: FillAndInk) = assertWords(what, paint.ink, paint.fill)

    private fun assertWords(what: String, words: Color, paper: Color) = assertContrast(what, words, paper, 4.5)

    private fun assertSign(what: String, sign: Color, paper: Color) = assertContrast(what, sign, paper, 3.0)

    private fun assertContrast(what: String, a: Color, b: Color, least: Double) {
        val ratio = WorkColors.contrast(a.toArgb(), b.toArgb())
        assertTrue("$what is %.2f:1".format(ratio), ratio >= least)
    }
}
