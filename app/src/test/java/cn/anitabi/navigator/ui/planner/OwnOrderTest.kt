package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TravelMode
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The user's own order: guidance is told about it, so that nothing sorts it again, and no other setting changes it. */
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

    @Test
    fun `choosing the place that is last already as the end leaves the order as it is`() = runTest(dispatcher) {
        orderByHand()

        viewModel.setFixedEndPoint("c")

        assertEquals(EndPolicy.FIXED, fixture.state.endPolicy)
        assertEquals("c", fixture.state.fixedEndPointId)
        assertEquals(listOf("a", "d", "b", "c"), fixture.state.draftOrder.map(PilgrimagePoint::id))
        assertEquals(listOf("a", "d", "b", "c"), fixture.drafts.state.value.draft?.manualOrderPointIds)
    }

    @Test
    fun `beginning where the trip used to end leaves the rest of the order as it is`() = runTest(dispatcher) {
        orderByHand()
        viewModel.setFixedEndPoint("c")

        viewModel.setStartPoint("c")

        assertEquals("The last place that is left is the end", "b", fixture.state.fixedEndPointId)
        assertEquals(listOf("c", "a", "d", "b"), fixture.state.draftOrder.map(PilgrimagePoint::id))
    }

    /** The places lie a, b, c, d; the user goes to d before b and c. */
    private fun TestScope.orderByHand() {
        viewModel.configure(Anime(1, "TEST_ONLY"), placesNorthOf(35.0, "a", "b", "c", "d"))
        viewModel.generate()
        advanceUntilIdle()
        viewModel.moveDraft(3, 1)
        assertEquals(listOf("a", "d", "b", "c"), fixture.state.draftOrder.map(PilgrimagePoint::id))
    }
}
