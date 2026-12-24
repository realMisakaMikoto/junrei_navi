package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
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
import org.junit.Before
import org.junit.Test

/** The stay the user chose goes into the trip, so that guidance waits that long at each place. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChosenStayTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `the chosen stay goes into the trip however the user travels`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), placesNorthOf(35.0, "a", "b", "c"))
        for (mode in TravelMode.entries) for (minutes in listOf(0, 60)) {
            viewModel.clearPlan()
            viewModel.setMode(mode)
            viewModel.setDwellMinutes(minutes.toString())
            viewModel.generate()
            advanceUntilIdle()

            val plan = requireNotNull(fixture.state.plan) { "$mode: ${fixture.state.errorMessage}" }
            assertEquals("$mode", minutes, plan.dwellMinutes)
            assertEquals("$mode, opened again later", minutes, fixture.stored(plan.id).plan.dwellMinutes)
        }
    }

    @Test
    fun `a trip handed to a map app keeps the chosen stay too`() = runTest(dispatcher) {
        fixture.routes.failure = ApiException.Network(IOException("TEST_ONLY"))
        viewModel.configure(Anime(1, "TEST_ONLY"), placesNorthOf(35.0, "a", "b", "c"))
        for (mode in TravelMode.entries) {
            viewModel.clearPlan()
            viewModel.setMode(mode)
            viewModel.setDwellMinutes("60")
            viewModel.generate()
            advanceUntilIdle()
            viewModel.useExternalMap()
            advanceUntilIdle()

            assertEquals("$mode", 60, fixture.state.plan?.dwellMinutes)
        }
    }
}
