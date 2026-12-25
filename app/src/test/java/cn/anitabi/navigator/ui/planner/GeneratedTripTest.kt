package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.repository.PlannerDraftRead
import cn.anitabi.navigator.data.repository.observeTripLooks
import cn.anitabi.navigator.ui.copy.CommonCopy
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `a trip that was stored just as its planning was taken back has its places all the same`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), places)
        fixture.dao.onWritten = viewModel::cancelPlanning
        viewModel.generate()
        advanceUntilIdle()

        assertNull("Nobody waits for the route any more", fixture.state.plan)
        val kept = fixture.repository.getSavedTours().single().plan
        assertEquals("Walked from the list of trips, they are done with", kept.id, fixture.drafts.state.value.draft?.generatedTourId)
    }

    @Test
    fun `places name their trip on the phone too when it was taken back just as it was stored`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), places)
        advanceUntilIdle()
        val slowPhone = CompletableDeferred<Unit>()
        fixture.dao.onWritten = {
            fixture.draftStorage.gate = slowPhone
            viewModel.cancelPlanning()
        }
        viewModel.generate()
        runCurrent()
        slowPhone.complete(Unit)
        runCurrent()

        val written = fixture.draftStorage.read() as PlannerDraftRead.Loaded
        val kept = fixture.repository.getSavedTours().single().plan
        assertEquals("The app may be closed any moment", kept.id, written.envelope.draft?.generatedTourId)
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

    @Test
    fun `names loaded while the planner is open reach its list and the trip`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), places.map { it.copy(name = CommonCopy.NAME_NOT_LOADED) })
        advanceUntilIdle()
        val draftId = requireNotNull(fixture.state.draftId)
        fixture.drafts.supplementPointNames(draftId, mapOf("a" to "Shrine"))
        advanceUntilIdle()
        assertEquals("Shrine", fixture.state.selectedPoints.first().name)

        val answer = CompletableDeferred<Unit>().also { fixture.routes.gate = it }
        viewModel.generate()
        runCurrent()
        fixture.drafts.supplementPointNames(draftId, mapOf("b" to "Bridge", "c" to "Harbour"))
        answer.complete(Unit)
        advanceUntilIdle()

        val plan = requireNotNull(fixture.state.plan)
        assertEquals(listOf("Shrine", "Bridge", "Harbour"), plan.orderedPoints.map { it.name })
        assertEquals(plan, fixture.stored(plan.id).plan)
        assertEquals(plan.selectedPoints, fixture.stored(plan.id).storedTour.selectedPoints)
    }

    @Test
    fun `names that come once the trip is stored are on screen with its route`() = runTest(dispatcher) {
        fun shownNames() = listOf(fixture.state.draftOrder, fixture.state.plan?.orderedPoints).map { places -> places?.map { it.name } }
        val nameless = places.map { it.copy(name = CommonCopy.NAME_NOT_LOADED) }
        val saved = trip("open").copy(selectedPoints = nameless, orderedPoints = nameless, initialStart = far)
        fixture.dao.onWritten = {
            fixture.drafts.supplementPointNames(requireNotNull(fixture.state.draftId), mapOf("a" to "Shrine", "b" to "Bridge"))
        }
        val opened: List<suspend () -> Unit> = listOf(
            { viewModel.configure(Anime(1, "TEST_ONLY"), nameless) },
            // Planned again from where the user is by now, a saved trip is stored anew as well.
            { viewModel.prepareReplan(fixture.store(saved)) },
        )
        fixture.position = { near }
        for (open in opened) {
            open()
            viewModel.generate()
            advanceUntilIdle()
            assertEquals(List(2) { listOf("Shrine", "Bridge", CommonCopy.NAME_NOT_LOADED) }, shownNames())

            fixture.drafts.supplementPointNames(requireNotNull(fixture.state.draftId), mapOf("c" to "Harbour"))
            advanceUntilIdle()
            assertEquals(List(2) { listOf("Shrine", "Bridge", "Harbour") }, shownNames())
        }
    }

    @Test
    fun `names that come once the trip is stored reach the trip as well`() = runTest(dispatcher) {
        followTrips()
        fixture.dao.onWritten = {
            fixture.dao.onWritten = {}
            fixture.drafts.supplementPointNames(requireNotNull(fixture.state.draftId), mapOf("a" to "Shrine"))
        }
        viewModel.configure(Anime(1, "TEST_ONLY"), places.map { it.copy(name = CommonCopy.NAME_NOT_LOADED) })
        viewModel.generate()
        advanceUntilIdle()
        val tripId = requireNotNull(fixture.state.plan).id
        val plannedAt = fixture.dao.get(tripId)?.updatedAtEpochMillis
        assertEquals(listOf("Shrine", CommonCopy.NAME_NOT_LOADED, CommonCopy.NAME_NOT_LOADED), storedNames(tripId))

        val picture = "https://image.anitabi.cn/points/synthetic/image.jpg"
        val draftId = requireNotNull(fixture.state.draftId)
        fixture.drafts.supplementPointNames(draftId, mapOf("b" to "Bridge", "c" to "Harbour"))
        fixture.drafts.supplementPointImages(draftId, mapOf("b" to picture))
        advanceUntilIdle()
        assertEquals(listOf("Shrine", "Bridge", "Harbour"), storedNames(tripId))
        val saved = fixture.stored(tripId)
        assertEquals(picture, saved.storedTour.selectedPoints[1].imageUrl)
        assertEquals("It can be started as it is on screen", fixture.state.plan, saved.plan)
        assertFalse(saved.routeNeedsRefresh)
        assertEquals("It is no newer trip for that", plannedAt, fixture.dao.get(tripId)?.updatedAtEpochMillis)
    }

    @Test
    fun `names that come after a setting was changed still reach the trip`() = runTest(dispatcher) {
        followTrips()
        val tripId = generateNameless(places)

        viewModel.clearPlan()
        viewModel.setMode(TravelMode.BIKE)
        advanceUntilIdle()
        assertNull("The route is not the one of the draft any more", fixture.drafts.state.value.draft?.generatedTourId)
        namesArrive()

        assertEquals(places.map { it.name }, storedNames(tripId))
        assertEquals("It stays the trip that was planned", TravelMode.WALK, fixture.stored(tripId).plan.mode)
    }

    @Test
    fun `names reach every trip that was made while they were awaited`() = runTest(dispatcher) {
        followTrips()
        val before = generateNameless(places.take(2))
        val after = generateNameless(places)
        assertNotEquals(before, after)

        namesArrive()

        assertEquals(places.take(2).map { it.name }, storedNames(before))
        assertEquals(places.map { it.name }, storedNames(after))
    }

    @Test
    fun `a trip that takes the place of another keeps the names that one had`() = runTest(dispatcher) {
        fixture.store(trip("named"))

        assertEquals("The same places, and nobody has set out", "named", generateNameless(places))

        assertEquals(places.map { it.name }, storedNames("named"))
        assertEquals(places.map { it.name }, fixture.stored("named").plan.orderedPoints.map { it.name })
    }

    @Test
    fun `a trip that somebody sets out on stays as it was begun`() = runTest(dispatcher) {
        followTrips()
        viewModel.configure(Anime(1, "TEST_ONLY"), places.map { it.copy(name = CommonCopy.NAME_NOT_LOADED) })
        viewModel.generate()
        advanceUntilIdle()
        val plan = requireNotNull(fixture.state.plan)
        fun nameLoaded(id: String) = fixture.drafts.supplementPointNames(requireNotNull(fixture.state.draftId), mapOf(id to "Name of $id"))

        inHand.value = plan.id
        nameLoaded("a")
        advanceUntilIdle()
        assertEquals("its start is being looked up", plan, fixture.stored(plan.id).plan)

        fixture.repository.save(plan, NavigationProgress(plan.id, state = NavigationState.NAVIGATING))
        inHand.value = null
        nameLoaded("b")
        advanceUntilIdle()
        assertEquals("it was under way when the app ended", plan, fixture.stored(plan.id).plan)
    }

    @Test
    fun `names that come while a trip is in hand reach it once it is ended before its first place`() = runTest(dispatcher) {
        followTrips()
        val tripId = generateNameless(places)
        val nameless = List(places.size) { CommonCopy.NAME_NOT_LOADED }

        inHand.value = tripId
        fixture.repository.noteRuntimeProgress(NavigationProgress(tripId, state = NavigationState.NAVIGATING))
        namesArrive()
        assertEquals("it is led by the names it began with", nameless, storedNames(tripId))

        fixture.repository.stopTrip(tripId)
        inHand.value = null
        advanceUntilIdle()
        assertEquals("the service lets it go last", places.map { it.name }, storedNames(tripId))
    }

    @Test
    fun `so they do when the service lets it go before it is stored as stopped`() = runTest(dispatcher) {
        followTrips()
        val tripId = generateNameless(places)
        val underWay = NavigationProgress(tripId, state = NavigationState.NAVIGATING)
        inHand.value = tripId
        fixture.repository.noteRuntimeProgress(underWay)
        fixture.repository.save(fixture.stored(tripId).plan, underWay)
        namesArrive()

        inHand.value = null
        advanceUntilIdle()
        assertEquals("it may still go on", List(places.size) { CommonCopy.NAME_NOT_LOADED }, storedNames(tripId))
        fixture.repository.stopTrip(tripId)
        advanceUntilIdle()
        assertEquals(places.map { it.name }, storedNames(tripId))
    }

    @Test
    fun `so they do when a map app led the way, whose service lets go of the trip last`() = runTest(dispatcher) {
        followTrips()
        for (isPaused in listOf(false, true)) {
            val tripId = generateNameless(places)
            val progress = NavigationProgress(tripId, state = NavigationState.NAVIGATING)
            fixture.repository.noteRuntimeProgress(progress)
            inHand.value = tripId.takeUnless { isPaused }
            namesArrive()
            assertEquals("it may still go on", List(places.size) { CommonCopy.NAME_NOT_LOADED }, storedNames(tripId))

            fixture.repository.save(fixture.stored(tripId).plan, progress.copy(state = NavigationState.PLANNED))
            inHand.value = null
            advanceUntilIdle()
            fixture.repository.clearRuntimeProgress(tripId)
            advanceUntilIdle()

            assertEquals("paused: $isPaused", places.map { it.name }, storedNames(tripId))
            fixture.repository.delete(tripId)
        }
    }

    /** The trip that a service has in hand. */
    private val inHand = MutableStateFlow<String?>(null)

    private fun followTrips() =
        observeTripLooks(fixture.drafts, fixture.repository, scope, tripInHand = inHand, isInHand = { it == inHand.value })

    /** Plans a trip through [chosen] before their names are loaded, and returns its id. */
    private fun TestScope.generateNameless(chosen: List<PilgrimagePoint>): String {
        viewModel.configure(Anime(1, "TEST_ONLY"), chosen.map { it.copy(name = CommonCopy.NAME_NOT_LOADED) })
        viewModel.generate()
        advanceUntilIdle()
        return requireNotNull(fixture.state.plan).id
    }

    private fun TestScope.namesArrive() {
        fixture.drafts.supplementPointNames(requireNotNull(fixture.state.draftId), places.associate { it.id to it.name })
        advanceUntilIdle()
    }

    private suspend fun storedNames(tripId: String) = fixture.stored(tripId).storedTour.selectedPoints.map { it.name }

    private val near = GeoPoint(35.0, 139.0)
    private val far = GeoPoint(35.0, 139.02)

    private fun trip(id: String) = TourPlan(
        id = id, anime = Anime(1, "TEST_ONLY"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = places.first().coordinate,
    )
}
