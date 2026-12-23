package cn.anitabi.navigator.data.repository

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
import cn.anitabi.navigator.core.navigation.UNDER_WAY_STATES
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.navigation.readyToGuide
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is stored of a trip when it is ended, and of the others when one begins. */
class StoppedTripTest {
    private val dao = MemoryTourDao()
    private var time = 1_000L
    private val repository = repositoryAfterRestart()
    private val places = listOf("a", "b").map(::place)
    private val onTheWay = NavigationProgress(
        "trip", legIndex = 1, stepIndex = 2, completedPointIds = setOf("a"), state = NavigationState.NAVIGATING,
        offRouteSinceEpochMillis = 5L,
    )
    private val lastStay = NavigationProgress(
        "trip", legIndex = 1, completedPointIds = setOf("a", "b"), state = NavigationState.DWELLING, dwellingUntilEpochMillis = 900L,
    )

    @Test
    fun `a trip ended on the way waits with what was reached, and its route is still there`() = runBlocking {
        val trip = trip()
        repository.save(trip, onTheWay)
        repository.noteRuntimeProgress(onTheWay)
        time = 2_000L

        val stopped = requireNotNull(repository.stopTrip("trip"))

        val waiting = onTheWay.copy(state = NavigationState.PLANNED, offRouteSinceEpochMillis = null)
        assertEquals(ProgressCommitResult(trip, waiting), stopped)
        val saved = repository.getSavedTrips().records.single()
        assertEquals(waiting, saved.tour.progress)
        assertEquals(trip, saved.tour.plan)
        assertEquals(2_000L, saved.savedAtEpochMillis)
        assertEquals(waiting, repositoryAfterRestart().get("trip")?.progress?.copy(stepIndex = 2))
        assertTrue("Nothing holds it any more", repository.delete("trip"))
    }

    @Test
    fun `a trip ended at its last place is over`() = runBlocking {
        repository.save(trip(), lastStay)
        assertEquals(NavigationState.COMPLETED, repository.stopTrip("trip")?.progress?.state)
        assertEquals(NavigationState.COMPLETED, repositoryAfterRestart().get("trip")?.progress?.state)

        // After a restart only the places are known, not the way to them.
        repository.save(trip(), lastStay)
        val afterRestart = repositoryAfterRestart()
        assertEquals(NavigationState.COMPLETED, afterRestart.stopTrip("trip")?.progress?.state)
        assertNull(afterRestart.get("trip")?.progress?.dwellingUntilEpochMillis)
    }

    @Test
    fun `a round trip ended at its last place still leads back`() = runBlocking {
        repository.save(trip(endPolicy = EndPolicy.RETURN_TO_START), lastStay)

        assertEquals(NavigationState.PLANNED, repository.stopTrip("trip")?.progress?.state)
    }

    @Test
    fun `a trip in a map app is ended as well, also while it is paused`() = runBlocking {
        val paused = NavigationProgress(
            "trip", completedPointIds = setOf("a"), state = NavigationState.DWELLING, isPaused = true, pausedAtEpochMillis = 7L,
        )
        repository.save(trip().forExternalMap(), paused)

        assertEquals(NavigationProgress("trip", legIndex = 1, completedPointIds = setOf("a")), repository.stopTrip("trip")?.progress)
        assertEquals(NavigationState.PLANNED, repository.get("trip")?.storedTour?.navigationState)
    }

    @Test
    fun `a trip whose places have no map any more can be ended`() = runBlocking {
        repository.save(trip(), onTheWay)
        val withoutMap = TourRepository(dao, ApiHttpClient.defaultJson, now = { time }, classifyTerritory = { null })
        assertEquals(StoredRoutingError.REGION_UNRESOLVED, withoutMap.get("trip")?.routingError)

        assertEquals(NavigationState.PLANNED, withoutMap.stopTrip("trip")?.progress?.state)
        assertNull("The next start of the app does not find it again", withoutMap.getMostRecentInStates(UNDER_WAY_STATES))
    }

