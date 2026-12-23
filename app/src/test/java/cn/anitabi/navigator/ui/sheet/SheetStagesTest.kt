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
    fun inALowWindowTheListComesBeforeTheStripOfMap() {
        val low = { mediumContent: Float ->
            SheetStages.heights(container = 800f, compactContent = 200f, mediumContent, mediumRatio = 0.46f, topGap = 150f, leastGap = 60f)
        }
        assertEquals("both have room", SheetHeights(200f, 600f, 650f), low(600f))
        assertEquals("the header, one row and the buttons need a part of the strip", SheetHeights(200f, 700f, 700f), low(700f))
        assertEquals("some map stays whatever they need", SheetHeights(200f, 740f, 740f), low(790f))
    }

    @Test
    fun slowDragSnapsToTheNearestStage() {
        assertEquals(PanelDetent.HALF, SheetStages.settle(800f, 0f, heights))
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(400f, 100f, heights))
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(1500f, -100f, heights))
    }

    @Test
    fun flingMovesOneStageInItsDirection() {
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(950f, 3000f, heights))
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(900f, -3000f, heights))
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(210f, -3000f, heights))
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(1840f, 3000f, heights))
    }

    @Test
    fun aFlingStopsAtTheNextStageHoweverFarTheFingerCarriedTheCard() {
        listOf(1840f, 1300f, 930f).forEach { height ->
            assertEquals("down at $height", PanelDetent.HALF, SheetStages.settle(height, -3000f, heights))
        }
        listOf(210f, 600f, 910f).forEach { height ->
            assertEquals("up at $height", PanelDetent.HALF, SheetStages.settle(height, 3000f, heights))
        }
    }

    @Test
    fun aFlingGoesPastAStageTheFingerHasAlreadyCarriedTheCardOver() {
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(900f, -3000f, heights))
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(950f, 3000f, heights))
    }

    @Test
    fun aFlingMovesTheCardAlsoWhereTwoStagesAreEquallyTall() {
        // The half-open card needs all the room there is.
        val tall = heights(mediumContent = 1900f)
        assertEquals(PanelDetent.COLLAPSED, SheetStages.settle(1800f, -3000f, tall))
        assertEquals(1850f, tall.of(SheetStages.settle(300f, 3000f, tall)))
        // Nothing but the header fits below the fully open card.
        val low = SheetHeights(compact = 480f, medium = 480f, expanded = 800f)
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(490f, 3000f, low))
        assertEquals(480f, low.of(SheetStages.settle(700f, -3000f, low)))
    }

    @Test
    fun aTapOnTheHandleOpensTheCardAndHalfClosesAFullyOpenOne() {
        assertEquals(PanelDetent.HALF, SheetStages.tapped(PanelDetent.COLLAPSED, heights))
        assertEquals(PanelDetent.EXPANDED, SheetStages.tapped(PanelDetent.HALF, heights))
        assertEquals(PanelDetent.HALF, SheetStages.tapped(PanelDetent.EXPANDED, heights))
    }

    @Test
    fun aTapOnTheHandlePassesAStageThatLooksTheSame() {
        // In a low window the half-open card takes all the room, or all but a few pixels of it.
        listOf(SheetHeights(200f, 700f, 700f), SheetHeights(200f, 690f, 700f)).forEach { low ->
            assertEquals("$low", PanelDetent.COLLAPSED, SheetStages.tapped(PanelDetent.HALF, low))
            assertEquals("$low", PanelDetent.COLLAPSED, SheetStages.tapped(PanelDetent.EXPANDED, low))
            assertEquals("$low", PanelDetent.HALF, SheetStages.tapped(PanelDetent.COLLAPSED, low))
        }
        // Nothing but the header fits below the fully open card.
        assertEquals(PanelDetent.EXPANDED, SheetStages.tapped(PanelDetent.COLLAPSED, SheetHeights(480f, 480f, 800f)))
        assertEquals("nowhere to go", PanelDetent.HALF, SheetStages.tapped(PanelDetent.HALF, SheetHeights(350f, 350f, 350f)))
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
