package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.placesInOrder
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Planning a saved trip again: from where the user is, in the same order, and nothing lost when that fails. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReplanSavedTripTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel

    private val oldStart = GeoPoint(35.0, 139.0)
    private val here = GeoPoint(35.02, 139.02)
    private val places = placesNorthOf(35.0, "a", "b", "c", "d")
    private val order = listOf("b", "a", "c", "d")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a trip from where the user was starts where they are now`() = runTest(dispatcher) {
        fixture.position = { here }
        viewModel.configureSaved(fixture.store(trip()))
        assertTrue(fixture.state.replansFromHere)

        viewModel.generate()
        advanceUntilIdle()

        assertEquals(order, fixture.state.plan?.orderedPoints?.map { it.id })
        assertEquals(listOf(here) + order.map(::coordinateOf), fixture.routes.roads.single())
        assertEquals(emptyList<String>(), fixture.state.notices)
        assertEquals(0, fixture.routes.matrices)
        val kept = fixture.stored(TRIP)
        assertEquals(here, kept.storedTour.start)
        assertEquals(order, kept.storedTour.manualOrderPointIds)
        assertFalse(kept.routeNeedsRefresh)
    }

    @Test
    fun `without a position it starts where it did and says so`() = runTest(dispatcher) {
        val before = fixture.store(trip())
        viewModel.configureSaved(before)
        viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf(oldStart) + order.map(::coordinateOf), fixture.routes.roads.single())
        assertEquals(listOf(SavedTripCopy.OLD_START), fixture.state.notices)
        assertEquals(before.storedTour, fixture.stored(TRIP).storedTour)
        assertEquals("Nothing the user owns has changed", 0, fixture.dao.writes)
    }

    @Test
    fun `a trip looked at from another city is not walked from there`() = runTest(dispatcher) {
        fixture.position = { GeoPoint(43.0, 141.3) }
        viewModel.configureSaved(fixture.store(trip()))
        viewModel.generate()
        advanceUntilIdle()

        assertEquals(oldStart, fixture.routes.roads.single().first())
        assertEquals(listOf(SavedTripCopy.OLD_START), fixture.state.notices)
    }

    @Test
    fun `a trip that began at one of its places begins there again`() = runTest(dispatcher) {
        fixture.position = { here }
        viewModel.configureSaved(fixture.store(trip().copy(initialStart = coordinateOf("b"))))
        assertFalse(fixture.state.replansFromHere)

        viewModel.generate()
        advanceUntilIdle()

        assertEquals(order.map(::coordinateOf), fixture.routes.roads.single())
        assertEquals("The position plays no part", 0, fixture.positionRequests)
        assertEquals(emptyList<String>(), fixture.state.notices)
    }

    @Test
    fun `a trip stopped at the start it had to go to first goes on from here`() = runTest(dispatcher) {
        fixture.position = { here }
        val stopped = NavigationProgress(TRIP, completedPointIds = setOf("b"), isStartAStop = true)
        viewModel.configureSaved(fixture.store(trip().copy(initialStart = coordinateOf("b")), stopped))
        assertTrue(fixture.state.replansFromHere)

        viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf(here) + listOf("a", "c", "d").map(::coordinateOf), fixture.routes.roads.single())
        assertEquals(setOf("b"), fixture.stored(TRIP).progress?.completedPointIds)
    }

    @Test
    fun `a trip whose one place left is the one it begins at leads there from here`() = runTest(dispatcher) {
        val place = places.first()
        val onlyStart = trip().copy(selectedPoints = listOf(place), orderedPoints = listOf(place), initialStart = place.coordinate)
        viewModel.configureSaved(fixture.store(onlyStart, NavigationProgress(TRIP, isStartAStop = true)))
        assertTrue("so Android asks for the position first", fixture.state.replansFromHere)

        viewModel.generate()
        advanceUntilIdle()
        assertEquals(RouteErrorCopy.NO_LOCATION, fixture.state.errorMessage)
        assertEquals("not finished", NavigationState.PLANNED, fixture.stored(TRIP).progress?.state)

        fixture.position = { here }
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(listOf(here, place.coordinate), fixture.routes.roads.single())
        assertEquals(NavigationState.PLANNED, fixture.stored(TRIP).progress?.state)
        assertEquals("a", NavigationEngine(requireNotNull(fixture.state.plan), NavigationProgress(TRIP)).start().targetPointId)
    }

    @Test
    fun `a stopped trip goes on from here through what is left`() = runTest(dispatcher) {
        fixture.position = { here }
        val stopped = NavigationProgress(TRIP, legIndex = 1, completedPointIds = setOf("b"), state = NavigationState.PLANNED)
        viewModel.configureSaved(fixture.store(trip(), stopped))
        viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf("a", "c", "d"), fixture.state.plan?.orderedPoints?.map { it.id })
        assertEquals(listOf(here) + listOf("a", "c", "d").map(::coordinateOf), fixture.routes.roads.single())
        assertEquals("The order is the user's own", 0, fixture.routes.matrices)
        assertEquals("The card still shows the whole trip", order, fixture.state.draftOrder.map { it.id })
        assertEquals(setOf("b"), fixture.state.completedPointIds)
        val kept = fixture.stored(TRIP)
        assertEquals(setOf("b"), kept.progress?.completedPointIds)
        assertEquals(NavigationState.PLANNED, kept.progress?.state)
        assertEquals("The first leg leads to the next place", 0, kept.progress?.legIndex)
        assertEquals("A round trip still ends where it began", oldStart, kept.storedTour.start)
        assertEquals(order, kept.storedTour.toUnresolvedPlan().orderedPoints.map { it.id })
    }

    @Test
    fun `a stopped trip without a position goes on from the last place reached`() = runTest(dispatcher) {
        val stopped = NavigationProgress(TRIP, legIndex = 2, completedPointIds = linkedSetOf("b", "a"), state = NavigationState.PLANNED)
        viewModel.configureSaved(fixture.store(trip(), stopped))
        viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf("a", "c", "d").map(::coordinateOf), fixture.routes.roads.single())
        assertEquals(listOf(SavedTripCopy.LAST_PLACE_START), fixture.state.notices)
    }

    @Test
    fun `the place a trip begins at is behind the user once a map app led there`() = runTest(dispatcher) {
        fixture.position = { here }
        val byMapApp = trip().copy(initialStart = coordinateOf("b")).forExternalMap()
        val stopped = NavigationProgress(TRIP, legIndex = 1, completedPointIds = setOf("b"), state = NavigationState.PLANNED)
        viewModel.configureSaved(fixture.store(byMapApp, stopped))
        assertTrue(fixture.state.replansFromHere)

        viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf(here) + listOf("a", "c", "d").map(::coordinateOf), fixture.routes.roads.single())
        val kept = fixture.stored(TRIP).storedTour
        assertNull(kept.externalMap)
        assertEquals(setOf("b"), kept.completedPointIds)
        assertFalse("A place was reached, so another plan of these places must not take its place", kept.isUnstarted)
    }

    @Test
    fun `a trip stopped on its first way is guided from the beginning of the new one`() = runTest(dispatcher) {
        // Neither changes what is stored of the trip: one begins at a place, one where the user was but is not known to be.
        val fromPlace = trip().copy(initialStart = coordinateOf("b")) to setOf("b")
        val fromHere = trip() to emptySet<String>()
        for ((trip, reached) in listOf(fromPlace, fromHere)) {
            val stopped =
                NavigationProgress(TRIP, legIndex = 1, stepIndex = 2, completedPointIds = reached, state = NavigationState.PLANNED)
            fixture.repository.save(trip.copy(mode = TravelMode.TRANSIT), stopped)
            viewModel.configureSaved(fixture.stored(TRIP))
            viewModel.generate()
            advanceUntilIdle()

            val kept = fixture.stored(TRIP)
            assertEquals(fixture.state.plan, kept.plan)
            assertEquals(stopped.copy(legIndex = 0, stepIndex = 0), kept.progress)
            val guided = NavigationEngine(kept.plan, requireNotNull(kept.progress)).start().progress
            assertEquals(kept.plan.legs.indexOfFirst { it.destinationPointId !in reached }, guided.legIndex)
            assertEquals("After a restart too", 0, TourRepository(fixture.dao, ApiHttpClient.defaultJson).get(TRIP)?.progress?.legIndex)
        }
    }

    @Test
    fun `a departure that has passed becomes leaving now, and the card says so`() = runTest(dispatcher) {
        fixture.position = { here }
        val transit = trip().copy(
            mode = TravelMode.TRANSIT,
            transitTimeMode = TransitTimeMode.DEPART_AT,
            transitAnchorTime = "2026-12-20T09:00:00+08:00",
        )
        viewModel.configureSaved(fixture.store(transit))
        viewModel.generate()
        advanceUntilIdle()

        assertEquals("2026-12-22T10:00:00+08:00", fixture.routes.journeys.first().departureTime)
        assertEquals(listOf(SavedTripCopy.TIME_PASSED), fixture.state.notices)
        assertEquals(TransitTimeMode.NOW, fixture.state.transitTimeMode)
        assertEquals(TransitTimeMode.NOW, fixture.stored(TRIP).storedTour.transitTimeMode)
    }

    @Test
    fun `a departure still ahead is kept`() = runTest(dispatcher) {
        fixture.position = { here }
        val transit = trip().copy(
            mode = TravelMode.TRANSIT,
            transitTimeMode = TransitTimeMode.DEPART_AT,
            transitAnchorTime = "2026-12-23T09:00:00+08:00",
        )
        viewModel.configureSaved(fixture.store(transit))
        viewModel.generate()
        advanceUntilIdle()

        assertEquals("2026-12-23T09:00:00+08:00", fixture.routes.journeys.first().departureTime)
        assertEquals(emptyList<String>(), fixture.state.notices)
        assertEquals(TransitTimeMode.DEPART_AT, fixture.stored(TRIP).storedTour.transitTimeMode)
    }

    @Test
    fun `a trip kept before the names of its places were loaded gets them when it is planned again`() = runTest(dispatcher) {
        fixture.position = { here }
        val draftId = requireNotNull(viewModel.prepareReplan(fixture.store(trip().withoutNames())))
        fixture.drafts.supplementPointNames(draftId, places.associate { it.id to it.name })
        viewModel.generate()
        advanceUntilIdle()

        assertNull(fixture.state.errorMessage)
        assertEquals(trip().orderedPoints, fixture.state.draftOrder)
        assertEquals(trip().orderedPoints, fixture.state.plan?.orderedPoints)
        assertEquals(places, fixture.stored(TRIP).storedTour.selectedPoints)
    }

    @Test
    fun `a trip that changed before it was planned again is listed with the names loaded by then`() = runTest(dispatcher) {
        val draftId = requireNotNull(viewModel.prepareReplan(fixture.store(trip().withoutNames())))
        fixture.drafts.supplementPointNames(draftId, places.associate { it.id to it.name })
        fixture.store(trip().withoutNames(), NavigationProgress(TRIP, completedPointIds = setOf("b"), state = NavigationState.PLANNED))
        fixture.routes.failure = ApiException.NoRoute()
        viewModel.generate()
        advanceUntilIdle()

        assertEquals(setOf("b"), fixture.state.completedPointIds)
        assertEquals(trip().orderedPoints, fixture.state.draftOrder)
    }

    @Test
    fun `a trip that changed while its route was looked up stays as it became`() = runTest(dispatcher) {
        fixture.position = { here }
        val gate = CompletableDeferred<Unit>()
        fixture.routes.gate = gate
        viewModel.configureSaved(fixture.store(trip()))
        viewModel.generate()
        runCurrent()
        val changed = trip().copy(orderedPoints = trip().orderedPoints.reversed())
        fixture.store(changed)

        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(fixture.state.plan)
        assertEquals(RouteErrorCopy.CHANGED, fixture.state.errorMessage)
        assertEquals(0, fixture.dao.writes)
        assertEquals(changed.orderedPoints.map { it.id }, fixture.stored(TRIP).storedTour.manualOrderPointIds)
    }

    @Test
    fun `a new route that the phone cannot keep is told as that`() = runTest(dispatcher) {
        fixture.position = { here }
        val before = fixture.store(trip())
        viewModel.configureSaved(before)
        fixture.dao.failWrites = true
        viewModel.generate()
        advanceUntilIdle()

        assertEquals(RouteErrorCopy.NOT_SAVED, fixture.state.errorMessage)
        assertEquals(PlannerProblem.SAVE, fixture.state.problem)
        assertNull(fixture.state.plan)
        assertEquals(before.storedTour, fixture.stored(TRIP).storedTour)
    }

    @Test
    fun `a trip whose new route was stopped just as it was stored is planned again as it is now`() = runTest(dispatcher) {
        fixture.position = { here }
        val id = requireNotNull(viewModel.prepareReplan(fixture.store(trip())))
        stopJustAsItIsStored()
        assertNull(fixture.state.plan)
        assertNull("Stopping is no failure", fixture.state.errorMessage)
        assertEquals(here, fixture.stored(TRIP).storedTour.start)

        fixture.position = { throw LocationUnavailableException("TEST_ONLY") }
        viewModel.generate()
        advanceUntilIdle()

        assertNull(fixture.state.errorMessage)
        assertEquals("The start that was stored last", here, fixture.state.plan?.initialStart)
        assertEquals(listOf(SavedTripCopy.OLD_START), fixture.state.notices)
        val reopened = fixture.reopenedPlanner()
        reopened.restoreDraft(id)
        advanceUntilIdle()
        assertNull("The draft says the same as the trip", reopened.state.value.draftRecoveryError)
    }

    @Test
    fun `a trip whose new route was stopped just as it was stored can still go to a map app`() = runTest(dispatcher) {
        fixture.position = { here }
        viewModel.configureSaved(fixture.store(trip()))
        stopJustAsItIsStored()
        fixture.routes.failure = ApiException.QuotaExhausted()
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(here, fixture.state.externalMapPlan?.initialStart)

        viewModel.useExternalMap()
        advanceUntilIdle()

        assertNull(fixture.state.errorMessage)
        assertEquals(ExternalMapApp.GOOGLE_MAPS, fixture.state.plan?.externalMap)
        assertEquals(fixture.state.plan, fixture.stored(TRIP).plan)
    }

    @Test
    fun `no route is asked for a trip that is gone or under way by now`() = runTest(dispatcher) {
        viewModel.configureSaved(fixture.store(trip()))
        fixture.repository.saveUnresolved(trip(), NavigationProgress(TRIP, state = NavigationState.NAVIGATING))
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(RouteErrorCopy.CHANGED, fixture.state.errorMessage)

        fixture.repository.delete(TRIP)
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(RouteErrorCopy.CHANGED, fixture.state.errorMessage)
        assertEquals(0, fixture.routes.requests)
    }

    @Test
    fun `the new route outlives a restart of the app`() = runTest(dispatcher) {
        fixture.position = { here }
        val id = requireNotNull(viewModel.prepareReplan(fixture.store(trip())))
        viewModel.generate()
        advanceUntilIdle()
        val requests = fixture.routes.requests

        val reopened = fixture.reopenedPlanner()
        reopened.restoreDraft(id)
        advanceUntilIdle()

        assertNull(reopened.state.value.draftRecoveryError)
        assertEquals(TRIP, reopened.state.value.restoredTourId)
        assertTrue(reopened.state.value.canGenerate)
        assertFalse("Only a tap may ask for a route", reopened.state.value.isReplanRequested)
        assertEquals(requests, fixture.routes.requests)
    }

    @Test
    fun `a trip opens again though the app was closed just as its new route was stored`() = runTest(dispatcher) {
        fixture.position = { here }
        val id = requireNotNull(viewModel.prepareReplan(fixture.store(trip())))
        stopJustAsItIsStored()
        assertEquals(here, fixture.stored(TRIP).storedTour.start)
        assertEquals("The draft could not follow", oldStart, fixture.drafts.state.value.draft?.savedStart)

        val reopened = fixture.reopenedPlanner()
        reopened.restoreDraft(id)
        advanceUntilIdle()

        assertNull(reopened.state.value.draftRecoveryError)
        assertEquals(TRIP, reopened.state.value.restoredTourId)
        assertTrue(reopened.state.value.canGenerate)
        val draft = requireNotNull(fixture.drafts.state.value.draft)
        assertEquals(here, draft.savedStart)
        assertEquals("Once the trip is walked, its places are done with", TRIP, draft.generatedTourId)
    }

    @Test
    fun `a draft of a trip by road from before this version still opens that trip`() = runTest(dispatcher) {
        val id = requireNotNull(viewModel.prepareReplan(fixture.store(trip())))
        fixture.drafts.update(id) { it.copy(transitTimeMode = TransitTimeMode.DEPART_AT) }

        val reopened = fixture.reopenedPlanner()
        reopened.restoreDraft(id)
        advanceUntilIdle()

        assertNull(reopened.state.value.draftRecoveryError)
        assertEquals(TRIP, reopened.state.value.restoredTourId)
    }

    @Test
    fun `asking for a trip again is remembered until the planner is on screen`() = runTest(dispatcher) {
        val id = viewModel.prepareReplan(fixture.store(trip()))
        advanceUntilIdle()

        assertEquals(id, fixture.state.draftId)
        assertTrue(fixture.state.isReplanRequested)
        assertEquals("Opening alone asks no service", 0, fixture.routes.requests)

        viewModel.generate()
        assertFalse(fixture.state.isReplanRequested)
        advanceUntilIdle()
        assertEquals(1, fixture.routes.requests)
    }

    @Test
    fun `a draft that another one replaced while it was written is not opened`() = runTest(dispatcher) {
        val saved = fixture.store(trip())
        val written = CompletableDeferred<Unit>()
        fixture.draftStorage.gate = written
        val first = async { viewModel.prepareReplan(saved) }
        val second = async { viewModel.prepareReplan(saved) }
        runCurrent()
        written.complete(Unit)
        advanceUntilIdle()

        assertNull(first.await())
        assertEquals(requireNotNull(fixture.state.draftId), second.await())
        assertTrue("The route is still asked for once the page is there", fixture.state.isReplanRequested)
    }

    @Test
    fun `a trip under way is not planned again behind its back`() = runTest(dispatcher) {
        val underWay = NavigationProgress(TRIP, legIndex = 1, completedPointIds = setOf("b"), state = NavigationState.NAVIGATING)
        viewModel.prepareReplan(fixture.store(trip(), underWay))
        advanceUntilIdle()

        assertFalse(fixture.state.isReplanRequested)
        assertFalse(fixture.state.canGenerate)
        assertEquals(DraftCopy.HAS_PROGRESS, fixture.state.errorMessage)
        viewModel.generate()
        advanceUntilIdle()
        assertEquals(0, fixture.routes.requests)
    }

    @Test
    fun `walking a finished trip again makes a new one in the order it was visited`() = runTest(dispatcher) {
        fixture.position = { here }
        val visited = linkedSetOf("b", "c", "a", "d")
        val over = NavigationProgress(TRIP, legIndex = 2, completedPointIds = visited, state = NavigationState.COMPLETED)
        // Led on in a better order after the second place, it holds the route from there.
        val route = listOf("a", "d").map { id -> places.single { it.id == id } }
        val old = fixture.store(trip().copy(orderedPoints = route, state = NavigationState.COMPLETED), over)

        viewModel.prepareAgain(old)
        assertFalse(fixture.state.isSavedTrip)
        assertTrue(fixture.state.startsHere)
        assertEquals(visited.toList(), fixture.state.draftOrder.map { it.id })
        assertEquals(emptySet<String>(), fixture.state.completedPointIds)
        assertEquals("Preparing asks no service", 0, fixture.routes.requests)

        viewModel.generate()
        advanceUntilIdle()

        val again = requireNotNull(fixture.state.plan)
        assertNotEquals(TRIP, again.id)
        assertEquals(visited.toList(), again.orderedPoints.map { it.id })
        assertEquals(0, fixture.routes.matrices)
        assertEquals(old.storedTour, fixture.stored(TRIP).storedTour)
        assertEquals(old.progress, fixture.stored(TRIP).progress)
        assertEquals(emptySet<String>(), fixture.stored(again.id).storedTour.completedPointIds)
    }

    @Test
    fun `walking again from one of the places starts there and leaves now`() = runTest(dispatcher) {
        val ended = trip().copy(
            initialStart = coordinateOf("b"),
            mode = TravelMode.TRANSIT,
            transitTimeMode = TransitTimeMode.DEPART_AT,
            transitAnchorTime = "2026-12-20T09:00:00+08:00",
            state = NavigationState.ENDED,
        )
        viewModel.prepareAgain(fixture.store(ended))

        assertEquals("b", fixture.state.startPointId)
        assertFalse(fixture.state.startsHere)
        assertEquals(TransitTimeMode.NOW, fixture.state.transitTimeMode)
        assertEquals("d", fixture.state.fixedEndPointId)
        assertEquals(EndPolicy.OPEN, fixture.state.endPolicy)
    }

    @Test
    fun `walking again begins at the same place as before, also when another one is at that very spot`() = runTest(dispatcher) {
        val spot = places.first()
        val again = spot.copy(id = "again")
        val (_, b, c) = places
        val ordersAndReached = listOf(
            listOf(spot, b, again) to linkedSetOf("a", "b"),
            listOf(spot, again, b, c) to linkedSetOf("a", "again"),
        )
        for ((order, reached) in ordersAndReached) {
            fixture.position = { fixture.stored(TRIP).storedTour.selectedPoints.single { it.id == reached.last() }.coordinate }
            val trip = trip().copy(selectedPoints = order.reversed(), orderedPoints = order, initialStart = spot.coordinate)
            val stopped = NavigationProgress(TRIP, legIndex = 1, completedPointIds = reached, state = NavigationState.PLANNED)
            viewModel.configureSaved(fixture.store(trip, stopped))
            viewModel.generate()
            advanceUntilIdle()
            val visited = order.mapTo(linkedSetOf()) { it.id }
            val over = NavigationProgress(TRIP, legIndex = 1, completedPointIds = visited, state = NavigationState.COMPLETED)
            fixture.repository.save(fixture.stored(TRIP).plan, over)

            viewModel.prepareAgain(fixture.stored(TRIP))
            viewModel.generate()
            advanceUntilIdle()

            assertNull(fixture.state.errorMessage)
            assertEquals("a", fixture.state.startPointId)
            assertEquals(order, fixture.state.plan?.orderedPoints)
        }
    }

    @Test
    fun `a trip is walked again in the order its page lists, also when its first place was passed over`() = runTest(dispatcher) {
        fixture.position = { here }
        // Up to v0.3 a trip in a map app never counted the place it began at, and whoever sets out elsewhere may not get there.
        val fromPlace = trip().copy(initialStart = coordinateOf("b"))
        val ended = listOf(fromPlace to linkedSetOf("a", "c", "d"), fromPlace to linkedSetOf("a"), trip() to linkedSetOf("a"))
        for ((trip, reached) in ended) {
            val old = fixture.store(trip, NavigationProgress(TRIP, completedPointIds = reached, state = NavigationState.ENDED))
            viewModel.prepareAgain(old)
            viewModel.generate()
            advanceUntilIdle()

            assertNull(fixture.state.errorMessage)
            assertEquals("b".takeIf { trip == fromPlace }, fixture.state.startPointId)
            assertEquals(old.plan.placesInOrder(reached), fixture.state.plan?.orderedPoints)
        }
    }

    /** The write is done by then and stays; only its answer comes too late. */
    private fun TestScope.stopJustAsItIsStored() {
        fixture.dao.onWritten = viewModel::cancelPlanning
        viewModel.generate()
        advanceUntilIdle()
        fixture.dao.onWritten = {}
        assertEquals(1, fixture.dao.writes)
        assertFalse(fixture.state.isLoading)
    }

    private fun coordinateOf(id: String): GeoPoint = places.single { it.id == id }.coordinate

    /** As a trip is kept when its places were chosen before the details of their work had come. */
    private fun TourPlan.withoutNames(): TourPlan {
        fun nameless(place: PilgrimagePoint) = place.copy(name = CommonCopy.NAME_NOT_LOADED)
        return copy(selectedPoints = selectedPoints.map(::nameless), orderedPoints = orderedPoints.map(::nameless))
    }

    private fun trip() = TourPlan(
        id = TRIP,
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = places,
        orderedPoints = order.map { id -> places.single { it.id == id } },
        legs = emptyList(),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
        initialStart = oldStart,
        transitTimeMode = TransitTimeMode.NOW,
        mapProvider = MapProvider.GOOGLE,
    )

    private companion object {
        const val TRIP = "TEST_ONLY_TRIP"
    }
}
