package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.sheet.SheetInsets
import org.junit.Assert.assertEquals
import org.junit.Test

/** The followed user and a fitted route have to stay in the part of the map that nothing covers. */
class GuidanceMapPaddingTest {
    @Test
    fun `a phone on its side keeps the map clear of the bars on both sides`() {
        val insets = SheetInsets(liveBottom = 0.dp, settledBottom = 0.dp, start = 408.dp, expanded = false, end = 48.dp)

        assertEquals(PaddingValues(start = 408.dp, top = 88.dp, end = 48.dp, bottom = 0.dp), guidanceMapPadding(insets, 88.dp))
    }

    @Test
    fun `an upright phone keeps it clear of the banner and of the card where it has come to rest`() {
        val insets = SheetInsets(liveBottom = 300.dp, settledBottom = 180.dp, start = 0.dp, expanded = false)

        assertEquals(PaddingValues(top = 88.dp, bottom = 180.dp), guidanceMapPadding(insets, 88.dp))
    }
}
