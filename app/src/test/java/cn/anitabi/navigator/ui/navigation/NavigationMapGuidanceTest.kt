package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.map.MapGuidance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the buttons on the map ask of it. */
class NavigationMapGuidanceTest {
    @Test
    fun baiduLegsUseTheSameCameraAsOtherRoutes() {
        val leg = plan.legs.first()
        for (mode in listOf(TravelMode.WALK, TravelMode.BIKE, TravelMode.DRIVE)) {
            val original = plan.copy(mode = mode)
            val ordinary = onTheWay.copy(plan = original)
            for (first in listOf(leg.copy(provider = MapProvider.BAIDU), leg.copy(source = "Baidu transit"))) {
                val mixed = original.copy(legs = listOf(first, plan.legs.last()))
                val state = ordinary.copy(plan = mixed)
                assertTrue(canTurnMap(mixed, state, NavigationKind.ROAD, java.time.Instant.EPOCH))
                for (up in listOf(false, true)) {
                    val follow = mapGuidance(mixed, state, NavigationKind.ROAD, GuidanceView.FOLLOW, up)
                    val reference = mapGuidance(original, ordinary, NavigationKind.ROAD, GuidanceView.FOLLOW, up)
                    assertEquals(reference.framing, follow.framing)
                    assertEquals(up, follow.framing.isHeadingUp)
                }
            }
        }
    }

    private val plan = with(NavigationFixtures) { plan(legs = listOf(leg(start, a, a.id), leg(a, b, b.id))) }
    private val onTheWay = NavigationFixtures.running(plan, NavigationState.NAVIGATING)
        .copy(currentLocation = GeoPoint(1.0, 1.0))

    @Test fun navigationSurvivesFreeLookOverviewAndWaitingForLocationButEndsWithTheTrip() {
        for (view in GuidanceView.entries) {
            fun active(state: NavigationRuntimeState) =
                mapGuidance(plan, state, NavigationKind.ROAD, view, isHeadingUp = false).navigating
            assertTrue(active(onTheWay))
            assertTrue(active(onTheWay.copy(currentLocation = null)))
            assertTrue(active(onTheWay.copy(isPreparing = true, isRunning = false)))
            assertFalse(active(onTheWay.copy(isRunning = false)))
            assertFalse(active(onTheWay.copy(progress = onTheWay.progress!!.copy(state = NavigationState.COMPLETED))))
        }
    }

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

    @Test
    fun `turning the phone leaves the map where the user has moved it, until the next part of the trip`() {
        val onTheRoad = guidanceMapSaver("road", GuidanceView.FOLLOW)
        val moved = GuidanceMapState(GuidanceView.FOLLOW).apply { movedByUser() }
        val saved = requireNotNull(with(onTheRoad) { SaverScope { true }.save(moved) })
        val again = requireNotNull(onTheRoad.restore(saved))
        assertEquals(GuidanceView.FREE, again.view)
        assertTrue("The way back to the user is offered as before", again.isAway)
        assertTrue("and it still comes back by itself", again.returnsByItself)

        assertNull("the trip has gone on in the meantime", guidanceMapSaver("place", GuidanceView.OVERVIEW).restore(saved))
        assertNull("saved by another version of the app", onTheRoad.restore(arrayListOf("road", "SIDEWAYS")))
    }

    @Test
    fun `no place of the whole way lies under a button or the way back to the user`() {
        // A button or a pill is 48 high and 12 away from its edge; a marker is 32 wide.
        val besideThem = (12 + 48 + 32 / 2).dp
        val onTheRoad = margins(NavigationKind.ROAD, onTheWay)
        assertTrue("The buttons", onTheRoad.calculateEndPadding(LayoutDirection.Ltr) >= besideThem)
        assertTrue("回到我的位置", onTheRoad.calculateBottomPadding() >= besideThem)

        val edge = onTheRoad.calculateStartPadding(LayoutDirection.Ltr)
        assertEquals(edge, onTheRoad.calculateTopPadding())
        assertTrue(edge < besideThem)
        val atPlace = margins(NavigationKind.AT_STOP, onTheWay)
        assertEquals("There the map opens on the way, so nothing leads back from it", edge, atPlace.calculateBottomPadding())
        val nowhere = margins(NavigationKind.ROAD, onTheWay.copy(currentLocation = null))
        assertEquals("Without a position there is nobody to come back to", edge, nowhere.calculateBottomPadding())
    }

    @Test
    fun `a trip that gets ready is shown as it will be on the way`() {
        val onTheLastLeg = onTheWay.copy(progress = onTheWay.progress?.copy(legIndex = 1))
        val gettingReady = onTheLastLeg.copy(isRunning = false, isPreparing = true)
        val shown = wholeWay(NavigationKind.ROAD, onTheLastLeg)
        assertEquals("The map would move once more when it begins", shown, wholeWay(NavigationKind.ROAD, gettingReady))
        assertEquals("What is behind the user is not in the way that is left", 1..1, shown.overviewLegs)
    }

    private fun margins(kind: NavigationKind, state: NavigationRuntimeState): PaddingValues = wholeWay(kind, state).overviewMargins

    private fun wholeWay(kind: NavigationKind, state: NavigationRuntimeState): MapGuidance =
        mapGuidance(plan, state, kind, GuidanceView.OVERVIEW, isHeadingUp = true)

    private fun guidance(map: GuidanceMapState): MapGuidance =
        mapGuidance(plan, onTheWay, NavigationKind.ROAD, map.view, isHeadingUp = true, map.overviewRequest)
}
