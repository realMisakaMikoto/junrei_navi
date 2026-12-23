package cn.anitabi.navigator.ui.sheet

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetLayoutTest {
    @Test fun `a phone held upright keeps the card below the map`() = assertFalse(isSidePanel(411.dp, 891.dp))

    @Test fun `a phone on its side has the card beside the map`() = assertTrue(isSidePanel(891.dp, 411.dp))

    @Test fun `half a split screen is too narrow for both`() = assertFalse(isSidePanel(411.dp, 360.dp))

    @Test fun `a wide window has the card beside the map even when it is high`() = assertTrue(isSidePanel(900.dp, 1200.dp))

    @Test fun `the map keeps clear of the card and of the bars on both sides`() = assertEquals(
        PaddingValues(start = 428.dp, end = 48.dp, bottom = 24.dp),
        SheetInsets(liveBottom = 24.dp, settledBottom = 24.dp, start = 428.dp, expanded = false, end = 48.dp).mapPadding,
    )
}
