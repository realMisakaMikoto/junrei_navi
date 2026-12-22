package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** One place alone: there is no order to work out, so the way leads there from where the user is. */
@OptIn(ExperimentalCoroutinesApi::class)
class SinglePlaceTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val here = GeoPoint(35.0, 139.0)
    private val place = placesNorthOf(35.0, "only").single()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `one place is reached from where the user is, on foot and by transit`() = runTest(dispatcher) {
        fixture.position = { here }
        for (mode in listOf(TravelMode.WALK, TravelMode.TRANSIT)) {
            fixture.viewModel.configure(Anime(1, "TEST_ONLY"), listOf(place))
            assertTrue(fixture.state.startsHere)
            assertTrue(fixture.state.canGenerate)
            fixture.viewModel.setMode(mode)
            fixture.viewModel.generate()
            advanceUntilIdle()

            val plan = requireNotNull(fixture.state.plan) { "$mode: ${fixture.state.errorMessage}" }
            assertEquals(listOf(place), plan.orderedPoints)
            assertEquals(listOf(place.id), plan.legs.map { it.destinationPointId })
            assertEquals(here, plan.initialStart)
            assertNull("The trip does not begin at the place it leads to", fixture.stored(plan.id).storedTour.startPointId)
        }
        assertEquals("There is no order to work out", 0, fixture.routes.matrices)
    }

    @Test
    fun `there and back again takes two legs`() = runTest(dispatcher) {
        fixture.position = { here }
        fixture.viewModel.configure(Anime(1, "TEST_ONLY"), listOf(place))
        fixture.viewModel.setEndPolicy(EndPolicy.RETURN_TO_START)
        fixture.viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf(here, place.coordinate, here), fixture.routes.roads.single())
        assertEquals(listOf(place.id, null), fixture.state.plan?.legs?.map { it.destinationPointId })
    }

    @Test
    fun `a place already reached can be planned again as a record`() = runTest(dispatcher) {
        fixture.position = { here }
        fixture.viewModel.configure(Anime(1, "TEST_ONLY"), listOf(place))
        fixture.viewModel.generate()
        advanceUntilIdle()
        val saved = fixture.stored(requireNotNull(fixture.state.plan).id)

        fixture.viewModel.configureSaved(saved)
        assertTrue(fixture.state.canGenerate)
        fixture.viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf(place), fixture.state.plan?.orderedPoints)
    }
}
