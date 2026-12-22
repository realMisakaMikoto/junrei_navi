package cn.anitabi.navigator.ui.sheet

import cn.anitabi.navigator.ui.discovery.PanelDetent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetStagesTest {
    private val heights = heights(mediumContent = 400f)

    private fun heights(container: Float = 2000f, compactContent: Float = 200f, mediumContent: Float) =
        SheetStages.heights(container, compactContent, mediumContent, mediumRatio = 0.46f, topGap = 150f)

    @Test
    fun stagesAreFixedFractionsOfTheWindow() {
        assertEquals(200f, heights.compact)
        assertEquals(920f, heights.medium)
        assertEquals(1850f, heights.expanded)
    }

    @Test
    fun stagesStayOrderedInTinyWindowsAndAtLargeFontScale() {
        val tiny = heights(container = 500f, compactContent = 480f, mediumContent = 700f)
        assertTrue(tiny.compact <= tiny.medium)
        assertTrue(tiny.medium <= tiny.expanded)
        assertEquals(350f, tiny.expanded)
        assertEquals(350f, tiny.compact)
    }

    @Test
    fun aHalfOpenCardIsAsTallAsWhatItHasToShow() {
        // Large text: the header, one row and the buttons need more than the usual share of the window.
        assertEquals(1100f, heights(mediumContent = 1100f).medium)
        assertEquals("the fully open card stays the tallest", 1850f, heights(mediumContent = 1900f).medium)
        assertEquals("a card that has room to spare keeps its share", 920f, heights(mediumContent = 919f).medium)
    }

    @Test
    fun slowDragSnapsToTheNearestStage() {
        assertEquals(PanelDetent.HALF, SheetStages.settle(PanelDetent.COLLAPSED, 800f, 0f, heights))
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(PanelDetent.HALF, 400f, 100f, heights))
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(PanelDetent.HALF, 1500f, -100f, heights))
    }

    @Test
    fun flingMovesOneStageInItsDirection() {
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(PanelDetent.HALF, 950f, 3000f, heights))
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(PanelDetent.HALF, 900f, -3000f, heights))
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(PanelDetent.COLLAPSED, 210f, -3000f, heights))
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(PanelDetent.EXPANDED, 1840f, 3000f, heights))
    }

    @Test
    fun clampKeepsDragsInsideTheStages() {
        assertEquals(200f, heights.clamp(10f))
        assertEquals(1850f, heights.clamp(5000f))
    }

    @Test
    fun ratiosMatchThePrototypeAndHaveADefault() {
        assertEquals(0.46f, SheetRatios.of("home"))
        assertEquals(0.56f, SheetRatios.of("point"))
        assertEquals(SheetRatios.DEFAULT, SheetRatios.of("unknown"))
    }

    @Test
    fun anUpwardStepGoesToTheCardUntilItIsFullyOpen() {
        assertEquals(-100f, SheetStages.takenBeforeList(-100f, 920f, heights))
        assertEquals(-50f, SheetStages.takenBeforeList(-100f, 1800f, heights))
        assertEquals(0f, SheetStages.takenBeforeList(-100f, 1850f, heights))
        // The end of an animation may carry the card a little past its full height.
        assertEquals(0f, SheetStages.takenBeforeList(-100f, 1853f, heights))
        assertEquals(0f, SheetStages.takenBeforeList(100f, 920f, heights))
    }

    @Test
    fun aStepDownTheListCouldNotUseGoesToTheCardUntilItIsAtItsSmallest() {
        assertEquals(100f, SheetStages.takenAfterList(100f, 1850f, heights))
        assertEquals(20f, SheetStages.takenAfterList(100f, 220f, heights))
        assertEquals(0f, SheetStages.takenAfterList(100f, 200f, heights))
        assertEquals(0f, SheetStages.takenAfterList(-100f, 1850f, heights))
    }

    @Test fun stepMovesOneStageAndStopsAtTheEnds() {
        assertEquals(PanelDetent.HALF, SheetStages.step(PanelDetent.COLLAPSED, 1))
        assertEquals(PanelDetent.EXPANDED, SheetStages.step(PanelDetent.HALF, 1))
        assertEquals(PanelDetent.EXPANDED, SheetStages.step(PanelDetent.EXPANDED, 1))
        assertEquals(PanelDetent.COLLAPSED, SheetStages.step(PanelDetent.COLLAPSED, -1))
    }
}
