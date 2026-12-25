package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.data.repository.PlannerDraftRead
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.isHeldByService
import cn.anitabi.navigator.ui.planner.PlannerFixture
import cn.anitabi.navigator.ui.planner.placesNorthOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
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

@OptIn(ExperimentalCoroutinesApi::class)
class RemoveTripTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val places = placesNorthOf(35.0, "a", "b")
    private val forgotten = mutableListOf<String>()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        NavigationRuntime.set(NavigationRuntimeState())
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `nothing offers to go on with a deleted trip`() = runTest(dispatcher) {
        fixture.store(trip("gone"))
        fixture.store(trip("other"))
        NavigationRuntime.set(NavigationRuntimeState(plan = trip("gone"), progress = NavigationProgress("gone")))

        assertTrue(remove("gone"))

        assertNull(fixture.repository.get("gone"))
        assertNotNull(fixture.repository.get("other"))
        assertEquals(listOf("gone"), forgotten)
        assertEquals(NavigationRuntimeState(), NavigationRuntime.state.value)
    }

    @Test
    fun `another trip on screen is left alone`() = runTest(dispatcher) {
        fixture.store(trip("gone"))
        val shown = NavigationRuntimeState(plan = trip("other"), isRunning = true)
        NavigationRuntime.set(shown)

        assertTrue(remove("gone"))
        assertEquals(shown, NavigationRuntime.state.value)
    }

    @Test
    fun `the trip under way stays`() = runTest(dispatcher) {
        fixture.store(trip("going"))
        val shown = NavigationRuntimeState(plan = trip("going"), isRunning = true)
        NavigationRuntime.set(shown)

        assertFalse(remove("going"))
        assertNotNull(fixture.repository.get("going"))
        assertEquals(shown, NavigationRuntime.state.value)
        assertEquals(emptyList<String>(), forgotten)
    }

    @Test
    fun `a trip whose way is still looked up can be deleted, and is let go of before the screen is`() = runTest(dispatcher) {
        fixture.store(trip("gone"))
        NavigationRuntime.set(NavigationRuntimeState(plan = trip("gone"), isPreparing = true))
        var isHeld: Boolean? = null

        assertTrue(
            removeTrip("gone", fixture.repository, fixture.drafts) {
                isHeld = isHeldByService("gone", NavigationRuntime.state.value, rememberedTourId = null)
            },
        )

        assertEquals("its service can still be told by what is on screen", true, isHeld)
        assertEquals(NavigationRuntimeState(), NavigationRuntime.state.value)
        assertNull(fixture.repository.get("gone"))
    }

    @Test
    fun `only the service that has the deleted trip stops`() {
        val waiting = NavigationRuntimeState(plan = trip("gone").forExternalMap(), progress = NavigationProgress("gone"))
        assertTrue("it waits with it", isHeldByService("gone", waiting, rememberedTourId = "gone"))
        assertTrue("started again by Android, it shows nothing yet", isHeldByService("gone", NavigationRuntimeState(), "gone"))

        val another = NavigationRuntimeState(plan = trip("other"), isRunning = true)
        assertFalse(isHeldByService("gone", another, rememberedTourId = "other"))
        assertFalse("nor the one on screen, whatever the note says", isHeldByService("gone", another, rememberedTourId = "gone"))
        assertFalse(isHeldByService("gone", NavigationRuntimeState(), rememberedTourId = null))
    }

    @Test
    fun `chosen places are in no trip again once the one planned from them is gone`() = runTest(dispatcher) {
        fixture.store(trip("gone"))
        fixture.drafts.replace(draft())
        fixture.drafts.linkGeneratedTour("draft", fixture.drafts.awaitLoaded().revision, "gone")
        assertEquals(0, fixture.drafts.state.value.placesNotYetInATrip())

        assertTrue(remove("gone"))
        assertEquals(2, fixture.drafts.state.value.placesNotYetInATrip())
    }

    @Test
    fun `a copy opened from the deleted trip goes with it, another draft does not`() = runTest(dispatcher) {
        fixture.store(trip("gone"))
        fixture.store(trip("other"))
        fixture.drafts.replace(draft().copy(sourceTourId = "gone"))
        fixture.drafts.awaitLoaded()

        assertTrue(remove("other"))
        assertNotNull(fixture.drafts.state.value.draft)
        assertTrue(remove("gone"))
        assertNull(fixture.drafts.state.value.draft)
        val stored = fixture.draftStorage.read() as PlannerDraftRead.Loaded
        assertNull("The next launch does not bring it back", stored.envelope.draft)
    }

    @Test
    fun `a trip that could not be deleted keeps everything that points at it`() = runTest(dispatcher) {
        fixture.store(trip("kept"))
        val shown = NavigationRuntimeState(plan = trip("kept"))
        NavigationRuntime.set(shown)
        fixture.dao.failWrites = true

        val failure = runCatching { remove("kept") }.exceptionOrNull()

        assertTrue("$failure", failure is IllegalStateException)
        assertEquals(shown, NavigationRuntime.state.value)
        assertEquals(emptyList<String>(), forgotten)
    }

    private suspend fun remove(id: String): Boolean = removeTrip(id, fixture.repository, fixture.drafts) { forgotten += id }

    private fun trip(id: String) = TourPlan(
        id = id, anime = Anime(1, "TEST_ONLY"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = GeoPoint(35.0, 139.0),
    )

    private fun draft() = PlannerDraft(
        draftId = "draft", selectedAnimes = listOf(Anime(1, "TEST_ONLY")), displayAnime = Anime(1, "TEST_ONLY"),
        selectedPoints = places, transitDate = "2026-12-22", transitTime = "09:00", transitZoneId = "Asia/Tokyo",
    )
}
