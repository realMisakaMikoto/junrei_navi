package cn.anitabi.navigator.ui.sheet

import cn.anitabi.navigator.ui.discovery.PanelDetent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetStagesTest {
    private val heights: SheetHeights = heights(mediumContent = 400f)

    private fun heights(container: Float = 2000f, compactContent: Float = 200f, mediumContent: Float) =
        SheetStages.heights(container, compactContent, mediumContent, mediumRatio = 0.46f, topGap = 150f)

    private fun slowDrag(from: Float, to: Float, heights: SheetHeights = this.heights) =
        SheetStages.settle(from, to, velocity = 0f, heights, density = 1f)

    /** A quick swipe that began a moment before the card reached [height]. */
    private fun fling(height: Float, velocity: Float, heights: SheetHeights = this.heights) =
        SheetStages.settle(from = height, height, velocity, heights, density = 1f)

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
    fun aSlowDragGoesOnTheWayItWentOnceItHasCarriedTheCardFarEnough() {
        val enough = SheetStages.CARRIED_DP
        assertEquals("up", PanelDetent.EXPANDED, slowDrag(from = 920f, to = 920f + enough))
        assertEquals("down", PanelDetent.COLLAPSED, slowDrag(from = 920f, to = 920f - enough))
        assertEquals("from the smallest one", PanelDetent.HALF, slowDrag(from = 200f, to = 200f + enough))
        assertEquals("from the tallest one", PanelDetent.HALF, slowDrag(from = 1850f, to = 1850f - enough))
        assertEquals("past the half-open one", PanelDetent.HALF, slowDrag(from = 1850f, to = 800f))
        assertEquals("nearly all the way", PanelDetent.COLLAPSED, slowDrag(from = 1850f, to = 300f))
    }

    @Test
    fun aShortSlowDragSpringsBack() {
        listOf(200f to PanelDetent.COLLAPSED, 920f to PanelDetent.HALF, 1850f to PanelDetent.EXPANDED).forEach { (height, stage) ->
            assertEquals("up from $height", stage, slowDrag(from = height, to = height + 50f))
            assertEquals("down from $height", stage, slowDrag(from = height, to = height - 50f))
        }
    }

    @Test
    fun aCardCaughtOnItsWayGoesWhereTheFingerTakesIt() {
        assertEquals(PanelDetent.EXPANDED, slowDrag(from = 1_000f, to = 1_100f))
        assertEquals(PanelDetent.HALF, slowDrag(from = 1_100f, to = 1_000f))
        assertEquals("just held", PanelDetent.HALF, slowDrag(from = 1_100f, to = 1_100f))
    }

    @Test
    fun aSlowDragEndsAtAStageThatLooksDifferentWhereThereIsOne() {
        // In a low window the half-open card takes all but a few pixels of the room.
        val low = SheetHeights(compact = 200f, medium = 690f, expanded = 700f)
        assertEquals(PanelDetent.COLLAPSED, slowDrag(from = 700f, to = 600f, low))
        // Nothing but the header fits below the fully open card.
        assertEquals(480f, low.copy(compact = 480f, medium = 480f).let { it.of(slowDrag(from = 700f, to = 600f, it)) })
        assertEquals("nowhere to go", 350f, SheetHeights(350f, 350f, 350f).let { it.of(slowDrag(from = 350f, to = 250f, it)) })
    }

    @Test
    fun whatIsEnoughGoesByTheDensityOfTheScreen() {
        val to = 920f + SheetStages.CARRIED_DP
        assertEquals(PanelDetent.HALF, SheetStages.settle(920f, to, 0f, heights, density = 3f))
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(920f, 930f, SheetStages.FLING_DP, heights, density = 1f))
        assertEquals(PanelDetent.HALF, SheetStages.settle(920f, 930f, SheetStages.FLING_DP, heights, density = 3f))
    }

    @Test
    fun flingMovesOneStageInItsDirection() {
        assertEquals(PanelDetent.EXPANDED, fling(950f, 3000f))
        assertEquals(PanelDetent.COLLAPSED, fling(900f, -3000f))
        assertEquals(PanelDetent.COLLAPSED, fling(210f, -3000f))
        assertEquals(PanelDetent.EXPANDED, fling(1840f, 3000f))
    }

    @Test
    fun aFingerThatTurnsRoundAtTheEndSaysWhereTheCardGoes() {
        assertEquals(PanelDetent.HALF, SheetStages.settle(from = 920f, height = 1_300f, velocity = -3000f, heights, density = 1f))
        assertEquals(PanelDetent.EXPANDED, SheetStages.settle(from = 1850f, height = 1_300f, velocity = 3000f, heights, density = 1f))
    }

    @Test
    fun aFlingStopsAtTheNextStageHoweverFarTheFingerCarriedTheCard() {
        listOf(1840f, 1300f, 930f).forEach { height ->
            assertEquals("down at $height", PanelDetent.HALF, fling(height, -3000f))
        }
        listOf(210f, 600f, 910f).forEach { height ->
            assertEquals("up at $height", PanelDetent.HALF, fling(height, 3000f))
        }
    }

    @Test
    fun aFlingMovesTheCardAlsoWhereTwoStagesAreEquallyTall() {
        // The half-open card needs all the room there is.
        val tall = heights(mediumContent = 1900f)
        assertEquals(PanelDetent.COLLAPSED, fling(1800f, -3000f, tall))
        assertEquals(1850f, tall.of(fling(300f, 3000f, tall)))
        // Nothing but the header fits below the fully open card.
        val low = SheetHeights(compact = 480f, medium = 480f, expanded = 800f)
        assertEquals(PanelDetent.EXPANDED, fling(490f, 3000f, low))
        assertEquals(480f, low.of(fling(700f, -3000f, low)))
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
