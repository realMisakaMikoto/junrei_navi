package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.QuotaStop
import cn.anitabi.navigator.data.repository.PlannerDraftProblem
import cn.anitabi.navigator.navigation.LocationServicesDisabledException
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.KeyCopy
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What the planner says when something is in the way, and that it stops saying it once it no longer holds. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlannerProblemTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var region = TerritoryRegion.OTHER
    private val fixture by lazy { PlannerFixture(scope, classify = { region }) }
    private val viewModel get() = fixture.viewModel
    private val here = GeoPoint(35.0, 139.0)
    private val places = placesNorthOf(35.0, "a", "b", "c")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `each failure is told for what it is`() = runTest(dispatcher) {
        val cases = listOf(
            MissingLocationPermissionException() to (PlannerProblem.START_LOCATION to RouteErrorCopy.NEED_LOCATION),
            LocationServicesDisabledException() to (PlannerProblem.LOCATION_OFF to MessageCopy.LOCATION_OFF),
        )
        for ((failure, expected) in cases) {
            viewModel.configure(ANIME, places)
            viewModel.setUseCurrentLocation()
            fixture.position = { throw failure }
            viewModel.generate()
            advanceUntilIdle()
            assertEquals(expected, fixture.state.problem to fixture.state.errorMessage)
        }

        viewModel.setUseCurrentLocation()
        fixture.position = { throw LocationUnavailableException("TEST_ONLY") }
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(PlannerProblem.NO_POSITION, fixture.state.problem)
        assertEquals(RouteErrorCopy.NO_LOCATION, fixture.state.errorMessage)

        fixture.position = { here }
        fixture.dao.failWrites = true
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(PlannerProblem.SAVE, fixture.state.problem)
        assertEquals(RouteErrorCopy.NOT_SAVED, fixture.state.errorMessage)
        assertNull("A route that is not kept is not shown", fixture.state.plan)
    }

    @Test
    fun `a route that was found and stored is shown although the chosen places could not be written`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        fixture.draftStorage.failWrites = true
        viewModel.generate()
        advanceUntilIdle()

        val plan = requireNotNull(fixture.state.plan)
        assertNull(fixture.state.errorMessage)
        assertEquals(plan, fixture.repository.getSavedTours().single().plan)
        assertEquals("The home screen tells it", PlannerDraftProblem.WRITE_FAILED, fixture.drafts.state.value.problem)
        assertEquals("Walking the trip still clears the choice", plan.id, fixture.drafts.state.value.draft?.generatedTourId)

        viewModel.restoreDraft(requireNotNull(fixture.state.draftId))
        advanceUntilIdle()
        assertEquals("Opened again it is still there", plan, fixture.state.plan)
    }

    @Test
    fun `a phone without a network is not told that its network is blocked`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        fixture.routes.failure = ApiException.Network(IOException("TEST_ONLY"))
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(RouteErrorCopy.NETWORK, fixture.state.errorMessage)

        fixture.isOffline = true
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(RouteErrorCopy.OFFLINE, fixture.state.errorMessage)
    }

    @Test
    fun `the same failure twice is told twice`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        fixture.routes.failure = ApiException.UpstreamUnavailable()
        viewModel.generate()
        advanceUntilIdle()
        val first = fixture.state

        viewModel.generate()
        advanceUntilIdle()

        assertEquals(first.errorMessage, fixture.state.errorMessage)
        assertTrue(fixture.state.errorSerial > first.errorSerial)
    }

    @Test
    fun `another choice clears what was said about the old one`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        fixture.routes.failure = ApiException.NoRoute()
        viewModel.generate()
        advanceUntilIdle()
        assertNotNull(fixture.state.errorMessage)

        viewModel.setMode(TravelMode.BIKE)

        assertNull(fixture.state.errorMessage)
        assertNull(fixture.state.externalMapPlan)
        assertTrue(fixture.state.canGenerate)
    }

    @Test
    fun `a permission given in the settings clears only its own message`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        viewModel.navigationPermissionDenied(PermissionCopy.NAV_LOCATION)
        viewModel.problemSolved(PlannerProblem.START_LOCATION)
        assertEquals(PermissionCopy.NAV_LOCATION, fixture.state.errorMessage)

        viewModel.problemSolved(PlannerProblem.NAVIGATION)
        assertNull(fixture.state.errorMessage)

        viewModel.locationPermissionDenied()
        viewModel.systemSettingsUnavailable()
        assertEquals(SettingsCopy.OPEN_FAILED, fixture.state.errorMessage)
        assertEquals(PlannerProblem.START_LOCATION, fixture.state.problem)
    }

    @Test
    fun `a change on the route service page clears only what that page can settle`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        fixture.routes.failure = ApiException.QuotaExhausted(MapProvider.GOOGLE)
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(PlannerProblem.ROUTE_SERVICE, fixture.state.problem)

        viewModel.problemSolved(PlannerProblem.ROUTE_SERVICE)
        assertNull(fixture.state.errorMessage)
        assertTrue(fixture.state.canGenerate)

        // A full storage stops every route service alike, so this one has to stay.
        fixture.routes.failure = ApiException.QuotaExhausted(MapProvider.GOOGLE, QuotaStop.NOT_COUNTED)
        viewModel.generate()
        advanceUntilIdle()
        viewModel.problemSolved(PlannerProblem.ROUTE_SERVICE)
        assertEquals(PlannerProblem.ROUTE, fixture.state.problem)
        assertEquals(KeyCopy.NOT_COUNTED, fixture.state.errorMessage)
    }

    @Test
    fun `planning can be stopped and nothing of it is kept`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        fixture.routes.gate = gate
        viewModel.configure(ANIME, places)
        viewModel.generate()
        runCurrent()
        assertTrue(fixture.state.isLoading)

        viewModel.cancelPlanning()
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(fixture.state.isLoading)
        assertNull(fixture.state.plan)
        assertNull("Stopping is no failure", fixture.state.errorMessage)
        assertEquals(0, fixture.dao.writes)
        assertTrue(fixture.state.canGenerate)
    }

    @Test
    fun `pictures arriving do not stop a route being looked up`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        fixture.routes.gate = gate
        viewModel.configure(ANIME, places)
        advanceUntilIdle()
        val id = requireNotNull(fixture.state.draftId)
        viewModel.generate()
        runCurrent()

        fixture.drafts.supplementPointImages(id, places.associate { it.id to "https://image.anitabi.cn/points/test-only.png" })
        viewModel.restoreDraft(id)
        gate.complete(Unit)
        advanceUntilIdle()

        assertNotNull(fixture.state.plan)
        assertTrue(fixture.state.selectedPoints.all { it.imageUrl != null })
    }

    @Test
    fun `an order made by hand can be given back to the app`() = runTest(dispatcher) {
        viewModel.configure(ANIME, places)
        viewModel.generate()
        advanceUntilIdle()
        viewModel.moveDraft(1, 2)
        viewModel.clearPlan()
        assertTrue(fixture.state.manualOrderRequested)
        val asked = fixture.routes.matrices

        viewModel.setAutomaticOrder()
        assertFalse(fixture.state.manualOrderRequested)
        assertEquals(false, fixture.drafts.state.value.draft?.manualOrderRequested)
        viewModel.generate()
        advanceUntilIdle()

        assertEquals("The app works the order out itself again", asked + 1, fixture.routes.matrices)
    }

    @Test
    fun `restoring a transit trip knows who plans it before anything is asked`() = runTest(dispatcher) {
        region = TerritoryRegion.MAINLAND_CHINA
        viewModel.configure(ANIME, places)
        viewModel.setMode(TravelMode.TRANSIT)
        val id = requireNotNull(fixture.state.draftId)

        val restored = fixture.reopenedPlanner()
        restored.restoreDraft(id)
        advanceUntilIdle()

        assertEquals(MapProvider.BAIDU, restored.state.value.transitProvider)
        assertEquals(0, fixture.routes.requests)
    }

    @Test
    fun `an empty planner says so instead of doing nothing`() = runTest(dispatcher) {
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(DraftCopy.MISSING, fixture.state.errorMessage)
    }

    private companion object {
        val ANIME = Anime(1, "TEST_ONLY")
    }
}
