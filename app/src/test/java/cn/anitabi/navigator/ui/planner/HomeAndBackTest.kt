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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The planner is left for the home screen and opened again from there. What nobody changed is as it was. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeAndBackTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel
    private val home: SearchViewModel by lazy { searchFor(fixture.drafts) }

    private val first = Anime(1, "TEST_ONLY_A")
    private val both = Anime(0, "TEST_ONLY_A + TEST_ONLY_B", "《TEST_ONLY_A》等 2 部作品", COVER)
    private val ofFirst = placesNorthOf(35.0, "1::a", "1::b")
    private val ofSecond = PilgrimagePoint("2::x", "《TEST_ONLY_B》· Place x", GeoPoint(35.05, 139.0))
    private val last = PilgrimagePoint("1::c", "Place c", GeoPoint(35.06, 139.0))

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `the route of a trip walked once more is still on screen`() = runTest(dispatcher) {
        val finished = mapOf(
            "one work" to trip(first, ofFirst + last),
            "one work whose places do not name it" to trip(first, placesNorthOf(35.0, "a", "b")),
            "two works chosen at home" to trip(both, ofFirst.map { it.copy(name = "《TEST_ONLY_A》· ${it.name}") } + ofSecond),
            "a later stop of another work" to trip(first, ofFirst + ofSecond),
            "later stops of another work and of the first again" to trip(first, ofFirst + ofSecond + last),
        )
        val lost = finished.filterValues { trip ->
            val again = walkOnceMore(trip)
            val asked = fixture.routes.requests
            openFromHome()
            // The draft names its trip, so the chosen places are done with once that is walked.
            val isKept = again.draft == draft && again.plan.id == draft.generatedTourId
            !isKept || again.plan != fixture.state.plan || asked != fixture.routes.requests
        }
        assertEquals(emptySet<String>(), lost.keys)
    }

    @Test
    fun `it is still there when the home screen knows more of the work`() = runTest(dispatcher) {
        val known = first.copy(name = "TEST_ONLY_ORIGINAL", nameCn = "TEST_ONLY_A", imageUrl = COVER)
        home.selectDiscoveryPoints(known, listOf(last.copy(id = "c")))
        advanceUntilIdle()
        val again = walkOnceMore(trip(first, ofFirst))

        assertEquals(again.draft, openFromHome())

        assertEquals(again.plan, fixture.state.plan)
    }

    @Test
    fun `a place taken out and put in again makes no second trip`() = runTest(dispatcher) {
        for (places in listOf(ofFirst + last, placesNorthOf(35.0, "a", "b"), ofFirst + ofSecond)) {
            val again = walkOnceMore(trip(first, places))

            goHome()
            home.togglePoint("1::b")
            home.togglePoint("1::b")
            openFromHome()
            assertNull(fixture.state.plan)
            generate()

            assertEquals(setOf(TRIP, again.plan.id), fixture.repository.getSavedTours().mapTo(hashSetOf()) { it.plan.id })
            fixture.repository.delete(again.plan.id)
        }
    }

    private class Again(val plan: TourPlan, val draft: PlannerDraft)

    private val draft: PlannerDraft get() = requireNotNull(fixture.drafts.state.value.draft)

    /** As the button of a finished trip does it, and then the one that makes the route. */
    private suspend fun TestScope.walkOnceMore(trip: TourPlan): Again {
        val over = NavigationProgress(TRIP, completedPointIds = trip.orderedPoints.map { it.id }.toSet(), state = NavigationState.COMPLETED)
        val finished: SavedTour = fixture.store(trip, over)
        viewModel.restoreDraft(requireNotNull(viewModel.prepareAgain(finished)))
        advanceUntilIdle()
        generate()
        return Again(requireNotNull(fixture.state.plan), draft)
    }

    private fun TestScope.generate() {
        viewModel.generate()
        advanceUntilIdle()
        assertNull(fixture.state.errorMessage)
        assertNotNull(fixture.state.plan)
    }

    /** Back to the home screen, which shows the places of the draft, and into the planner from there. */
    private suspend fun TestScope.openFromHome(): PlannerDraft {
        goHome()
        val draftId = requireNotNull(home.preparePlanner())
        viewModel.dropPreviewOfStartedTrip()
        viewModel.restoreDraft(draftId)
        advanceUntilIdle()
        return draft
    }

    private fun TestScope.goHome() {
        home
        advanceUntilIdle()
    }

    private fun trip(shown: Anime, places: List<PilgrimagePoint>) = TourPlan(
        id = TRIP, anime = shown, selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = places.first().coordinate,
    )

    private companion object {
        const val TRIP = "TEST_ONLY_TRIP"
        const val COVER = "https://image.anitabi.cn/bangumi/test-only.jpg"
    }
}
