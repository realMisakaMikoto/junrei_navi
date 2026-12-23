package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.assertIsWhole
import cn.anitabi.navigator.ui.setContentIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The list of places on the navigation card and on the pages of saved trips. */
class TripStopListTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun theListSaysWhereTheTripBeginsAndThatItLeadsBack() {
        composeRule.setContentIn(360.dp, 760.dp, fontScale = 2f) {
            TripStopList(PLACES, completedIds = emptySet(), ends = TripEnds(start = START, back = BACK))
        }
        val rows = listOf(START, PLACES[0].name, PLACES[1].name, BACK).map { words ->
            composeRule.onNodeWithText(words, useUnmergedTree = true).assertIsWhole().getUnclippedBoundsInRoot()
        }
        assertEquals("From where it begins to where it ends", rows.sortedBy { it.top }, rows)
    }

    @Test
    fun aTripFromPlaceToPlaceHasNoOtherRows() {
        composeRule.setContentIn(360.dp, 760.dp) { TripStopList(PLACES, completedIds = emptySet(), ends = TripEnds()) }
        val first = composeRule.onNodeWithText(PLACES[0].name, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("The list begins with its first place", first.top < 48.dp)
        listOf(START, BACK).forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
    }

    private companion object {
        const val START = "当前位置"
        const val BACK = "回到出发点"
        val PLACES = listOf(
            PilgrimagePoint("a", "合成咖啡馆", GeoPoint(1.0, 1.0)),
            PilgrimagePoint("b", "合成展望台", GeoPoint(1.1, 1.1)),
        )
    }
}
