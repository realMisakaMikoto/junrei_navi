package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is said while a route is planned again, and for how long when it could not be and the old one stays. */
class FailedRerouteTest {
    @Test
    fun `on a road the old route is missed until the user is back on it`() {
        val trip = testTrip(TravelMode.WALK, walkLeg("直行", to = "a"), walkLeg("直行", to = "b"))
        val engine = NavigationEngine(trip, NavigationProgress(trip.id)).also { it.start() }
        val besideTheWay = GeoPoint(35.001, 139.002)
        val onTheWay = GeoPoint(35.001, 139.0)

        val failedAt = engine.onLocation(besideTheWay, nowEpochMillis = 1_000L).progress
        assertNotNull(failedAt.offRouteSinceEpochMillis)
        assertTrue(isStillWithoutNewRoute(trip, failedAt, failedAt))
        assertTrue(isStillWithoutNewRoute(trip, failedAt, engine.onLocation(besideTheWay, nowEpochMillis = 40_000L).progress))

        val back = engine.onLocation(onTheWay, nowEpochMillis = 50_000L).progress
        assertFalse(isStillWithoutNewRoute(trip, failedAt, back))
        assertFalse("a route that fails after that is not worth a word", isStillWithoutNewRoute(trip, back, back))
    }

    @Test
    fun `on a road the word ends at the next place as well`() {
        val trip = testTrip(TravelMode.WALK, walkLeg("直行", to = "a"), walkLeg("直行", to = "b"))
        val failedAt = trip.updateAt(0, NavigationState.NAVIGATING).progress.copy(offRouteSinceEpochMillis = 1L)

        assertFalse(isStillWithoutNewRoute(trip, failedAt, failedAt.copy(legIndex = 1, completedPointIds = setOf("a"))))
        assertFalse(isStillWithoutNewRoute(trip, failedAt, failedAt.copy(state = NavigationState.COMPLETED)))
    }

    @Test
    fun `the way to a start left out is missed on the old route as well, until a place is reached`() {
        listOf(TravelMode.WALK, TravelMode.TRANSIT).forEach { mode ->
            val trip = tripFromAPlace(mode)
            val failedAt = NavigationProgress(trip.id, state = NavigationState.NAVIGATING, isStartAStop = true)

            assertTrue("$mode", isStillWithoutNewRoute(trip, failedAt, failedAt.copy(legIndex = 1)))
            val cameBy = failedAt.copy(completedPointIds = setOf("start"), isStartAStop = false)
            assertFalse("$mode", isStillWithoutNewRoute(trip, failedAt, cameBy))
            assertFalse("$mode", isStillWithoutNewRoute(trip, failedAt, failedAt.copy(completedPointIds = setOf("a"))))
        }
    }

    @Test
    fun `what is said names the start as long as nothing leads there`() {
        val leftOut = NavigationProgress("trip", state = NavigationState.NAVIGATING, isStartAStop = true)
        listOf(TravelMode.WALK, TravelMode.TRANSIT).forEach { mode ->
            val trip = tripFromAPlace(mode)
            assertEquals("正在规划去 start 的路线", reroutingWords(trip, leftOut))
            assertEquals("还没到 start，去那里的路线没能规划出来，先按原来的路线走", rerouteFailedWords(trip, leftOut))
            assertEquals(NavigationMessageCopy.REROUTE_FAILED, rerouteFailedWords(trip, leftOut.copy(completedPointIds = setOf("start"))))
        }
        assertEquals(NavigationCopy.REROUTING, reroutingWords(tripFromAPlace(TravelMode.WALK), NavigationProgress("trip")))
        assertEquals(NavigationCopy.REPLANNING, reroutingWords(tripFromAPlace(TravelMode.TRANSIT), null))
    }

    /** It begins at a place called "start" and leads to a and b. */
    private fun tripFromAPlace(mode: TravelMode): TourPlan {
        val trip = testTrip(mode, walkLeg(to = "a"), walkLeg(to = "b"))
        val start = PilgrimagePoint("start", "start", requireNotNull(trip.initialStart))
        return trip.copy(selectedPoints = listOf(start) + trip.selectedPoints, orderedPoints = listOf(start) + trip.orderedPoints)
    }

    @Test
    fun `on a transit trip old times are missed until the next part of the way`() {
        val trip = testTrip(TravelMode.TRANSIT, walkLeg(), rideLeg(ride("1 号线")), walkLeg(to = "a"), walkLeg(to = "b"))
        fun at(legIndex: Int, state: NavigationState, reached: Set<String> = emptySet()) =
            trip.updateAt(legIndex, state, reached = reached).progress

        // Without a network the answer comes at once, while the user still leaves the leg before.
        val missedTheRide = at(0, NavigationState.NEXT_STOP)
        assertTrue(isStillWithoutNewRoute(trip, missedTheRide, at(1, NavigationState.NAVIGATING)))
        assertFalse(isStillWithoutNewRoute(trip, missedTheRide, at(1, NavigationState.NEXT_STOP)))

        val onTheRide = at(1, NavigationState.NAVIGATING)
        assertTrue(isStillWithoutNewRoute(trip, onTheRide, onTheRide))
        assertFalse(isStillWithoutNewRoute(trip, onTheRide, at(2, NavigationState.NAVIGATING)))
        assertFalse(isStillWithoutNewRoute(trip, at(2, NavigationState.NAVIGATING), at(2, NavigationState.DWELLING, setOf("a"))))
    }
}
