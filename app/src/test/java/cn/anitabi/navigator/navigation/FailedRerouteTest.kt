package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** For how long the card says that a route could not be planned again and the old one stays. */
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
