package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.map.MapGuidance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the buttons on the map ask of it. */
class NavigationMapGuidanceTest {
    private val plan = with(NavigationFixtures) { plan(legs = listOf(leg(start, a, a.id), leg(a, b, b.id))) }
    private val onTheWay = NavigationFixtures.running(plan, NavigationState.NAVIGATING)
        .copy(currentLocation = GeoPoint(1.0, 1.0))

    @Test
    fun `asking for the whole way once more is a request of its own`() {
        val map = GuidanceMapState(GuidanceView.FOLLOW)
        assertFalse(map.isAway)
        map.showOverview()
        val first = guidance(map)
        assertEquals(GuidanceView.OVERVIEW, first.view)
        assertTrue(map.isAway)
        map.showOverview()
        assertEquals(GuidanceView.OVERVIEW, map.view)
        assertNotEquals("The map has to notice it", first, guidance(map))
    }

    private fun guidance(map: GuidanceMapState): MapGuidance =
        mapGuidance(plan, onTheWay, NavigationKind.ROAD, map.view, isHeadingUp = true, map.overviewRequest)
}
