package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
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

    private fun trip(endPolicy: EndPolicy): TourPlan {
        val places = listOf("a", "b").map { PilgrimagePoint(it, it, GeoPoint(35.0, 139.0)) }
        return TourPlan(
            id = "trip", anime = Anime(1, "作品"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
            mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = endPolicy, estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
        )
    }
}
