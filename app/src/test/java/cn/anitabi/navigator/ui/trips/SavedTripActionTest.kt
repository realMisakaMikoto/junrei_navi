package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.PlannerDraftState
import cn.anitabi.navigator.data.repository.SavedTour
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedTripActionTest {
    private val stops = listOf("a", "b", "c").map { PilgrimagePoint(it, "S-$it", GeoPoint(1.0, it.first().code.toDouble())) }
    private val plan = TourPlan(
        id = "t", anime = Anime(7, "W7"), selectedPoints = stops, orderedPoints = stops,
        legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
        endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(),
    )

    private fun stored(state: NavigationState, completed: Set<String>) =
        StoredTourV2.from(plan, NavigationProgress("t", completedPointIds = completed, state = state))

    @Test
    fun aTripStoppedPartWayGoesOnFromWhereItWas() {
        // "结束" saves the trip as planned and keeps the places reached.
        assertTrue(canContinueTrip(stored(NavigationState.PLANNED, setOf("a"))))
        // Started from the first place and stopped before the next: nothing reached yet.
        assertFalse(canContinueTrip(stored(NavigationState.PLANNED, setOf("a")).copy(startPointId = "a")))
        // Under way when the app was closed.
        assertTrue(canContinueTrip(stored(NavigationState.DWELLING, setOf("a"))))
        assertTrue(canContinueTrip(stored(NavigationState.NAVIGATING, emptySet())))
    }

    @Test
    fun aTripNeverStartedOrOverIsPlannedAgain() {
        assertFalse(canContinueTrip(StoredTourV2.from(plan, null)))
        assertFalse(canContinueTrip(stored(NavigationState.PLANNED, emptySet())))
        assertFalse(canContinueTrip(stored(NavigationState.COMPLETED, setOf("a", "b", "c"))))
        assertFalse(canContinueTrip(stored(NavigationState.ENDED, setOf("a"))))
    }

    @Test
    fun aTripNeverStartedBeginsAtOnceWhileItsRouteIsKnown() {
        val now = Instant.parse("2026-12-22T01:00:00Z")
        assertTrue(canStartTrip(saved(), now))
        assertTrue(canStartTrip(saved(byTrain("2026-12-22T10:05:00+09:00")), now))
        assertFalse("Its first ride has left", canStartTrip(saved(byTrain("2026-12-22T09:55:00+09:00")), now))
        assertFalse(canStartTrip(saved(isRouteLost = true), now))
        assertFalse(canStartTrip(saved(state = NavigationState.COMPLETED), now))
    }

    @Test
    fun aTripGoesWhenItCanGoOnOrBegin() {
        val now = Instant.parse("2026-12-22T01:00:00Z")
        assertTrue(canGo(saved(), now))
        assertTrue("Going on, the rest is planned on the way", canGo(saved(state = NavigationState.NAVIGATING, isRouteLost = true), now))
        assertFalse(canGo(saved(isRouteLost = true), now))
        assertFalse(canGo(saved(state = NavigationState.COMPLETED), now))
    }

    @Test
    fun aTripWhoseRidesHaveNoTimesCanAlwaysBegin() {
        // AMap names none, and gives the moment it was asked for as the departure of the whole trip.
        val asked = byTrain(departure = null).copy(departureTime = "2026-12-22T09:00:00+08:00")
        assertTrue(canStartTrip(saved(asked), Instant.parse("2026-12-22T03:30:00Z")))
    }

    private fun saved(trip: TourPlan = plan, state: NavigationState = NavigationState.PLANNED, isRouteLost: Boolean = false) =
        SavedTour(stored(state, emptySet()), trip, progress = null, routeNeedsRefresh = isRouteLost)

    private fun byTrain(departure: String?) = plan.copy(
        mode = TravelMode.TRANSIT,
        legs = listOf(
            TourLeg(
                from = stops[0].coordinate, to = stops[1].coordinate, mode = TravelMode.TRANSIT,
                geometry = emptyList(), steps = emptyList(), distanceMeters = 900.0, durationSeconds = 300.0,
                source = "TEST_ONLY", destinationPointId = "b",
                transit = TransitLegDetails("TRAIN", departureTime = departure, departureTimeZone = "Asia/Tokyo"),
            ),
        ),
    )

    @Test
    fun aStoppedTripCanStillBePlannedAgain() {
        // Going on may fail where a new plan would not, so a stopped trip offers both.
        assertTrue(canReplanTrip(stored(NavigationState.PLANNED, setOf("a"))))
        assertTrue(canReplanTrip(StoredTourV2.from(plan, null)))
        assertTrue(canReplanTrip(stored(NavigationState.COMPLETED, setOf("a", "b", "c"))))
        assertFalse(canReplanTrip(stored(NavigationState.DWELLING, setOf("a"))))
        assertFalse(canReplanTrip(stored(NavigationState.NAVIGATING, emptySet())))
    }

    /** Older versions kept such a trip as one to go on with, though it leads nowhere any more. */
    @Test
    fun aTripStoppedAtItsLastPlaceIsOver() {
        val everyPlace = setOf("a", "b", "c")
        val stopped = stored(NavigationState.PLANNED, everyPlace)
        assertTrue(isTripOver(stopped))
        assertFalse(canContinueTrip(stopped))
        assertTrue(canReplanTrip(stopped))

        assertTrue("The way back is left", canContinueTrip(stopped.copy(endPolicy = EndPolicy.RETURN_TO_START)))
        assertTrue("It is still there", canContinueTrip(stored(NavigationState.DWELLING, everyPlace)))
    }

    @Test
    fun onlyPlacesThatNoSavedTripHasAreAtStake() {
        val draft = PlannerDraft(
            draftId = "d", selectedAnimes = listOf(plan.anime), displayAnime = plan.anime, selectedPoints = stops,
            transitDate = "2026-12-22", transitTime = "09:00", transitZoneId = "UTC",
        )
        assertEquals(0, PlannerDraftState(initialized = true).placesNotYetInATrip())
        assertEquals(3, PlannerDraftState(initialized = true, draft = draft).placesNotYetInATrip())
        // A route was made from them, or they came from a saved trip: nothing is lost.
        assertEquals(0, PlannerDraftState(initialized = true, draft = draft.copy(generatedTourId = "t")).placesNotYetInATrip())
        assertEquals(0, PlannerDraftState(initialized = true, draft = draft.copy(sourceTourId = "t")).placesNotYetInATrip())
    }

    @Test
    fun planningATripAgainLosesOnlyPlacesItDoesNotHave() {
        val trip = SavedTour(stored(NavigationState.PLANNED, emptySet()), plan, progress = null, routeNeedsRefresh = false)
        val draft = PlannerDraft(
            draftId = "d", selectedAnimes = listOf(plan.anime), displayAnime = plan.anime, selectedPoints = stops,
            transitDate = "2026-12-22", transitTime = "09:00", transitZoneId = "UTC",
        )
        fun lost(places: List<PilgrimagePoint>) =
            PlannerDraftState(initialized = true, draft = draft.copy(selectedPoints = places)).placesLostTo(trip)
        // Its settings were changed after planning, but the places are the trip's own.
        assertEquals(0, lost(stops))
        assertEquals(0, lost(stops.take(2)))
        assertEquals(4, lost(stops + PilgrimagePoint("d", "S-d", GeoPoint(1.0, 100.0))))
        assertEquals(0, PlannerDraftState(initialized = true).placesLostTo(trip))
    }
}
