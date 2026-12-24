package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.navigation.LocationServicesDisabledException
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The places of a route that is there already are put in another order, and the route is made anew for it. */
@OptIn(ExperimentalCoroutinesApi::class)
class NewOrderTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel
    private val places = placesNorthOf(35.0, "a", "b", "c")
    private val home = GeoPoint(35.0, 139.0)
    private val station = GeoPoint(35.0, 139.02)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a trip from here begins where the user is by now, and leads back there`() = runTest(dispatcher) {
        for (mode in listOf(TravelMode.WALK, TravelMode.TRANSIT)) {
            planFromHome(mode, EndPolicy.RETURN_TO_START)
            val first = requireNotNull(fixture.state.plan)
            assertEquals(home, first.initialStart)

            fixture.position = { station }
            val order = putLastFirst()

            val plan = requireNotNull(fixture.state.plan)
            assertNull("$mode", fixture.state.errorMessage)
            assertEquals(order, plan.orderedPoints)
            assertEquals(station, plan.initialStart)
            assertEquals(station, plan.legs.first().from)
            assertEquals(station, plan.legs.last().to)
            assertEquals("It is still the same trip", first.id, plan.id)
            assertEquals(station, fixture.stored(plan.id).storedTour.start)
        }
    }

    @Test
    fun `without a position it says so as it does for a new route, and what is there stays`() = runTest(dispatcher) {
        planFromHome(TravelMode.WALK)
        val before = requireNotNull(fixture.state.plan)
        val asked = fixture.routes.requests
        val cases = listOf(
            MissingLocationPermissionException() to (PlannerProblem.START_LOCATION to RouteErrorCopy.NEED_LOCATION),
            LocationServicesDisabledException() to (PlannerProblem.LOCATION_OFF to MessageCopy.LOCATION_OFF),
            LocationUnavailableException("TEST_ONLY") to (PlannerProblem.NO_POSITION to RouteErrorCopy.NO_LOCATION),
        )
        viewModel.moveDraft(2, 0)
        val order = fixture.state.draftOrder
        for ((failure, expected) in cases) {
            fixture.position = { throw failure }
            viewModel.applyManualOrder()
            advanceUntilIdle()

            assertEquals(expected, fixture.state.problem to fixture.state.errorMessage)
            assertEquals(before, fixture.state.plan)
            assertEquals(order, fixture.state.draftOrder)
            assertTrue("The new order can still be asked for", fixture.state.orderChanged)
            assertNull("A map app does not know where the user is either", fixture.state.externalMapPlan)
        }
        assertEquals("No route is asked for from an old position", asked, fixture.routes.requests)

        fixture.position = { station }
        viewModel.applyManualOrder()
        advanceUntilIdle()
        assertEquals(station, fixture.state.plan?.initialStart)
        assertEquals(order, fixture.state.plan?.orderedPoints)
    }

    @Test
    fun `a map app that is offered instead begins where the user is too`() = runTest(dispatcher) {
        planFromHome(TravelMode.WALK, EndPolicy.RETURN_TO_START)
        fixture.position = { station }
        fixture.routes.failure = ApiException.QuotaExhausted()
        val order = putLastFirst()

        val offered = requireNotNull(fixture.state.externalMapPlan)
        assertEquals(station, offered.initialStart)
        assertEquals(station, offered.legs.last().to)
        assertEquals(order, offered.orderedPoints)

        viewModel.useExternalMap()
        advanceUntilIdle()
        val kept = requireNotNull(fixture.state.plan)
        fixture.position = { home }
        viewModel.moveDraft(0, 1)
        viewModel.applyManualOrder()
        advanceUntilIdle()
        assertEquals("A trip for a map app follows the user as well", home, fixture.state.plan?.initialStart)
        assertEquals(kept.externalMap, fixture.state.plan?.externalMap)
    }

    @Test
    fun `a trip that begins at one of its places asks for no position`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        viewModel.generate()
        advanceUntilIdle()
        viewModel.moveDraft(2, 1)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        assertEquals(listOf("a", "c", "b"), fixture.state.plan?.orderedPoints?.map(PilgrimagePoint::id))
        assertEquals(places.first().coordinate, fixture.state.plan?.initialStart)
        assertEquals(0, fixture.positionRequests)
    }

    @Test
    fun `a place put back where it was leaves nothing to be made anew`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        viewModel.generate()
        advanceUntilIdle()
        val plan = requireNotNull(fixture.state.plan)
        val asked = fixture.routes.requests
        for (moves in listOf(listOf(1 to 1), listOf(1 to 2, 2 to 1))) {
            moves.forEach { (from, to) -> viewModel.moveDraft(from, to) }

            assertFalse("$moves", fixture.state.orderChanged)
            assertEquals(plan, fixture.state.plan)
            assertFalse("The order is still the one the app worked out", fixture.state.manualOrderRequested)
            assertEquals(false, fixture.drafts.state.value.draft?.manualOrderRequested)
            assertEquals("The places are still those of this trip", plan.id, fixture.drafts.state.value.draft?.generatedTourId)
        }

        fixture.completedTours += plan.id
        assertTrue(fixture.drafts.completeGeneratedTour(plan.id, NavigationState.COMPLETED))
        assertNull("Once it is walked they are done with", fixture.drafts.state.value.draft)
        assertEquals(asked, fixture.routes.requests)
    }

    @Test
    fun `a new order taken back just as it was stored leaves no route of the old one to start`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        viewModel.generate()
        advanceUntilIdle()
        val id = requireNotNull(fixture.state.plan).id
        viewModel.moveDraft(1, 2)
        val order = fixture.state.draftOrder
        fixture.dao.onWritten = viewModel::cancelPlanning
        viewModel.applyManualOrder()
        advanceUntilIdle()

        assertEquals("The write was done by then", order, fixture.stored(id).plan.orderedPoints)
        assertNull("Started, the trip would go another way than this route", fixture.state.plan)
        assertEquals(order, fixture.state.draftOrder)
        assertTrue(fixture.state.manualOrderRequested && fixture.state.canGenerate)
        assertEquals("The places are those of this trip", id, fixture.drafts.state.value.draft?.generatedTourId)
    }

    @Test
    fun `asked for once more just as it was stored, a new order leaves no route of the old one either`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        viewModel.generate()
        advanceUntilIdle()
        viewModel.moveDraft(1, 2)
        val order = fixture.state.draftOrder
        fixture.dao.onWritten = {
            viewModel.cancelPlanning()
            fixture.routes.failure = ApiException.NoRoute()
            viewModel.applyManualOrder()
        }
        viewModel.applyManualOrder()
        advanceUntilIdle()

        assertNotNull(fixture.state.errorMessage)
        assertNull("Put back, its places would start a trip that goes another way", fixture.state.plan)
        assertEquals(order, fixture.state.draftOrder)
        assertTrue(fixture.state.canGenerate)
    }

    @Test
    fun `the next trip of the places is theirs as well after one was put back`() = runTest(dispatcher) {
        viewModel.configure(ANIME, listOf(places[0], places[2], places[1]))
        viewModel.setEndPolicy(EndPolicy.OPEN)
        viewModel.generate()
        advanceUntilIdle()
        val first = requireNotNull(fixture.state.plan)
        assertEquals("The app goes another way than the places were chosen in", places, first.orderedPoints)
        viewModel.moveDraft(1, 2)
        viewModel.moveDraft(2, 1)

        fixture.repository.save(first, NavigationProgress(first.id, legIndex = 1, completedPointIds = setOf("a", "b")))
        viewModel.dropPreviewOfStartedTrip()
        viewModel.generate()
        advanceUntilIdle()

        val second = requireNotNull(fixture.state.plan)
        assertNotEquals(first.id, second.id)
        assertEquals(second.id, fixture.drafts.state.value.draft?.generatedTourId)
    }

    @Test
    fun `a setting chosen once more as it was leaves the places with their trip`() = runTest(dispatcher) {
        viewModel.configure(ANIME, listOf(places[0], places[2], places[1]))
        viewModel.setEndPolicy(EndPolicy.OPEN)
        viewModel.generate()
        advanceUntilIdle()
        val plan = requireNotNull(fixture.state.plan)
        viewModel.moveDraft(1, 2)
        viewModel.moveDraft(2, 1)
        viewModel.clearPlan()

        viewModel.setMode(fixture.state.mode)
        assertEquals(plan.id, fixture.drafts.state.value.draft?.generatedTourId)

        viewModel.setMode(TravelMode.BIKE)
        assertNull("The trip that is stored goes on foot", fixture.drafts.state.value.draft?.generatedTourId)
    }

    @Test
    fun `an order of the user's own stays that when a place comes back to where it was`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        viewModel.generate()
        advanceUntilIdle()
        viewModel.moveDraft(1, 2)
        assertTrue(fixture.state.orderChanged)
        assertNull("The trip that is stored goes another way", fixture.drafts.state.value.draft?.generatedTourId)
        viewModel.applyManualOrder()
        advanceUntilIdle()
        val own = requireNotNull(fixture.state.plan)

        viewModel.moveDraft(2, 1)
        assertTrue("It is the order of the first route, and not of this one", fixture.state.orderChanged)
        viewModel.moveDraft(1, 2)

        assertFalse(fixture.state.orderChanged)
        assertTrue(fixture.state.manualOrderRequested)
        val draft = requireNotNull(fixture.drafts.state.value.draft)
        assertEquals(own.orderedPoints.map(PilgrimagePoint::id), draft.manualOrderPointIds)
        assertTrue(draft.manualOrderRequested)
        assertEquals(own.id, draft.generatedTourId)
    }

    private fun TestScope.planFromHome(mode: TravelMode, endPolicy: EndPolicy = EndPolicy.OPEN) {
        fixture.position = { home }
        viewModel.configure(ANIME, places)
        viewModel.setMode(mode)
        viewModel.setUseCurrentLocation()
        viewModel.setEndPolicy(endPolicy)
        viewModel.generate()
        advanceUntilIdle()
    }

    /** Asks for the route once more with the last place in front, and tells that order. */
    private fun TestScope.putLastFirst(): List<PilgrimagePoint> {
        val before = fixture.state.draftOrder
        viewModel.moveDraft(2, 0)
        viewModel.applyManualOrder()
        advanceUntilIdle()
        return listOf(before.last()) + before.dropLast(1)
    }

    private companion object {
        val ANIME = Anime(1, "TEST_ONLY")
    }
}
