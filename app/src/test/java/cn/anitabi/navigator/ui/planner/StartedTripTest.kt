package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.UNDER_WAY_STATES
import cn.anitabi.navigator.data.network.ApiException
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The planner keeps its preview while the trip is started elsewhere; what was reached must outlive all it does then. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartedTripTest {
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
    fun `another order of a started trip is another trip`() = runTest(dispatcher) {
        val started = planned()
        val progress = fixture.reach(started, "a", "b")

        viewModel.moveDraft(2, 3)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        val again = requireNotNull(fixture.state.plan)
        assertNotEquals(started.id, again.id)
        assertEquals(listOf("a", "b", "d", "c"), again.orderedPoints.map(PilgrimagePoint::id))
        assertEquals(progress, fixture.stored(started.id).progress)
        assertEquals(started, fixture.stored(started.id).plan)
        assertEquals(emptySet<String>(), fixture.stored(again.id).storedTour.completedPointIds)
        assertEquals("The chosen places are those of the new trip", again.id, fixture.drafts.state.value.draft?.generatedTourId)
    }

    @Test
    fun `another order of a trip that guidance has just taken is another trip`() = runTest(dispatcher) {
        val started = planned()
        fixture.repository.noteRuntimeProgress(NavigationProgress(started.id))

        viewModel.moveDraft(2, 3)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        assertNotEquals(started.id, fixture.state.plan?.id)
        assertEquals(started, fixture.stored(started.id).plan)
    }

    @Test
    fun `another order of a trip nobody has started stays the same trip`() = runTest(dispatcher) {
        val first = planned()

        viewModel.moveDraft(2, 3)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        assertEquals(first.id, fixture.state.plan?.id)
        assertEquals(listOf("a", "b", "d", "c"), fixture.repository.getSavedTours().single().plan.orderedPoints.map(PilgrimagePoint::id))
    }

    @Test
    fun `a started trip in another order for a map app is another trip`() = runTest(dispatcher) {
        val started = planned()
        val progress = fixture.reach(started, "a", "b")
        fixture.routes.failure = ApiException.QuotaExhausted()
        viewModel.moveDraft(2, 3)
        viewModel.applyManualOrder()
        advanceUntilIdle()
        assertEquals(ExternalMapApp.GOOGLE_MAPS, fixture.state.externalMapPlan?.externalMap)

        viewModel.useExternalMap()
        advanceUntilIdle()

        val again = requireNotNull(fixture.state.plan)
        assertNotEquals(started.id, again.id)
        assertEquals(ExternalMapApp.GOOGLE_MAPS, fixture.stored(again.id).plan.externalMap)
        assertEquals(progress, fixture.stored(started.id).progress)
        assertNull(fixture.stored(started.id).plan.externalMap)
    }

    @Test
    fun `a saved trip that moved on is not given to a map app as it was`() = runTest(dispatcher) {
        val trip = planned()
        fixture.reach(trip, "a", "b")
        fixture.routes.failure = ApiException.QuotaExhausted()
        viewModel.configureSaved(fixture.stored(trip.id))
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(trip.id, fixture.state.externalMapPlan?.id)
        val later = fixture.reach(trip, "a", "b", "c")

        viewModel.useExternalMap()
        advanceUntilIdle()

        assertEquals(RouteErrorCopy.CHANGED, fixture.state.errorMessage)
        assertNull(fixture.state.plan)
        assertEquals(later, fixture.stored(trip.id).progress)
        assertNull(fixture.stored(trip.id).plan.externalMap)
    }

    @Test
    fun `opened from home after its trip was started, the planner shows the settings and plans a new trip`() = runTest(dispatcher) {
        val started = planned()
        val progress = fixture.reach(started, "a", "b")

        viewModel.dropPreviewOfStartedTrip()

        assertNull(fixture.state.plan)
        assertNull(fixture.state.errorMessage)
        viewModel.generate()
        advanceUntilIdle()
        assertNotEquals(started.id, requireNotNull(fixture.state.plan).id)
        assertEquals(progress, fixture.stored(started.id).progress)
        assertEquals(2, fixture.repository.getSavedTours().size)
    }

    @Test
    fun `opened from home, the planner keeps the preview until its trip is under way or gone`() = runTest(dispatcher) {
        val first = planned()
        viewModel.dropPreviewOfStartedTrip()
        assertEquals(first, fixture.state.plan)

        fixture.repository.noteRuntimeProgress(NavigationProgress(first.id))
        viewModel.dropPreviewOfStartedTrip()
        assertNull(fixture.state.plan)
        fixture.repository.clearRuntimeProgress(first.id)

        viewModel.generate()
        advanceUntilIdle()
        fixture.repository.delete(requireNotNull(fixture.state.plan).id)
        viewModel.dropPreviewOfStartedTrip()
        assertNull(fixture.state.plan)
    }

    @Test
    fun `a preview keeps its way when the storage was too full to begin the trip`() = runTest(dispatcher) {
        val planned = planned()
        fixture.dao.failWrites = true
        runCatching { fixture.repository.save(planned, NavigationProgress(planned.id, state = NavigationState.NAVIGATING)) }
        fixture.dao.failWrites = false
        assertTrue("the storage has no way for it any more", fixture.stored(planned.id).routeNeedsRefresh)

        viewModel.dropPreviewOfStartedTrip()

        assertEquals(planned, fixture.state.plan)
    }

    @Test
    fun `a trip that leads elsewhere since it was ended before its first place is not shown as it was planned`() = runTest(dispatcher) {
        val changes = mapOf<String, (TourPlan) -> TourPlan>(
            "a place less" to { it.copy(selectedPoints = it.selectedPoints.dropLast(1), orderedPoints = it.orderedPoints.dropLast(1)) },
            "another order" to { it.copy(orderedPoints = it.orderedPoints.reversed()) },
            "a map app" to { it.copy(externalMap = ExternalMapApp.GOOGLE_MAPS) },
        )
        for ((what, change) in changes) {
            val planned = planned()
            endedAtOnceAs(change(planned))

            viewModel.dropPreviewOfStartedTrip()

            assertNull(what, fixture.state.plan)
            assertEquals("$what: what was chosen stays", listOf("a", "b", "c", "d"), fixture.state.selectedPoints.map(PilgrimagePoint::id))
        }
    }

    @Test
    fun `a trip that found another way to the same places is shown with it`() = runTest(dispatcher) {
        val planned = planned()
        val elsewhere = GeoPoint(35.001, 139.001)
        val found = planned.copy(initialStart = elsewhere, legs = planned.legs.map { it.copy(durationSeconds = it.durationSeconds + 60) })
        endedAtOnceAs(found)

        viewModel.dropPreviewOfStartedTrip()

        assertEquals("It is what 开始导航 leads along", found, fixture.state.plan)
        assertEquals(found, fixture.stored(planned.id).plan)
    }

    @Test
    fun `another order of a trip that was ended before its first place has not begun`() = runTest(dispatcher) {
        // Planned again from its record after the storage had been full, a plan still says that it is under way.
        endedAtOnceAs(planned().copy(state = NavigationState.NAVIGATING))
        viewModel.dropPreviewOfStartedTrip()

        viewModel.moveDraft(2, 3)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        val again = requireNotNull(fixture.state.plan)
        assertEquals(listOf("a", "b", "d", "c"), again.orderedPoints.map(PilgrimagePoint::id))
        assertTrue(fixture.repository.isUnstarted(again.id))
        assertNull("nothing goes on by itself", fixture.repository.getMostRecentInStates(UNDER_WAY_STATES))
    }

    /** As a trip is stored that was changed to [plan] on the way and ended before its first place. */
    private suspend fun endedAtOnceAs(plan: TourPlan) {
        fixture.repository.save(plan, NavigationProgress(plan.id, state = NavigationState.NAVIGATING))
        fixture.repository.stopTrip(plan.id)
    }

    private fun TestScope.planned(): TourPlan {
        viewModel.configure(Anime(1, "TEST_ONLY"), placesNorthOf(35.0, "a", "b", "c", "d"))
        viewModel.generate()
        advanceUntilIdle()
        return requireNotNull(fixture.state.plan)
    }

    /** As guidance leaves a trip that is ended on the way. */
    private suspend fun PlannerFixture.reach(plan: TourPlan, vararg places: String): NavigationProgress {
        val progress = NavigationProgress(plan.id, legIndex = places.size - 1, completedPointIds = places.toSet(), state = NavigationState.PLANNED)
        repository.save(plan, progress)
        return progress
    }
}
