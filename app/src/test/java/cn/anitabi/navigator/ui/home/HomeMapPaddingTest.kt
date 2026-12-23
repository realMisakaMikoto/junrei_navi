package cn.anitabi.navigator.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.sheet.SheetInsets
import org.junit.Assert.assertEquals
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
}
