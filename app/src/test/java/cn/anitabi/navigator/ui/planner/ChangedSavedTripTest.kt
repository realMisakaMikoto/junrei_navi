package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.search.searchFor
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A saved trip is planned again, and then its places are changed at home: that is a new trip with the same settings. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChangedSavedTripTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel
    private val work = Anime(1, "TEST_ONLY")
    private val here = GeoPoint(35.0, 139.0)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        fixture.position = { here }
    }

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a place added at home joins with the settings, the end and the order of the saved trip`() = runTest(dispatcher) {
        viewModel.configure(work, placesNorthOf(35.0, "1::a", "1::b", "1::c"))
        viewModel.setMode(TravelMode.TRANSIT)
        viewModel.setDwellMinutes("30")
        viewModel.setTransitRoutingPreference(TransitRoutingPreference.LESS_WALKING)
        viewModel.setFixedEndPoint("1::b")
        generate()
        val saved = planAgain()

        val home = home()
        home.selectDiscoveryPoints(work, listOf(PilgrimagePoint("d", "Place d", GeoPoint(35.04, 139.0))))
        advanceUntilIdle()

        assertNotEquals("The draft of the saved trip stays that trip", saved.draftId, draft.draftId)
        assertNull(draft.sourceTourId)
        assertNull(draft.savedStart)
        assertEquals(TravelMode.TRANSIT, draft.mode)
        assertEquals("30", draft.dwellMinutesInput)
        assertEquals(TransitRoutingPreference.LESS_WALKING, draft.transitRoutingPreference)
        assertEquals("1::a", draft.startPointId)
        assertEquals(EndPolicy.FIXED, draft.endPolicy)
        assertEquals("1::b", draft.fixedEndPointId)
        assertEquals(listOf("1::a", "1::c", "1::d", "1::b"), draft.manualOrderPointIds)

        viewModel.restoreDraft(requireNotNull(home.preparePlanner()))
        advanceUntilIdle()
        generate()

        assertNotEquals(saved.trip.plan.id, fixture.state.plan?.id)
        assertEquals(4, fixture.state.plan?.orderedPoints?.size)
        val kept = fixture.stored(saved.trip.plan.id).storedTour
        assertEquals("The saved trip keeps its places", saved.trip.storedTour.selectedPoints, kept.selectedPoints)
    }

    @Test
    fun `the user's own order is still the user's own, one worked out by the app is not`() = runTest(dispatcher) {
        for (byHand in listOf(true, false)) {
            viewModel.configure(work, placesNorthOf(35.0, "1::a", "1::b", "1::c", "1::d"))
            generate()
            if (byHand) {
                viewModel.moveDraft(3, 1)
                viewModel.applyManualOrder()
                advanceUntilIdle()
            }
            planAgain()

            home().togglePoint("1::b")
            advanceUntilIdle()

            assertEquals(byHand, draft.manualOrderRequested)
            if (byHand) assertEquals(listOf("1::a", "1::d", "1::c"), draft.manualOrderPointIds)
        }
    }

    @Test
    fun `a trip from the current position begins there again`() = runTest(dispatcher) {
        viewModel.configure(work, placesNorthOf(35.0, "1::a", "1::b"))
        viewModel.setUseCurrentLocation()
        generate()
        planAgain()

        home().selectDiscoveryPoints(work, listOf(PilgrimagePoint("c", "Place c", GeoPoint(35.04, 139.0))))
        advanceUntilIdle()

        assertTrue(draft.useCurrentLocation)
        assertNull(draft.startPointId)
    }

    @Test
    fun `a trip whose places are named without their work keeps its start and its end`() = runTest(dispatcher) {
        viewModel.configure(work, placesNorthOf(35.0, "a", "b", "c"))
        viewModel.setStartPoint("b")
        viewModel.setFixedEndPoint("a")
        generate()
        planAgain()

        home().togglePoint("1::c")
        advanceUntilIdle()

        assertFalse(draft.useCurrentLocation)
        assertEquals("1::b", draft.startPointId)
        assertEquals("1::a", draft.fixedEndPointId)
        assertEquals(EndPolicy.FIXED, draft.endPolicy)
    }

    @Test
    fun `a trip by road has no time of departure, so with other places and by transit it leaves now`() = runTest(dispatcher) {
        for (isRouted in listOf(true, false)) {
            viewModel.configure(work, placesNorthOf(35.0, "1::a", "1::b", "1::c"))
            generate()
            if (isRouted) planAgain() else viewModel.prepareReplan(fixture.stored(requireNotNull(fixture.state.plan).id))

            val home = home()
            home.togglePoint("1::c")
            viewModel.restoreDraft(requireNotNull(home.preparePlanner()))
            advanceUntilIdle()
            viewModel.setMode(TravelMode.TRANSIT)

            assertEquals(TransitTimeMode.NOW, fixture.state.transitTimeMode)
        }
    }

    @Test
    fun `a round that ends where it began keeps both ends when it was planned again on the way`() = runTest(dispatcher) {
        val (a, b) = placesNorthOf(35.0, "1::a", "1::b")
        val end = a.copy(id = "1::end")
        val round = listOf(a, b, end)
        val trip = TourPlan(
            id = "round", anime = work, selectedPoints = round.reversed(), orderedPoints = round, legs = emptyList(),
            mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.FIXED,
            estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = a.coordinate, isOrderByHand = true,
        )
        fixture.position = { b.coordinate }
        val reached = NavigationProgress("round", completedPointIds = linkedSetOf(a.id, b.id), state = NavigationState.PLANNED)
        viewModel.prepareReplan(fixture.store(trip, reached))
        generate()

        home().selectDiscoveryPoints(work, listOf(PilgrimagePoint("d", "Place d", GeoPoint(35.04, 139.0))))
        advanceUntilIdle()

        assertEquals("1::a", draft.startPointId)
        assertEquals("1::end", draft.fixedEndPointId)
        assertEquals(listOf("1::a", "1::b", "1::d", "1::end"), draft.manualOrderPointIds)
    }

    private class PlannedAgain(val draftId: String?, val trip: SavedTour)

    private val draft: PlannerDraft get() = requireNotNull(fixture.drafts.state.value.draft)

    private fun TestScope.generate() {
        viewModel.generate()
        advanceUntilIdle()
        assertNull(fixture.state.errorMessage)
    }

    /** As the button on the page of a saved trip does it. */
    private suspend fun TestScope.planAgain(): PlannedAgain {
        val trip = fixture.stored(requireNotNull(fixture.state.plan).id)
        val draftId = viewModel.prepareReplan(trip)
        generate()
        assertEquals(trip.plan.id, draft.sourceTourId)
        return PlannedAgain(draftId, trip)
    }

    private fun TestScope.home(): SearchViewModel = searchFor(fixture.drafts).also { advanceUntilIdle() }
}
