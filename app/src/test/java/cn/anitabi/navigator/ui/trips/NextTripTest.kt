package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TripRecord
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextTripTest {
    private val now = Instant.parse("2026-12-22T09:00:00Z")
    private val stops = listOf("a", "b", "c").map { PilgrimagePoint(it, "S-$it", GeoPoint(1.0, it.first().code.toDouble())) }

    @Test
    fun aTripStoppedOnTheWayIsOffered() {
        val stopped = record("t", NavigationState.PLANNED, hoursAgo = 14, "a")
        assertEquals(stopped, nextTrip(listOf(record("old", null, hoursAgo = 40), stopped), now))
        assertEquals("没走完 · 已到 1 / 3", nextTripStatus(stopped.tour.storedTour))
    }

    @Test
    fun aTripPlannedForLaterIsOffered() {
        val planned = record("t", null, hoursAgo = 1)
        assertEquals(planned, nextTrip(listOf(planned), now))
        assertEquals("待出发 · 3 个地点", nextTripStatus(planned.tour.storedTour))
    }

    @Test
    fun onlyTheLastTripCounts() {
        val stopped = record("t", NavigationState.PLANNED, hoursAgo = 14, "a")
        assertNull(nextTrip(listOf(stopped, record("done", NavigationState.COMPLETED, hoursAgo = 2, "a", "b", "c")), now))
        assertNull(nextTrip(listOf(stopped, record("ended", NavigationState.ENDED, hoursAgo = 2, "a")), now))
        val stoppedAtItsEnd = record("stopped at the last place", NavigationState.PLANNED, hoursAgo = 2, "a", "b", "c")
        assertNull(nextTrip(listOf(stopped, stoppedAtItsEnd), now))
        assertNull(nextTrip(emptyList(), now))
    }

    @Test
    fun aTripLeftForAWeekIsNoLongerOffered() {
        assertNull(nextTrip(listOf(record("t", NavigationState.PLANNED, hoursAgo = 7 * 24, "a")), now))
    }

    private fun record(id: String, state: NavigationState?, hoursAgo: Long, vararg reached: String): TripRecord {
        val plan = TourPlan(
            id = id, anime = Anime(7, "W7"), selectedPoints = stops, orderedPoints = stops,
            legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
            endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = GeoPoint(0.0, 0.0),
        )
        val progress = state?.let { NavigationProgress(id, completedPointIds = reached.toSet(), state = it) }
        val tour = SavedTour(StoredTourV2.from(plan, progress), plan, progress, routeNeedsRefresh = true)
        return TripRecord(tour, now.minus(Duration.ofHours(hoursAgo)).toEpochMilli())
    }
}
