package cn.anitabi.navigator.ui.map

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Sizes in pixels at 2.625 px per dp: 126 px are the 48 dp a route keeps from the edges. */
class FitMarginTest {
    private val wanted = 126

    private fun fitMargin(viewport: IntSize, insets: MapInsetsPx): Int? =
        fitMargins(viewport, insets, MapInsetsPx(wanted, wanted, wanted, wanted))?.also { assertEquals(it.left, it.bottom) }?.top

    @Test
    fun aWholeScreenGivesTheRouteItsFullMargin() {
        assertEquals(wanted, fitMargin(IntSize(1080, 1920), insets(top = 63, bottom = 1114)))
    }

    @Test
    fun aSplitScreenShrinksTheMarginInsteadOfShowingTheWorld() {
        // 335 px of map are left above the card: half of them stay for the route.
        assertEquals(83, fitMargin(IntSize(1080, 960), insets(top = 63, bottom = 562)))
    }

    @Test
    fun aCardOverTheWholeMapLeavesTheCameraAlone() {
        assertNull(fitMargin(IntSize(1080, 960), insets(top = 63, bottom = 880)))
        assertNull(fitMargin(IntSize(1080, 960), insets(top = 63, bottom = 960)))
        assertNull(fitMargin(IntSize.Zero, insets()))
    }

    @Test
    fun aSmallMapTakesTheSamePartOfEveryMargin() {
        val wanted = MapInsetsPx(left = 100, top = 100, right = 200, bottom = 300)
        assertEquals(wanted, fitMargins(IntSize(1080, 1920), insets(top = 63, bottom = 957), wanted))
        assertEquals(MapInsetsPx(50, 50, 100, 150), fitMargins(IntSize(1080, 1920), insets(top = 60, bottom = 1_460), wanted))
    }

    private fun insets(top: Int = 0, bottom: Int = 0) = MapInsetsPx(left = 0, top = top, right = 0, bottom = bottom)
}
