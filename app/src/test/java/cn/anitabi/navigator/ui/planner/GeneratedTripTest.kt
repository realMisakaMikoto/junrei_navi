package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import java.io.IOException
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Which trip a generated route belongs to, and when the places chosen at home are done with. */
@OptIn(ExperimentalCoroutinesApi::class)
class GeneratedTripTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel
    private val places = placesNorthOf(35.0, "a", "b", "c")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `trying settings on the same places leaves one trip, and the draft follows it`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), places)
        viewModel.generate()
        advanceUntilIdle()
        val first = requireNotNull(fixture.state.plan)

        viewModel.clearPlan()
        viewModel.setMode(TravelMode.BIKE)
        viewModel.generate()
        advanceUntilIdle()

        val second = requireNotNull(fixture.state.plan)
        assertEquals(first.id, second.id)
        assertEquals(TravelMode.BIKE, second.mode)
        val saved = fixture.repository.getSavedTours().single()
        assertEquals("The preview shows the trip that was kept", second, saved.plan)
        assertEquals(second.id, fixture.drafts.state.value.draft?.generatedTourId)
    }

    @Test
    fun `walking a finished trip again keeps the old one as a record`() = runTest(dispatcher) {
        val walked = fixture.store(
            trip("walked"),
            NavigationProgress("walked", completedPointIds = places.map { it.id }.toSet(), state = NavigationState.COMPLETED),
        )
        fixture.position = { GeoPoint(35.0, 139.0) }

        viewModel.prepareAgain(walked)
        viewModel.generate()
        advanceUntilIdle()

        assertNotEquals("walked", requireNotNull(fixture.state.plan).id)
        assertEquals(walked, fixture.stored("walked"))
        assertEquals(2, fixture.repository.getSavedTours().size)
    }

    @Test
    fun `places of a trip planned again are done with once it is walked`() = runTest(dispatcher) {
        val saved = fixture.store(trip("again"))
        viewModel.configureSaved(saved)
        viewModel.generate()
        advanceUntilIdle()
        assertEquals("again", fixture.drafts.state.value.draft?.generatedTourId)

        fixture.completedTours += "again"
        fixture.drafts.completeGeneratedTour("again", NavigationState.COMPLETED)
        advanceUntilIdle()
        assertNull(fixture.drafts.state.value.draft)
    }

    @Test
    fun `places of an opened trip are done with once it is walked on its old route`() = runTest(dispatcher) {
        fixture.position = { places.last().coordinate }
        val stopped = NavigationProgress("open", completedPointIds = setOf("a", "b"), state = NavigationState.PLANNED)
        viewModel.prepareReplan(fixture.store(trip("open"), stopped))
        fixture.routes.failure = ApiException.Network(IOException())
        viewModel.generate()
        advanceUntilIdle()
        assertNotNull(fixture.state.errorMessage)

        fixture.completedTours += "open"
        fixture.drafts.completeGeneratedTour("open", NavigationState.COMPLETED)
        advanceUntilIdle()
        assertNull(fixture.drafts.state.value.draft)
    }

    @Test
    fun `places of a finished trip that is opened stay to be planned`() = runTest(dispatcher) {
        val walked = NavigationProgress("open", completedPointIds = setOf("a", "b", "c"), state = NavigationState.COMPLETED)
        viewModel.configureSaved(fixture.store(trip("open"), walked))
        advanceUntilIdle()

        fixture.completedTours += "open"
        fixture.drafts.completeGeneratedTour("open", NavigationState.COMPLETED)
        advanceUntilIdle()
        assertEquals("open", fixture.drafts.state.value.draft?.sourceTourId)
    }

    private fun trip(id: String) = TourPlan(
        id = id, anime = Anime(1, "TEST_ONLY"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = places.first().coordinate,
    )
}