    @Test
    fun `a trip planned again on the way can be ended although it began at one of its places`() = runBlocking {
        val first = place("first")
        val replanned = trip().copy(
            selectedPoints = listOf(first) + places, initialStart = first.coordinate,
            orderedPoints = places.drop(1), legs = trip().legs.drop(1),
        )
        val progress = NavigationProgress("trip", completedPointIds = setOf("first", "a"), state = NavigationState.NAVIGATING)
        repository.save(replanned, progress)

        assertEquals(progress.copy(state = NavigationState.PLANNED), repositoryAfterRestart().stopTrip("trip")?.progress)
    }

    @Test
    fun `after a restart a trip planned again on the way or closed during a stay can be ended and gone on with`() = runBlocking {
        val replanned = trip().copy(orderedPoints = places.drop(1), legs = trip().legs.drop(1))
        val afterReroute = NavigationProgress("trip", completedPointIds = setOf("a"), state = NavigationState.NAVIGATING)
        val duringAStay = lastStay.copy(legIndex = 0, completedPointIds = setOf("a"))
        listOf(replanned to afterReroute, trip() to duringAStay).forEach { (plan, progress) ->
            repository.save(plan, progress)
            val nextStart = repositoryAfterRestart()

            assertEquals(NavigationState.PLANNED, nextStart.stopTrip("trip")?.progress?.state)

            val waiting = requireNotNull(nextStart.get("trip"))
            assertEquals(setOf("a"), waiting.progress?.completedPointIds)
            val rest = waiting.plan.copy(orderedPoints = places.drop(1), legs = trip().legs.drop(1))
            val goingOn = requireNotNull(nextStart.readyToGuide(waiting) { _, _ -> rest })
            nextStart.noteRuntimeProgress(goingOn.progress)
            val underWay = goingOn.progress.copy(state = NavigationState.NAVIGATING)
            assertEquals(ProgressCommitResult(rest, underWay), nextStart.saveProgressResultOnLatestPlan(rest, goingOn.progress, underWay))
            nextStart.noteRuntimeProgress(underWay)
            nextStart.stopTrip("trip")
            assertTrue("Ended again, nothing holds it any more", nextStart.delete("trip"))
        }
    }

    @Test
    fun `an older record that does not say that the start was reached is over at the last place as well`() = runBlocking {
        val fromFirst = trip().copy(initialStart = places.first().coordinate)
        repository.save(fromFirst, lastStay.copy(completedPointIds = setOf("b")))

        val over = NavigationProgress("trip", legIndex = 1, completedPointIds = setOf("a", "b"), state = NavigationState.COMPLETED)
        assertEquals(over, repositoryAfterRestart().stopTrip("trip")?.progress)
    }

    @Test
    fun `ending a trip that is over, waits, has not begun or is gone writes nothing`() = runBlocking {
        repository.save(trip(), lastStay.copy(state = NavigationState.COMPLETED, dwellingUntilEpochMillis = null))
        repository.save(trip("waiting"), NavigationProgress("waiting", completedPointIds = setOf("a")))
        repository.save(trip("not begun").copy(initialStart = places.first().coordinate))
        dao.writes = 0

        assertEquals(NavigationState.COMPLETED, repository.stopTrip("trip")?.progress?.state)
        assertEquals(NavigationState.PLANNED, repository.stopTrip("waiting")?.progress?.state)
        assertEquals(NavigationState.PLANNED, repository.stopTrip("not begun")?.progress?.state)
        assertNull(repository.stopTrip("gone"))
        assertEquals(0, dao.writes)
    }

    @Test
    fun `a trip that cannot be written stays under way`() {
        runBlocking { repository.save(trip(), onTheWay) }
        dao.failWrites = true

        assertThrows(IllegalStateException::class.java) { runBlocking { repository.stopTrip("trip") } }
        assertEquals(NavigationState.NAVIGATING, runBlocking { repository.get("trip") }?.storedTour?.navigationState)
    }

