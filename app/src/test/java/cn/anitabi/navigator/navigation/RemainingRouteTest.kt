package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemainingRouteTest {
    private val trip = testTrip(TravelMode.WALK, walkLeg(to = "a"), walkLeg(to = "b"))
    private val waiting = trip.copy(legs = emptyList())
    private val planned = testTrip(TravelMode.WALK, walkLeg(to = "b"))
    private val here = GeoPoint(35.001, 139.0)

    /** What happened, in the order it happened. */
    private val course = mutableListOf<String>()

    @Test
    fun `while the position and the route are awaited it says for which of the two`() {
        assertSame(planned, planRest(reached = setOf("a")))

        assertEquals(
            listOf(NavigationMessageCopy.LOCATING, "locate", NavigationMessageCopy.PLANNING, "replan from $here"),
            course,
        )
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
        planRest(reached = setOf("a", "b"), isOffline = true)

        assertTrue("replan from $here" in course)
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
        val start = PilgrimagePoint("start", "start", requireNotNull(trip.initialStart))
        val fromAPlace = trip.copy(selectedPoints = listOf(start) + trip.selectedPoints, orderedPoints = listOf(start) + trip.orderedPoints)
        val repository = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson).also { it.save(fromAPlace) }

        val ready = repository.readyToGuide(repository.saved()) { _, _ -> error("It has its route") }

        assertEquals(fromAPlace, ready?.plan)
        assertEquals(start, ready?.unseenStart)
        assertEquals(setOf("start"), ready?.progress?.completedPointIds)
    }

    private fun progress(vararg reached: String) =
        NavigationProgress(trip.id, state = NavigationState.NAVIGATING, completedPointIds = reached.toSet())

    private suspend fun TourRepository.saved() = requireNotNull(get(trip.id))

    /** What is stored of the trip, read by an app that knows no route of it. */
    private fun afterRestart(progress: NavigationProgress?): TourRepository = runBlocking {
        val dao = MemoryTourDao()
        TourRepository(dao, ApiHttpClient.defaultJson).save(trip, progress)
        TourRepository(dao, ApiHttpClient.defaultJson)
    }

    private fun planRest(reached: Set<String> = emptySet(), isOffline: Boolean = false): TourPlan = runBlocking {
        planRemainingRoute(
            plan = waiting,
            completedPointIds = reached,
            isOffline = { isOffline },
            locate = { course += "locate"; here },
            replan = { from -> course += "replan from $from"; planned },
            say = course::add,
        )
    }
}
