package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.SavedTour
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

/** Trips that were planned with one work and got later stops of another one while they were under way. */
@OptIn(ExperimentalCoroutinesApi::class)
class TripOfSeveralWorksTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel

    private val planned = Anime(1, "TEST_ONLY_A")
    private val ownPlaces = placesNorthOf(35.0, "1::a", "1::b")
    private val added = PilgrimagePoint("2::x", "《TEST_ONLY_B》· Place x", GeoPoint(35.05, 139.0))

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `such a trip is planned again, and found again after a restart`() = runTest(dispatcher) {
        val places = ownPlaces + added
        val stopped = NavigationProgress(TRIP, completedPointIds = setOf("1::a"), state = NavigationState.PLANNED)
        val records = listOf<suspend () -> SavedTour>({ fixture.store(trip(places), stopped) }, { storedBefore(trip(places), stopped) })
        for (record in records) {
            val id = requireNotNull(viewModel.prepareReplan(record()))
            assertWorks("TEST_ONLY_A", "TEST_ONLY_B")
            viewModel.generate()
            advanceUntilIdle()
            assertEquals(listOf("1::b", "2::x"), fixture.state.plan?.orderedPoints?.map { it.id })

            val reopened = fixture.reopenedPlanner()
            reopened.restoreDraft(id)
            advanceUntilIdle()
            assertNull(reopened.state.value.draftRecoveryError)
            assertEquals(places, reopened.state.value.selectedPoints)
        }
    }

    @Test
    fun `such a trip is walked once more`() = runTest(dispatcher) {
        val places = ownPlaces + added
        val over = NavigationProgress(TRIP, completedPointIds = places.map { it.id }.toSet(), state = NavigationState.COMPLETED)

        val id = viewModel.prepareAgain(storedBefore(trip(places), over))
        advanceUntilIdle()

        assertEquals(id, fixture.drafts.state.value.draft?.draftId)
        assertWorks("TEST_ONLY_A", "TEST_ONLY_B")
        assertEquals(places, fixture.state.selectedPoints)
    }

    @Test
    fun `places that do not name their work are those of the work the trip was planned with`() = runTest(dispatcher) {
        val places = placesNorthOf(35.0, "a", "b", "1::c") + added
        val ended = NavigationProgress(TRIP, completedPointIds = setOf("a"), state = NavigationState.ENDED)

        val id = requireNotNull(viewModel.prepareAgain(storedBefore(trip(places), ended)))
        advanceUntilIdle()
        assertWorks("TEST_ONLY_A", "TEST_ONLY_B")

        val reopened = fixture.reopenedPlanner()
        reopened.restoreDraft(id)
        advanceUntilIdle()
        assertEquals(places, reopened.state.value.selectedPoints)
    }

    @Test
    fun `a trip that cannot be planned leaves the planner as it was`() = runTest(dispatcher) {
        viewModel.configure(planned, ownPlaces)
        advanceUntilIdle()
        val before = fixture.state
        val draft = fixture.drafts.state.value.draft
        val unreadable = fixture.store(trip(ownPlaces + added.copy(id = "TEST_ONLY::x")))

        assertTrue(runCatching { viewModel.prepareAgain(unreadable) }.isFailure)
        assertTrue(runCatching { viewModel.prepareReplan(unreadable) }.isFailure)

        assertEquals(before, fixture.state)
        assertEquals(draft, fixture.drafts.state.value.draft)
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(ownPlaces.map { it.id }, fixture.state.plan?.orderedPoints?.map { it.id })
    }

    private fun assertWorks(vararg names: String) =
        assertEquals(names.toList(), fixture.drafts.state.value.draft?.selectedAnimes?.map(Anime::name))

    /** As v0.5.0 stored it: with the work the trip was planned with, and none of those added later. */
    private suspend fun storedBefore(plan: TourPlan, progress: NavigationProgress): SavedTour {
        fixture.store(plan, progress)
        val entity = fixture.dao.entities.getValue(plan.id)
        val json = ApiHttpClient.defaultJson
        val stored = json.decodeFromString(StoredTourV2.serializer(), requireNotNull(entity.storedTourJson))
        val before = stored.copy(selectedAnimes = listOf(plan.anime))
        fixture.dao.entities[plan.id] = entity.copy(storedTourJson = json.encodeToString(StoredTourV2.serializer(), before))
        return fixture.stored(plan.id)
    }

    private fun trip(places: List<PilgrimagePoint>) = TourPlan(
        id = TRIP, anime = planned, selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = GeoPoint(35.0, 139.0),
    )

    private companion object {
        const val TRIP = "TEST_ONLY_TRIP"
    }
}
