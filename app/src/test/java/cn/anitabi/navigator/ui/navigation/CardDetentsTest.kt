package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.SaverScope
import cn.anitabi.navigator.ui.discovery.PanelDetent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How far the user has opened the card, for as long as that is what they want. */
class CardDetentsTest {
    @Test
    fun `a page made anew has the card as the user left it, for the same trip alone`() {
        val left = mapOf(
            cardMoment(NavigationKind.ROAD, isInHand = true, isLow = false) to PanelDetent.EXPANDED,
            cardMoment(NavigationKind.AT_STOP, isInHand = true, isLow = false) to PanelDetent.COLLAPSED,
        )
        val saved = with(cardDetentsSaver("tour")) { SaverScope { true }.save(mutableStateMapOf(*left.toList().toTypedArray())) }

        assertEquals(left, cardDetentsSaver("tour").restore(requireNotNull(saved))?.toMap())
        assertNull("another trip began meanwhile", cardDetentsSaver("other").restore(saved))
        val untouched = with(cardDetentsSaver("tour")) { SaverScope { true }.save(mutableStateMapOf()) }
        assertEquals(emptyMap<String, PanelDetent>(), cardDetentsSaver("tour").restore(requireNotNull(untouched))?.toMap())
    }
}
