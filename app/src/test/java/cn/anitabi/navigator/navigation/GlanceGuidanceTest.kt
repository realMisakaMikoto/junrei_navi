package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.R
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.navigation.RideProgress
import cn.anitabi.navigator.ui.navigation.PlaceClock
import org.junit.Assert.*
import org.junit.Test

class GlanceGuidanceTest {
    private val route = testTrip(TravelMode.TRANSIT).copy(legs = listOf(rideLeg(
        ride("8 号线", "沈杜公路", "西藏北路", "人民广场").copy(departureEntrance = "4 号口", arrivalExit = "19 号口"),
    )))
    private val step = route.updateAt(0, NavigationState.NAVIGATING).progress
    private val nav = NavigationRuntimeState(plan = route, progress = step, isRunning = true)

    @Test fun stationAndExitFollowTheCurrentRide() {
        val pos = RideProgress(0, 1, 3, true)
        fun display(point: RideProgress) = glanceGuidance(route, nav.copy(rideProgress = point), "地铁", PlaceClock())!!
        assertEquals("2站", display(pos).chip)
        assertTrue(display(pos).words.contains("人民广场 · 从 19 号口 出站"))
        assertEquals("下站下车", display(pos.copy(stop = 2)).chip)
        assertTrue(display(pos.copy(onBoard = false)).words.contains("西藏北路 · 从 4 号口 进站"))
        assertFalse(display(pos.copy(locating = true)).words.contains("还剩"))
        assertEquals("约2站", display(pos.copy(estimated = true)).chip)
    }

    @Test fun keepStreetDirectionOnlyWhenKnown() {
        val walk = testTrip(TravelMode.WALK, walkLeg())
        val reading = nav.copy(plan = walk, guidance = Guidance(TurnKind.RIGHT, "右转", 80.0))
        fun display(state: NavigationRuntimeState) = glanceGuidance(walk, state, "直行", PlaceClock())
        assertEquals("80m", display(reading)?.chip)
        assertEquals(R.drawable.ic_glance_right, display(reading)?.icon)
        val left = reading.copy(guidance = Guidance(TurnKind.LEFT, "左转", 24.0))
        assertEquals("24m", display(left)?.chip)
        assertEquals(R.drawable.ic_glance_left, display(left)?.icon)
        assertEquals("1.2km", display(left.copy(guidance = Guidance(TurnKind.LEFT, "左转", 1200.0)))?.chip)
        assertNotEquals(display(left)?.icon, display(left.copy(isLocationStale = true))?.icon)
        assertEquals(TurnKind.entries.size, TurnKind.entries.map { it.turnIcon() }.distinct().size)
        assertTrue(display(reading)!!.action.endsWith("后右转"))
        assertEquals("定位中", display(reading.copy(isLocationStale = true))?.chip)
        assertNull(display(reading.copy(isRunning = false)))
        assertNull(display(reading.copy(progress = step.copy(isPaused = true))))
        assertNull(display(reading.copy(progress = step.copy(state = NavigationState.DWELLING))))
    }

    @Test fun stationGatesOnlyFollowAdjacentWalks() {
        val walk = walkLeg().copy(destinationPointId = null)
        val trip = route.copy(legs = listOf(walk, route.legs.first().copy(destinationPointId = null),
            walk.copy(destinationPointId = "visit"), walk))
        fun show(index: Int): String = glanceGuidance(trip, nav.copy(plan = trip, progress = step.copy(legIndex = index)),
            "步行", PlaceClock())!!.words
        assertTrue("4 号口" in show(0))
        assertFalse("19 号口" in show(0))
        assertTrue("19 号口" in show(2))
        assertTrue("号口" !in show(3))
        assertTrue("4 号口" in navigationSentence(trip, trip.updateAt(0, NavigationState.NAVIGATING)).spoken.orEmpty())
    }
}
