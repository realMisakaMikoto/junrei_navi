package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.TripNeed
import cn.anitabi.navigator.navigation.withMessage
import cn.anitabi.navigator.ui.home.ongoingTrip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** A trip that could not go on is still on the first card. Planned anew, that card must not go on with the old plan. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlannedAnewTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel
    private val here = GeoPoint(35.0, 139.0)
    private val places = placesNorthOf(35.0, "a", "b", "c")
    private val shown get() = NavigationRuntime.state.value

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        fixture.position = { here }
    }

    @After
    fun tearDown() {
        NavigationRuntime.set(NavigationRuntimeState())
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a trip on the way that goes on in a map app is no longer led by the app`() = runTest(dispatcher) {
        val stopped = NavigationProgress(TRIP, legIndex = 1, completedPointIds = setOf("a"))
        viewModel.configureSaved(fixture.store(trip(), stopped))
        failedToGoOn(trip(), stopped)
        fixture.routes.failure = ApiException.QuotaExhausted()
        viewModel.generate()
        advanceUntilIdle()
        assertNull("Nothing is stored anew yet", shown.plan?.externalMap)

        viewModel.useExternalMap()
        advanceUntilIdle()

        val stored = fixture.stored(TRIP)
        assertEquals(ExternalMapApp.GOOGLE_MAPS, shown.plan?.externalMap)
        assertEquals(stored.plan, shown.plan)
        assertEquals(stored.progress, shown.progress)
        assertNothingIsWrong()
    }

    @Test
    fun `a map app trip planned for the app's own guidance is led by the app`() = runTest(dispatcher) {
        val stopped = NavigationProgress(TRIP, legIndex = 1, completedPointIds = setOf("a"))
        val forMapApp = trip().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        viewModel.configureSaved(fixture.store(forMapApp, stopped))
        failedToGoOn(forMapApp, stopped)

        viewModel.generate()
        advanceUntilIdle()

        val stored = fixture.stored(TRIP)
        assertNull(shown.plan?.externalMap)
        assertEquals(stored.plan, shown.plan)
        assertEquals(stored.progress, shown.progress)
        assertNothingIsWrong()
    }

    @Test
    fun `a trip that never began is the one its places were planned for last`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), places)
        viewModel.generate()
        advanceUntilIdle()
        val first = requireNotNull(fixture.state.plan)
        failedToGoOn(first, NavigationProgress(first.id))
        fixture.routes.failure = ApiException.QuotaExhausted()
        viewModel.clearPlan()
        viewModel.generate()
        advanceUntilIdle()

        viewModel.useExternalMap()
        advanceUntilIdle()

        assertEquals("The same places are the same trip", first.id, fixture.state.plan?.id)
        assertEquals(fixture.state.plan, shown.plan)
        assertEquals(ExternalMapApp.GOOGLE_MAPS, shown.plan?.externalMap)
        assertNothingIsWrong()
    }

    @Test
    fun `another trip and one that is led just now stay on screen as they are`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), places)
        val other = NavigationRuntimeState(plan = trip("other"), progress = NavigationProgress("other")).withMessage("why it waits")
        NavigationRuntime.set(other)
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(other, shown)

        val planned = requireNotNull(fixture.state.plan)
        val led = NavigationRuntimeState(plan = planned, progress = NavigationProgress(planned.id), isPreparing = true)
        NavigationRuntime.set(led)
        viewModel.clearPlan()
        viewModel.setMode(TravelMode.BIKE)
        viewModel.generate()
        advanceUntilIdle()
        assertNotNull(fixture.state.plan)
        assertEquals(led, shown)
    }

    /** What is on screen after 继续 could not go on: the trip as it was, and why it waits. */
    private fun failedToGoOn(plan: TourPlan, progress: NavigationProgress) {
        NavigationRuntime.set(
            NavigationRuntimeState(plan = plan, progress = progress, currentLocation = here, offersExternalMap = true)
                .withMessage("why it waits", TripNeed.LOCATION),
        )
        assertNotNull(ongoingTrip(shown))
    }

    private fun assertNothingIsWrong() {
        assertNull(shown.errorMessage)
        assertNull(shown.needs)
        assertEquals("What the map shows of the user stays", here, shown.currentLocation)
        assertNull("It waits among the saved trips, as it is stored now", ongoingTrip(shown))
    }

    private fun trip(id: String = TRIP) = TourPlan(
        id = id,
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = places,
        orderedPoints = places,
        legs = emptyList(),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
        initialStart = here,
    )

    private companion object {
        const val TRIP = "trip"
    }
}
