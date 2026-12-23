package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The planner tells guidance when the order is the user's own, so that nothing sorts it again on the way. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnOrderTest {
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
    fun `an order set by hand is saved as the user's own, one worked out by the app is not`() = runTest(dispatcher) {
        fixture.position = { GeoPoint(35.0, 139.0) }
        viewModel.configure(Anime(1, "TEST_ONLY"), placesNorthOf(35.0, "a", "b", "c"))
        viewModel.setMode(TravelMode.WALK)
        viewModel.generate()
        advanceUntilIdle()
        val sorted = requireNotNull(fixture.state.plan)
        assertFalse(sorted.isOrderByHand)

        viewModel.moveDraft(0, 2)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        val own = requireNotNull(fixture.state.plan)
        assertEquals(fixture.state.draftOrder, own.orderedPoints)
        assertTrue(own.isOrderByHand)
        val stored = fixture.stored(own.id)
        assertTrue(stored.storedTour.isOrderByHand)
        assertEquals(own.orderedPoints.map(PilgrimagePoint::id), stored.storedTour.manualOrderPointIds)
    }
}
