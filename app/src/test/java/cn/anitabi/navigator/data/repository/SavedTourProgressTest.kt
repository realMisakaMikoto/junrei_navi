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
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which places count as reached when a saved trip goes on. */
class SavedTourProgressTest {
    private val start = place("start", 35.0)
    private val sameSpot = place("same spot", 35.0)
    private val last = place("last", 35.2)

    @Test
    fun `a trip that begins at one of its places has reached that one and no other`() {
        val fresh = justPlanned(trip(listOf(start, sameSpot, last)))
        assertEquals(setOf("start"), fresh.progressWithStart.completedPointIds)

        val begun = NavigationProgress("trip", completedPointIds = setOf("start"), state = NavigationState.NAVIGATING)
        assertEquals(begun, afterRestart(trip(listOf(start, sameSpot, last)), begun).progressWithStart)
    }

    @Test
    fun `it is to be seen where the user is until a position has told that`() {
        val trip = trip(listOf(start, sameSpot, last))
        fun isStartOpen(progress: NavigationProgress?, of: TourPlan = trip) = justPlanned(of, progress).progressWithStart.isStartUnseen
        assertTrue(isStartOpen(progress = null))

        val waiting = NavigationProgress("trip", completedPointIds = setOf("start"))
        assertFalse("seen there before it was stopped", isStartOpen(waiting))
        assertTrue("stopped before anybody was", isStartOpen(waiting.copy(isStartUnseen = true)))
        assertFalse("an older record", isStartOpen(waiting.copy(completedPointIds = emptySet(), state = NavigationState.NAVIGATING)))
        assertFalse("it leads there anyway", isStartOpen(NavigationProgress("trip", isStartAStop = true)))
        assertFalse("so does a map app", isStartOpen(progress = null, of = trip.forExternalMap()))
        assertFalse(isStartOpen(progress = null, of = trip.copy(initialStart = GeoPoint(34.0, 139.0))))
    }

    @Test
    fun `a trip that was ended, or could not go on, before anybody was seen at its start still looks for them there`() = runBlocking {
        val dao = MemoryTourDao()
        val repository = TourRepository(dao, ApiHttpClient.defaultJson)
        val trip = trip(listOf(start, last)).let { it.copy(legs = listOf(leg(it))) }
        repository.save(trip)
        val counted = requireNotNull(repository.get("trip")).progressWithStart
        val begun = NavigationEngine(trip, counted).start().progress
        assertTrue(begun.isStartUnseen)
        repository.saveProgressOnLatestPlan(trip, counted, begun)

        repository.stopTrip("trip")

        val stopped = requireNotNull(repository.get("trip"))
        assertEquals(NavigationState.PLANNED, stopped.progress?.state)
        assertTrue("nobody has set out", stopped.storedTour.isUnstarted)
        val goingOn = NavigationEngine(trip, stopped.progressWithStart).also { it.start() }
        assertTrue(goingOn.onLocation(GeoPoint(34.9, 139.0), 1_000L, accuracyMeters = 8.0).requestReroute)
        // With the route gone as well, the way is planned through the start from where they are.
        val reopened = requireNotNull(TourRepository(dao, ApiHttpClient.defaultJson).get("trip"))
        assertEquals(NavigationProgress("trip", isStartAStop = true), reopened.progressWithStart)
    }

    @Test
    fun `that somebody was seen at the start is saved, though no place is reached by that`() = runBlocking {
        val dao = MemoryTourDao()
        val repository = TourRepository(dao, ApiHttpClient.defaultJson)
        val trip = trip(listOf(start, last)).let { it.copy(legs = listOf(leg(it))) }
        repository.save(trip)
        val counted = requireNotNull(repository.get("trip")).progressWithStart
        val engine = NavigationEngine(trip, counted).also { it.start() }
        val begun = engine.progress
        repository.saveProgressOnLatestPlan(trip, counted, begun)

        val seen = engine.onLocation(start.coordinate, 1_000L, accuracyMeters = 8.0).progress
        repository.saveProgressOnLatestPlan(trip, begun, seen)

        assertEquals(begun.copy(isStartUnseen = false), seen)
        assertEquals(seen, TourRepository(dao, ApiHttpClient.defaultJson).get("trip")?.progress)
    }

    @Test
    fun `a trip that nobody has set out on and that lost its route is planned through its start`() {
        val fresh = afterRestart(trip(listOf(start, sameSpot, last)), progress = null)

        assertEquals(NavigationProgress("trip", isStartAStop = true), fresh.progressWithStart)
        val stoppedUnseen = NavigationProgress("trip", completedPointIds = setOf("start"), isStartUnseen = true)
        assertEquals(fresh.progressWithStart, afterRestart(trip(listOf(start, sameSpot, last)), stoppedUnseen).progressWithStart)
    }

