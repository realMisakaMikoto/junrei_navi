package cn.anitabi.navigator.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.sheet.SheetInsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapPaddingTest {
    @Test
    fun `the map keeps clear of the card and of what stands at both of its sides`() {
        // A phone on its side: a cutout at the start, the three buttons at the end.
        val insets = SheetInsets(liveBottom = 500.dp, settledBottom = 300.dp, start = 24.dp, expanded = false, end = 48.dp)
        assertEquals(
            "The card counts as high as it last stood still",
            DiscoveryMapPadding(left = 48, top = 60, right = 96, bottom = 600),
            homeMapPadding(insets, statusBarPx = 60, Density(2f)),
        )
    }

    @Test
    fun `showing tabs shifts both card heights without moving the map or settling a drag`() {
        val rest = SheetInsets(300.dp, 300.dp, 42.dp, false, "search", 18.dp)
        assertEquals(rest, rest.aboveTabs(0.dp))
        val withTabs = rest.aboveTabs(74.dp)
        assertTrue(withTabs.isAtRestFor("search"))
        assertEquals(DiscoveryMapPadding(84, 60, 36, 748), homeMapPadding(withTabs, 60, Density(2f)))
        val moving = rest.copy(liveBottom = 400.dp).aboveTabs(74.dp)
        assertFalse(moving.isAtRestFor("search"))
        assertEquals(474.dp, moving.liveBottom)
        assertEquals(withTabs.settledBottom, moving.settledBottom)
    }

    @Test
    fun `the map waits for a card that has not got to where it is going`() {
        val rest = SheetInsets(liveBottom = 300.dp, settledBottom = 300.dp, start = 0.dp, expanded = false, settledKey = "overview")
        assertTrue(rest.isAtRestFor("overview"))
        assertFalse("It stands still for another layer", rest.isAtRestFor("trips"))
        assertFalse("It is on its way again", rest.copy(liveBottom = 340.dp).isAtRestFor("overview"))
    }
}
