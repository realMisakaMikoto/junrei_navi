package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRecoveryTest {
    @Test
    fun `a trip leads on until every place is reached and to its start after that`() {
        val trip = trip(EndPolicy.OPEN)

        assertTrue(trip.hasWayLeft(emptySet()))
        assertTrue(trip.hasWayLeft(setOf("a")))
        assertFalse(trip.hasWayLeft(setOf("a", "b")))
        assertFalse(trip.copy(endPolicy = EndPolicy.FIXED).hasWayLeft(setOf("a", "b")))
        assertTrue(trip.copy(endPolicy = EndPolicy.RETURN_TO_START).hasWayLeft(setOf("a", "b")))
    }

    @Test
    fun `a trip stopped on the way is planned as before and keeps what was reached`() {
        val trip = trip(EndPolicy.OPEN)
        val onTheWay = NavigationProgress(
            tourId = trip.id, legIndex = 3, stepIndex = 2, completedPointIds = setOf("a"), state = NavigationState.NAVIGATING,
            offRouteSinceEpochMillis = 123L, lastRerouteEpochMillis = 100L,
        )
        val planned = onTheWay.copy(state = NavigationState.PLANNED, offRouteSinceEpochMillis = null)

        assertEquals(planned, trip.stoppedAt(onTheWay))
        assertEquals("Stopping twice changes nothing", planned, trip.stoppedAt(planned))
        val staying = onTheWay.copy(state = NavigationState.DWELLING, dwellingUntilEpochMillis = 900L)
        assertEquals("The stay does not go on by itself", planned, trip.stoppedAt(staying))
    }

    @Test
    fun `a trip stopped at its last place is over, unless it still leads back`() {
        val lastStay = NavigationProgress(
            tourId = "trip", legIndex = 1, completedPointIds = setOf("a", "b"), state = NavigationState.DWELLING,
            dwellingUntilEpochMillis = 900L,
        )

        val over = trip(EndPolicy.OPEN).stoppedAt(lastStay)
        assertEquals(lastStay.copy(state = NavigationState.COMPLETED, dwellingUntilEpochMillis = null), over)
        assertEquals(NavigationState.PLANNED, trip(EndPolicy.RETURN_TO_START).stoppedAt(lastStay).state)
    }

    @Test
    fun `a map app leads to the next place when the way on from a stay could not be planned`() {
        // The app was started again during the stay at a, so no route is known, and none was found.
        val staying = NavigationProgress(
            "trip", completedPointIds = setOf("a"), state = NavigationState.DWELLING, dwellingUntilEpochMillis = 900L,
        )
        val stayIsOver = staying.copy(state = NavigationState.NEXT_STOP, dwellingUntilEpochMillis = null)

        listOf(listOf("a", "b"), listOf("a", "b", "c")).forEach { places ->
            listOf(staying, stayIsOver).forEach { reached ->
                val (external, continued) = trip(EndPolicy.OPEN, places).continuedInMapApp(reached)
                val engine = ExternalMapEngine(external)
                val opened = engine.onTick(engine.start(ExternalTripState(continued)), 2_000L, 2_000L).progress

                assertEquals("$places $reached", NavigationState.NAVIGATING, opened.state)
                assertEquals("$places $reached", "b", external.legs[opened.legIndex].destinationPointId)
                assertEquals("$places $reached", setOf("a"), opened.completedPointIds)
            }
        }
    }

    @Test
    fun `a place the user was just told they are at counts, although its stay has not begun`() {
        val trip = trip(EndPolicy.OPEN).copy(legs = listOf(leg(to = "a"), leg(to = "b")))
        val arriving = NavigationProgress(tourId = trip.id, legIndex = 0, state = NavigationState.ARRIVING)

        val afterTheFirst = arriving.copy(completedPointIds = setOf("a"), state = NavigationState.PLANNED)
        assertEquals(afterTheFirst, trip.stoppedAt(arriving))
        val over = afterTheFirst.copy(legIndex = 1, completedPointIds = setOf("a", "b"), state = NavigationState.COMPLETED)
        assertEquals(over, trip.stoppedAt(arriving.copy(legIndex = 1, completedPointIds = setOf("a"))))
    }

    @Test
    fun `a round trip is over as soon as its last leg is walked, and not before`() {
        val trip = trip(EndPolicy.RETURN_TO_START).copy(legs = listOf(leg(to = "a"), leg(to = "b"), leg(to = null)))
        fun stoppedOn(leg: Int, state: NavigationState, plan: TourPlan = trip) = plan.stoppedAt(
            NavigationProgress(tourId = plan.id, legIndex = leg, completedPointIds = setOf("a", "b"), state = state),
        ).state

        assertEquals(NavigationState.COMPLETED, stoppedOn(leg = 2, NavigationState.ARRIVING))
        assertEquals(NavigationState.COMPLETED, stoppedOn(leg = 2, NavigationState.NEXT_STOP))
        assertEquals(NavigationState.PLANNED, stoppedOn(leg = 2, NavigationState.NAVIGATING))
        assertEquals(NavigationState.PLANNED, stoppedOn(leg = 1, NavigationState.NEXT_STOP))
        val waiting = trip.copy(legs = emptyList())
        assertEquals("its way back is still looked up", NavigationState.PLANNED, stoppedOn(leg = -1, NavigationState.NEXT_STOP, waiting))
    }

    @Test
    fun `a trip that is over stays as it ended`() {
        listOf(NavigationState.COMPLETED, NavigationState.ENDED).forEach { state ->
            val ended = NavigationProgress(tourId = "trip", completedPointIds = setOf("a"), state = state)

            assertSame(ended, trip(EndPolicy.OPEN).stoppedAt(ended))
        }
    }

    @Test
    fun `a trip in a map app is stopped by the rules of its own guidance`() {
        val trip = trip(EndPolicy.OPEN).forExternalMap()
        val paused = NavigationProgress(
            tourId = trip.id, legIndex = 0, completedPointIds = setOf("a"), state = NavigationState.DWELLING, isPaused = true,
            pausedAtEpochMillis = 500L, dwellingUntilEpochMillis = 900L,
        )

        val planned = NavigationProgress(tourId = trip.id, legIndex = 1, completedPointIds = setOf("a"))
        assertEquals(planned, trip.stoppedAt(paused))
        val everyPlace = setOf("a", "b")
        val over = NavigationProgress(tourId = trip.id, legIndex = 1, completedPointIds = everyPlace, state = NavigationState.COMPLETED)
        assertEquals(over, trip.stoppedAt(paused.copy(legIndex = 1, completedPointIds = everyPlace)))
    }

    private fun leg(to: String?) = TourLeg(
        from = GeoPoint(35.0, 139.0), to = GeoPoint(35.0, 139.0), mode = TravelMode.WALK, geometry = emptyList(), steps = emptyList(),
        distanceMeters = 0.0, durationSeconds = 0.0, source = "TEST_ONLY", destinationPointId = to,
    )

    private fun trip(endPolicy: EndPolicy, ids: List<String> = listOf("a", "b")): TourPlan {
        val places = ids.map { PilgrimagePoint(it, it, GeoPoint(35.0, 139.0)) }
        return TourPlan(
            id = "trip", anime = Anime(1, "作品"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
            mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = endPolicy, estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
        )
    }
}