    @Test
    fun `a start the user has still to go to is not ticked off by a restart`() {
        val ledThere = NavigationProgress("trip", state = NavigationState.NAVIGATING, isStartAStop = true)
        val trip = trip(listOf(start, sameSpot, last))

        assertEquals(ledThere, afterRestart(trip, ledThere).progressWithStart)
        assertEquals(0, afterRestart(trip, ledThere).storedTour.reachedCount())
        val passedOver = ledThere.copy(completedPointIds = setOf("same spot"))
        assertEquals(passedOver, afterRestart(trip, passedOver).progressWithStart)
        val wasThere = ledThere.copy(completedPointIds = setOf("start"), state = NavigationState.DWELLING)
        assertEquals(wasThere, afterRestart(trip, wasThere).progressWithStart)
    }

    @Test
    fun `where the user set out is saved like any other step of the trip`() = runBlocking {
        val dao = MemoryTourDao()
        val repository = TourRepository(dao, ApiHttpClient.defaultJson)
        val trip = trip(listOf(start, last))
        repository.save(trip)
        val counted = requireNotNull(repository.get("trip")).progressWithStart
        val begun = counted.copy(state = NavigationState.NAVIGATING)
        val elsewhere = begun.copy(completedPointIds = emptySet(), isStartAStop = true)

        repository.saveProgressOnLatestPlan(trip, counted, begun)
        repository.saveProgressOnLatestPlan(trip, begun, elsewhere)
        val stored = TourRepository(dao, ApiHttpClient.defaultJson).get("trip")
        assertEquals(elsewhere, stored?.progress)

        repository.saveProgressOnLatestPlan(trip, elsewhere, begun)
        assertEquals("they came by later", begun, TourRepository(dao, ApiHttpClient.defaultJson).get("trip")?.progress)
    }

    @Test
    fun `planned again on the way the other place at that spot is still ahead`() {
        // The route holds only what was left, so the record names the next place there as the start.
        val left = trip(listOf(start, sameSpot, last)).copy(orderedPoints = listOf(sameSpot, last))
        val onTheWay = NavigationProgress("trip", completedPointIds = setOf("start"), state = NavigationState.NAVIGATING)
        val saved = afterRestart(left, onTheWay)

        assertEquals("same spot", saved.storedTour.startPointId)
        assertEquals(onTheWay, saved.progressWithStart)
    }

    @Test
    fun `an older record says nothing of the start, which was reached first`() {
        val older = NavigationProgress("trip", completedPointIds = setOf("middle"), state = NavigationState.DWELLING)
        val saved = afterRestart(trip(listOf(start, place("middle", 35.1), last)), older)

        assertEquals(listOf("start", "middle"), saved.progressWithStart.completedPointIds.toList())
    }

    @Test
    fun `without a place at the start, or with a map app, nothing is added`() {
        val fromElsewhere = trip(listOf(sameSpot, last)).copy(initialStart = GeoPoint(34.0, 139.0))
        assertEquals(emptySet<String>(), afterRestart(fromElsewhere, progress = null).progressWithStart.completedPointIds)

        val inMapApp = afterRestart(trip(listOf(start, last)).forExternalMap(), NavigationProgress("trip"))
        assertSame(inMapApp.progress, inMapApp.progressWithStart)
    }

    private fun justPlanned(trip: TourPlan, progress: NavigationProgress? = null): SavedTour = runBlocking {
        val repository = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson)
        repository.save(trip.copy(legs = listOf(leg(trip))), progress)
        requireNotNull(repository.get("trip"))
    }

    private fun afterRestart(trip: TourPlan, progress: NavigationProgress?): SavedTour = runBlocking {
        val dao = MemoryTourDao()
        TourRepository(dao, ApiHttpClient.defaultJson).save(trip, progress)
        requireNotNull(TourRepository(dao, ApiHttpClient.defaultJson).get("trip"))
    }

    private fun leg(trip: TourPlan) = TourLeg(
        requireNotNull(trip.initialStart), trip.orderedPoints.last().coordinate, trip.mode, emptyList(), emptyList(),
        distanceMeters = 100.0, durationSeconds = 60.0, source = "TEST_ONLY", destinationPointId = trip.orderedPoints.last().id,
    )

    private fun place(id: String, latitude: Double) = PilgrimagePoint(id, "TEST_ONLY_$id", GeoPoint(latitude, 139.0))

    private fun trip(places: List<PilgrimagePoint>) = TourPlan(
        id = "trip", anime = Anime(7, "TEST_ONLY"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 60.0, attribution = emptyList(), initialStart = places.first().coordinate,
    )
}
