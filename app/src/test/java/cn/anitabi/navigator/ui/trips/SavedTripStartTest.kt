package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.data.local.TourPlanEntity
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import cn.anitabi.navigator.ui.planner.placesNorthOf
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The trip that starts when Android's question is answered on a page made anew since the tap. */
class SavedTripStartTest {
    private val now = Instant.parse("2026-12-22T01:00:00Z")
    private val dao = MemoryTourDao()
    private val repository = TourRepository(dao, ApiHttpClient.defaultJson)
    private val places = placesNorthOf(35.0, "a", "b")

    @Test
    fun `the trip starts as it is saved when the answer comes`() = runBlocking {
        repository.save(trip("t"))
        assertEquals(emptySet<String>(), repository.tripThatCanGo("t", now)?.storedTour?.completedPointIds)

        repository.save(trip("t"), NavigationProgress("t", completedPointIds = setOf("a"), state = NavigationState.DWELLING))
        assertEquals(setOf("a"), repository.tripThatCanGo("t", now)?.storedTour?.completedPointIds)
    }

    @Test
    fun `once the app was ended only a trip that needs no route from it starts`() = runBlocking {
        repository.save(trip("here"))
        repository.save(trip("in a map app").forExternalMap())
        repository.save(trip("under way"), NavigationProgress("under way", state = NavigationState.NAVIGATING))
        val restarted = TourRepository(dao, ApiHttpClient.defaultJson)

        assertNull("It is planned again, and only when that is asked for", restarted.tripThatCanGo("here", now))
        assertEquals("in a map app", restarted.tripThatCanGo("in a map app", now)?.plan?.id)
        assertEquals("under way", restarted.tripThatCanGo("under way", now)?.plan?.id)
    }

    @Test
    fun `a trip that is over, gone or unreadable is let go`() = runBlocking {
        repository.save(trip("over"), NavigationProgress("over", completedPointIds = setOf("a"), state = NavigationState.ENDED))
        dao.entities["broken"] = TourPlanEntity(
            id = "broken", storedTourJson = "{\"schemaVersion\":2,", legacyPlanJson = null, legacyProgressJson = null,
            migrationError = null, routeNeedsRefresh = true, updatedAtEpochMillis = 1L,
        )

        listOf("over", "gone", "broken").forEach { id -> assertNull(id, repository.tripThatCanGo(id, now)) }
    }

    @Test
    fun `a trip in a region the app can not tell does not start, as its button would not`() = runBlocking {
        val lost = TourRepository(dao, ApiHttpClient.defaultJson, classifyTerritory = { null }, regionDataVersion = { "TEST_ONLY" })
        lost.save(trip("under way"), NavigationProgress("under way", state = NavigationState.NAVIGATING))

        assertNull(lost.tripThatCanGo("under way", now))
    }

    private fun trip(id: String) = TourPlan(
        id = id, anime = Anime(7, "TEST_ONLY"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 60.0, attribution = emptyList(), initialStart = GeoPoint(35.0, 139.0),
    )
}