    @Test
    fun `when a trip begins every other one that is under way is ended`() = runBlocking {
        UNDER_WAY_STATES.forEach { state ->
            repository.save(trip("$state"), NavigationProgress("$state", completedPointIds = setOf("a"), state = state))
        }
        repository.save(trip("at its last place"), lastStay.copy(tourId = "at its last place"))
        val pausedOnTheWay = NavigationProgress("in a map app", state = NavigationState.NAVIGATING, isPaused = true)
        repository.save(trip("in a map app").forExternalMap(), pausedOnTheWay)
        repository.save(trip("begins"), NavigationProgress("begins", state = NavigationState.NAVIGATING))

        repository.stopOtherTrips("begins")

        val stopped = UNDER_WAY_STATES.associate { "$it" to NavigationState.PLANNED } + mapOf(
            "at its last place" to NavigationState.COMPLETED,
            "in a map app" to NavigationState.PLANNED,
            "begins" to NavigationState.NAVIGATING,
        )
        assertEquals(stopped, storedStates(repository))
        assertEquals("As the next start of the app finds them", stopped, storedStates(repositoryAfterRestart()))
        assertEquals("begins", repositoryAfterRestart().getMostRecentInStates(UNDER_WAY_STATES)?.plan?.id)
        assertEquals(setOf("a"), repository.get("NAVIGATING")?.progress?.completedPointIds)
        assertEquals(false, repository.get("in a map app")?.storedTour?.isPaused)
    }

    @Test
    fun `a trip that another one takes over from keeps its day, its route and nothing that holds it`() = runBlocking {
        val replaced = trip()
        repository.save(replaced, onTheWay)
        repository.noteRuntimeProgress(onTheWay)
        time = 2_000L
        repository.save(trip("begins"))

        repository.stopOtherTrips("begins")

        val record = repository.getSavedTrips().records.single { it.tour.plan.id == "trip" }
        assertEquals("It was not used today", 1_000L, record.savedAtEpochMillis)
        assertEquals(replaced, record.tour.plan)
        assertTrue(repository.delete("trip"))
    }

    @Test
    fun `trips that wait or are over and records that cannot be read are left alone`() = runBlocking {
        repository.save(trip("waiting"), NavigationProgress("waiting", completedPointIds = setOf("a")))
        repository.save(trip("over"), lastStay.copy(tourId = "over", state = NavigationState.ENDED))
        repository.save(trip(), onTheWay)
        val broken = requireNotNull(dao.entities["trip"]).copy(id = "broken", storedTourJson = "{\"schemaVersion\":2,")
        dao.entities["broken"] = broken
        repository.noteRuntimeProgress(NavigationProgress("begins"))
        dao.writes = 0

        repository.stopOtherTrips("begins")

        assertEquals("only the one that was under way", 1, dao.writes)
        assertEquals(broken, dao.entities["broken"])
        val states = mapOf("waiting" to NavigationState.PLANNED, "over" to NavigationState.ENDED, "trip" to NavigationState.PLANNED)
        assertEquals(states, storedStates(repository))
        repository.save(trip("begins"))
        assertEquals("The trip that begins stays in hand", false, repository.delete("begins"))
    }

    private suspend fun storedStates(repository: TourRepository): Map<String, NavigationState> =
        repository.getSavedTours().associate { it.plan.id to it.storedTour.navigationState }

    private fun repositoryAfterRestart() = TourRepository(dao, ApiHttpClient.defaultJson, now = { time })

    private fun place(id: String) = PilgrimagePoint(id, "TEST_ONLY_$id", GeoPoint(35.0 + id.length + id.first().code / 1_000.0, 139.0))

    private fun trip(id: String = "trip", endPolicy: EndPolicy = EndPolicy.OPEN): TourPlan {
        val start = GeoPoint(35.0, 139.0)
        val (first, last) = places
        val there = listOf(leg(start, first.coordinate, first.id), leg(first.coordinate, last.coordinate, last.id))
        return TourPlan(
            id = id, anime = Anime(7, "TEST_ONLY"), selectedPoints = places, orderedPoints = places,
            legs = if (endPolicy == EndPolicy.RETURN_TO_START) there + leg(last.coordinate, start, null) else there,
            mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = endPolicy,
            estimatedDurationSeconds = 60.0, attribution = emptyList(), initialStart = start,
        )
    }

    private fun leg(from: GeoPoint, to: GeoPoint, placeId: String?) = TourLeg(
        from = from, to = to, mode = TravelMode.WALK, geometry = listOf(from, to), steps = emptyList(),
        distanceMeters = 100.0, durationSeconds = 60.0, source = "TEST_ONLY", destinationPointId = placeId,
    )
}
