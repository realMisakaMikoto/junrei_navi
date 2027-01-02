package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.ui.search.SearchUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapSelectionCopyTest {
    @Test fun aStationDoesNotBecomeAnExtraFrame() {
        val ids = (1..10).mapTo(linkedSetOf()) { "42::$it" }
        val state = SearchUiState(selectedPointIds = ids + "-1::station", linkedRoute = true)
        val total = state.selectedPointIds.size
        assertEquals(1, state.personalCount)
        assertEquals("10 个镜头，另有 1 个自选地点", TripCopy.count(total, state.personalCount))
        assertEquals("当天路线 · 10 镜头 + 1 自选", TripCopy.pill(total, state.personalCount, true))
        assertTrue(TripCopy.clearBody(total, state.personalCount, true).contains("10 个镜头，另有 1 个自选地点"))
        assertEquals("10 个镜头", TripCopy.count(ids.size))
        assertEquals("1 个自选地点", TripCopy.count(1, 1))
        assertTrue(TripCopy.clearBody(1).contains("选点草稿"))
        assertTrue(TripCopy.clearBody(1).contains("已保存的行程"))
    }
}
