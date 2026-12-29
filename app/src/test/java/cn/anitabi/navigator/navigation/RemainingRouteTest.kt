package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.TransitRefreshPolicy
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import cn.anitabi.navigator.ui.planner.PlannerStorageException
import cn.anitabi.navigator.ui.planner.PlanningClock
import cn.anitabi.navigator.ui.planner.RecordedRoutes
import cn.anitabi.navigator.ui.planner.placesNorthOf
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemainingRouteTest {
    private val trip = testTrip(TravelMode.WALK, walkLeg(to = "a"), walkLeg(to = "b"))
    private val waiting = trip.copy(legs = emptyList())
    private val here = GeoPoint(35.001, 139.0)
    private val now = Instant.parse("2026-12-22T01:00:00Z")
    private val routes = RecordedRoutes()

    @Test fun aPausedRerouteMustStillBelongToThisTripAndOrigin() {
        val at = progress()
        val current = NavigationRuntimeState(plan = trip, progress = at, currentLocation = here, isRunning = true)
        assertTrue(current.canResumeRoute(current, at, here, false))
        assertFalse(current.copy(isRunning = false).canResumeRoute(current, at, here, false))
        assertFalse(current.copy(isLocationStale = true).canResumeRoute(current, at, here, false))
        assertFalse(current.copy(progress = progress("a")).canResumeRoute(current, at, here, false))
        val moved = current.copy(currentLocation = GeoPoint(35.009, 139.0))
        assertFalse(moved.canResumeRoute(current, at, here, false))
        assertTrue(moved.canResumeRoute(current, at, here, true))
    }

    /** What happened, in the order it happened. */
    private val course = mutableListOf<String>()

    @Test
    fun `while the position and the route are awaited it says for which of the two`() {
        val rest = planRest(reached = setOf("a"))

        assertEquals(listOf("b"), rest.legs.map { it.destinationPointId })
        assertEquals(listOf(NavigationMessageCopy.LOCATING, "locate", NavigationMessageCopy.PLANNING), course)
        assertEquals(here, routes.roads.single().first())
    }

    @Test
    fun `the places left keep the order they have on screen`() {
        val places = placesNorthOf(35.0, "near", "further", "far").reversed()
        listOf(TravelMode.WALK, TravelMode.TRANSIT).forEach { mode ->
            val ownOrder = waiting.copy(mode = mode, selectedPoints = places, orderedPoints = places)

            val rest = planRest(reached = setOf("far"), plan = ownOrder)

            assertEquals("$mode", listOf("further", "near"), rest.orderedPoints.map { it.id })
            assertEquals("$mode", listOf("further", "near"), rest.legs.map { it.destinationPointId })
        }
        assertEquals("no distances are asked for to sort them", 0, routes.matrices)
    }

    @Test
    fun `it leaves now by the clock the places keep, whatever the phone shows`() {
        planRest(plan = waiting.copy(mode = TravelMode.TRANSIT))

        assertEquals(now.atOffset(ZoneOffset.ofHours(8)), OffsetDateTime.parse(routes.journeys.first().departureTime))
    }

    @Test
    fun `without a network it says so at once instead of looking for the position first`() {
        val failure = assertThrows(ApiException.Network::class.java) { planRest(isOffline = true) }

        assertEquals(listOf(NavigationMessageCopy.LOCATING), course)
        assertEquals(RouteErrorCopy.OFFLINE, navigationFailureMessage(failure, isOffline = true))
        assertTrue("a map app may have the map of the place", isExternalMapFailure(failure))
    }

    @Test
    fun `a trip that leads nowhere any more needs no network`() {
        assertTrue(planRest(reached = setOf("a", "b"), isOffline = true).legs.isEmpty())
        assertEquals(0, routes.requests)
    }

    @Test
    fun `a trip goes on by the route planned for what is left of it`() = runBlocking {
        val repository = afterRestart(progress("a"))
        val rest = trip.copy(legs = listOf(walkLeg(to = "b")))

        val ready = repository.readyToGuide(repository.saved()) { _, progress ->
            assertEquals(setOf("a"), progress.completedPointIds)
            rest
        }

        assertEquals(rest, ready?.plan)
        assertEquals(progress("a"), ready?.progress)
        assertEquals("the route is in memory now", rest, repository.saved().plan)
        assertFalse(repository.saved().routeNeedsRefresh)
    }

    @Test
    fun `a new route that a full storage does not keep says so, and not that guidance did not start`() {
        val dao = MemoryTourDao()
        val repository = afterRestart(progress("a"), dao)
        dao.failWrites = true

        val failure = assertThrows(PlannerStorageException::class.java) {
            runBlocking { repository.readyToGuide(repository.saved()) { _, _ -> trip.copy(legs = listOf(walkLeg(to = "b"))) } }
        }

        assertEquals(RouteErrorCopy.NOT_SAVED, navigationFailureMessage(failure))
    }

    @Test
    fun `a stay that ran out while the app was closed ends with the way just planned, and not with another`() = runBlocking {
        val rest = trip.copy(legs = listOf(walkLeg(to = "b")))
        val endsNow = progress("a").copy(state = NavigationState.DWELLING, dwellingUntilEpochMillis = now.toEpochMilli())
        suspend fun reopened(stay: NavigationProgress): NavigationUpdate {
            val repository = afterRestart(stay)
            val ready = requireNotNull(repository.readyToGuide(repository.saved(), now = now::toEpochMilli) { _, _ -> rest })
            return NavigationEngine(ready.plan, ready.progress).onTick(now.toEpochMilli())
        }

        val onTheWay = reopened(endsNow)
        assertEquals(NavigationState.NAVIGATING, onTheWay.progress.state)
        assertEquals(0, onTheWay.progress.legIndex)
        val byTransit = rest.copy(mode = TravelMode.TRANSIT)
        assertFalse(TransitRefreshPolicy.shouldRefresh(byTransit, onTheWay.progress, onTheWay.targetPointId, now.toEpochMilli()))

        val stayGoesOn = endsNow.copy(dwellingUntilEpochMillis = now.toEpochMilli() + 60_000L)
        assertEquals(NavigationState.DWELLING, reopened(stayGoesOn).progress.state)
    }

    @Test
    fun `an arrival at a station just before the app was closed ticks off no place of the new way`() = runBlocking {
        val repository = afterRestart(progress().copy(legIndex = 1, state = NavigationState.ARRIVING))

        val ready = requireNotNull(repository.readyToGuide(repository.saved()) { _, _ -> trip })
        val guided = NavigationEngine(ready.plan, ready.progress).onTick(now.toEpochMilli())

        assertEquals(NavigationState.NAVIGATING, guided.progress.state)
        assertEquals("a", guided.targetPointId)
        assertEquals(emptySet<String>(), guided.progress.completedPointIds)
    }

    @Test
    fun `a trip deleted while its way is looked up does not come back`() = runBlocking {
        val repository = afterRestart(progress("a"))

        val ready = repository.readyToGuide(repository.saved()) { plan, _ ->
            assertTrue(repository.delete(plan.id))
            trip
        }

        assertNull(ready)
        assertNull(repository.get(trip.id))
        // Nothing is left of it on screen either.
        val shown = navigationRuntimeWhilePreparing(NavigationRuntimeState(), trip)
        assertEquals(NavigationRuntimeState(), navigationRuntimeAfterStop(shown, trip.id, repository.stopTrip(trip.id)))
    }

    @Test
    fun `a trip planned anew while its way is looked up stays as it was planned`() = runBlocking {
        val repository = afterRestart(progress = null)
        val anew = trip.copy(orderedPoints = trip.orderedPoints.reversed(), mode = TravelMode.BIKE)

        val ready = repository.readyToGuide(repository.saved()) { _, _ ->
            repository.save(anew)
            trip
        }

        assertNull(ready)
        assertEquals(anew, repository.saved().plan)
        assertEquals(NavigationProgress(trip.id), repository.saved().progress)
    }

    @Test
    fun `where nothing is left to lead to the trip is over`() = runBlocking {
        val atTheEnd = afterRestart(progress("a", "b"))
        assertNull(atTheEnd.readyToGuide(atTheEnd.saved()) { _, _ -> error("There is no way to look for") })

        val withoutWay = afterRestart(progress("a"))
        assertNull(withoutWay.readyToGuide(withoutWay.saved()) { _, _ -> waiting })
        assertEquals(NavigationState.COMPLETED, withoutWay.saved().progress?.state)
    }

    @Test
    fun `with its route in memory a trip begins as it is`() = runBlocking {
        val fromAPlace = tripFromAPlace()
        val repository = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson).also { it.save(fromAPlace) }

        val ready = repository.readyToGuide(repository.saved()) { _, _ -> error("It has its route") }

        assertEquals(fromAPlace, ready?.plan)
        assertEquals(setOf("start"), ready?.progress?.completedPointIds)
        assertEquals("nobody was seen there yet", true, ready?.progress?.isStartUnseen)
    }

    @Test
    fun `a trip at the end of its route goes on to the place it left out at the start`() = runBlocking {
        val fromAPlace = tripFromAPlace()
        val repository = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson)
        val leaving = progress("a", "b").copy(legIndex = 1, state = NavigationState.NEXT_STOP, isStartAStop = true)
        repository.save(fromAPlace, leaving)
        val wayToStart = fromAPlace.copy(legs = listOf(walkLeg(to = "start")))

        val ready = repository.readyToGuide(repository.saved()) { plan, progress ->
            assertEquals(listOf("start"), plan.orderedPoints.filterNot { it.id in progress.completedPointIds }.map { it.id })
            wayToStart
        }

        assertEquals(wayToStart, ready?.plan)
        val guided = NavigationEngine(requireNotNull(ready).plan, ready.progress).onTick(now.toEpochMilli())
        assertEquals("start", guided.targetPointId)
        assertEquals(NavigationState.NAVIGATING, guided.progress.state)
    }

    @Test
    fun `without a way to that place the trip waits instead of being over`() {
        val repository = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson)
        val leaving = progress("a", "b").copy(legIndex = 1, state = NavigationState.NEXT_STOP, isStartAStop = true)
        runBlocking { repository.save(tripFromAPlace(), leaving) }

        assertThrows(ApiException.Network::class.java) {
            runBlocking { repository.readyToGuide(repository.saved()) { _, _ -> throw ApiException.Network(IOException()) } }
        }

        val stopped = runBlocking { repository.stopTrip(trip.id) }
        assertEquals(NavigationState.PLANNED, stopped?.progress?.state)
    }

    @Test
    fun `a stopped trip whose train has left looks for the next one`() = runBlocking {
        val repository = stoppedOnTheWayTo(trainAt("09:40"))
        val nextTrain = byTrain(trainAt("10:20"))

        val ready = repository.readyToGuide(repository.saved(), now = now::toEpochMilli) { _, progress ->
            assertEquals(setOf("a"), progress.completedPointIds)
            nextTrain
        }

        assertEquals(nextTrain, ready?.plan)
        assertEquals("the new route is walked from its beginning", 0, ready?.progress?.legIndex)
        assertEquals(false, ready?.hasOldTimes)
        assertEquals(nextTrain, repository.saved().plan)
    }

    @Test
    fun `when no other train is found it goes on by the old route and tells that`() = runBlocking {
        val repository = stoppedOnTheWayTo(trainAt("09:40"))
        val before = repository.saved()

        val ready = repository.readyToGuide(before, now = now::toEpochMilli) { _, _ -> throw ApiException.Network(IOException()) }

        assertEquals(before.plan, ready?.plan)
        assertEquals(before.progress, ready?.progress)
        assertEquals(true, ready?.hasOldTimes)
    }

    @Test
    fun `whoever ends a trip while another train is looked for is not taken along by the old one`() {
        val repository = runBlocking { stoppedOnTheWayTo(trainAt("09:40")) }

        assertThrows(CancellationException::class.java) {
            runBlocking { repository.readyToGuide(repository.saved(), now = now::toEpochMilli) { _, _ -> throw CancellationException() } }
        }
    }

    @Test
    fun `a change of the later places leaves old times as old as they were`() = runBlocking {
        val underWay = stoppedOnTheWayTo(trainAt("09:40"), NavigationState.NAVIGATING)

        val ready = underWay.readyToGuide(underWay.saved(), now = now::toEpochMilli, hasOldTimes = true) { _, _ -> error("Nobody asked for another train") }

        assertEquals(true, ready?.hasOldTimes)
        assertEquals(underWay.saved().plan, ready?.plan)
    }

    @Test
    fun `a train that is still to come is kept, and so is that of a trip under way`() = runBlocking {
        suspend fun TourRepository.goOn() = readyToGuide(saved(), now = now::toEpochMilli) { _, _ -> error("Nobody asked for another train") }

        val early = stoppedOnTheWayTo(trainAt("10:20"))
        assertEquals(early.saved().plan, early.goOn()?.plan)
        // A change of the later places is taken in while the user is on the way to a train that is late.
        val underWay = stoppedOnTheWayTo(trainAt("09:40"), NavigationState.NAVIGATING)
        assertEquals(underWay.saved().plan, underWay.goOn()?.plan)
    }

    @Test
    fun `a trip nobody has set out on is led through its first place by the new route as well`() = runBlocking {
        val start = PilgrimagePoint("start", "start", requireNotNull(trip.initialStart))
        val fromAPlace = testTrip(TravelMode.TRANSIT, walkLeg(), rideLeg(trainAt("09:40"), to = "a")).let {
            it.copy(selectedPoints = listOf(start) + it.selectedPoints, orderedPoints = listOf(start) + it.orderedPoints)
        }
        val repository = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson).also { it.save(fromAPlace) }
        var asked: NavigationProgress? = null

        repository.readyToGuide(repository.saved(), now = now::toEpochMilli) { plan, progress -> plan.also { asked = progress } }

        assertEquals("it is still to be gone to", emptySet<String>(), asked?.completedPointIds)
    }

    /** The trip, beginning at a place of its own. */
    private fun tripFromAPlace(): TourPlan {
        val start = PilgrimagePoint("start", "start", requireNotNull(trip.initialStart))
        return trip.copy(selectedPoints = listOf(start) + trip.selectedPoints, orderedPoints = listOf(start) + trip.orderedPoints)
    }

    /** From the place "a" on foot to [train], and by it to "b". */
    private fun byTrain(train: TransitLegDetails): TourPlan =
        testTrip(TravelMode.TRANSIT, walkLeg(to = "a"), walkLeg(), rideLeg(train, to = "b"))

    private fun trainAt(clock: String) = ride(line = "中央线").copy(
        departureTime = "2026-12-22T$clock:00+09:00",
        arrivalTime = "2026-12-22T12:00:00+09:00",
    )

    private suspend fun stoppedOnTheWayTo(train: TransitLegDetails, state: NavigationState = NavigationState.PLANNED) =
        TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson).also {
            it.save(byTrain(train), NavigationProgress(trip.id, legIndex = 1, state = state, completedPointIds = setOf("a")))
        }

    private fun progress(vararg reached: String) =
        NavigationProgress(trip.id, state = NavigationState.NAVIGATING, completedPointIds = reached.toSet())

    private suspend fun TourRepository.saved() = requireNotNull(get(trip.id))

    /** What is stored of the trip, read by an app that knows no route of it. */
    private fun afterRestart(progress: NavigationProgress?, dao: MemoryTourDao = MemoryTourDao()): TourRepository = runBlocking {
        TourRepository(dao, ApiHttpClient.defaultJson).save(trip, progress)
        TourRepository(dao, ApiHttpClient.defaultJson)
    }

    private fun planRest(
        reached: Set<String> = emptySet(),
        isOffline: Boolean = false,
        plan: TourPlan = waiting,
    ): TourPlan = runBlocking {
        planRemainingRoute(
            plan = plan,
            completedPointIds = reached,
            planner = TourPlanner(roadProvider = routes, transitProvider = routes, classifyTerritory = { TerritoryRegion.OTHER }),
            clock = PlanningClock(Clock.fixed(now, ZoneId.of("Asia/Tokyo"))) { TerritoryRegion.MAINLAND_CHINA },
            isOffline = { isOffline },
            locate = { course += "locate"; here },
            say = course::add,
        )
    }
}
