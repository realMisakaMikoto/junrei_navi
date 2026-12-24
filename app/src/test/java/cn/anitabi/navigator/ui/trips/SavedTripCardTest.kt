package cn.anitabi.navigator.ui.trips

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.navigation.CardPlace
import cn.anitabi.navigator.ui.navigation.isTooLowForFooter
import cn.anitabi.navigator.ui.sheet.LIST_PEEK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the buttons of a saved trip stand. */
class SavedTripCardTest {
    private class Window(val name: String, val height: Dp, val fontScale: Float = 1f)

    @Test
    fun theyStayAtTheFootOfTheCardWhereverTheyFit() {
        listOf(
            Window("a phone on its side", 360.dp),
            Window("half a split screen", 370.dp),
            Window("a phone in the largest text", 780.dp, fontScale = 2f),
        ).forEach { window ->
            assertFalse(window.name, isTooLowForTripButtons(window.height, window.fontScale))
            val slots = slotsIn(window)
            assertNotNull(window.name, slots.footer)
            assertEquals(window.name, LIST_PEEK, slots.leastBody)
        }
    }

    @Test
    fun theyScrollWithThePlacesWhereTheyWouldLeaveThemNoRoom() {
        listOf(
            Window("the smaller part of a split screen", 273.dp),
            Window("a phone on its side in large text", 411.dp, fontScale = 1.3f),
            Window("half a split screen in the largest text", 440.dp, fontScale = 2f),
        ).forEach { window ->
            assertTrue(window.name, isTooLowForTripButtons(window.height, window.fontScale))
            CardPlace.entries.forEach { place ->
                val slots = slotsIn(window, place)
                assertNull(window.name, slots.footer)
                assertTrue("${window.name}: a row is seen below them", slots.leastBody >= LIST_PEEK * 2)
            }
        }
    }

    /** The button that goes on with the trip is the lowest, and below the edge of the card nobody could get at it. */
    @Test
    fun aSmallPhoneInTheLargestTextHasNoRoomForANoteAboveThem() {
        assertTrue(isTooLowForTripButtons(640.dp, 2f))
        assertFalse("without a note they would fit", isTooLowForFooter(640.dp, 2f))
    }

    @Test
    fun aTripThatIsNotThereNeedsNoRoomForButtons() {
        listOf(Window("low", 360.dp, fontScale = 2f), Window("high", 780.dp)).forEach { window ->
            val slots = slotsIn(window, buttons = null)
            assertNull(window.name, slots.footer)
            assertEquals(window.name, LIST_PEEK, slots.leastBody)
        }
    }

    private fun slotsIn(
        window: Window,
        place: CardPlace = CardPlace.BELOW_MAP,
        buttons: (@Composable () -> Unit)? = {},
    ) = savedTripSlots(place, window.height, window.fontScale, header = {}, buttons, body = {})
}
