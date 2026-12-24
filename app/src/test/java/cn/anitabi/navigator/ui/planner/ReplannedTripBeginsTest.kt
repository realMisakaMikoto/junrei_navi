package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.TripToGuide
import cn.anitabi.navigator.navigation.readyToGuide
import cn.anitabi.navigator.ui.copy.CommonCopy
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * A trip that was planned again has to begin like any other. Guidance stores its first step at once; were
 * that refused, it would load the trip anew, begin it, be refused again, and so on without an end.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReplannedTripBeginsTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope, classify = { TerritoryRegion.JAPAN }).also { it.routes.walksToStations = true } }
    private val places = placesNorthOf(35.0, "a", "b", "c")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `with nothing changed in its record`() = runTest(dispatcher) {
        replan(byTransit())
        begin()
    }

    @Test
    fun `after its departure has passed`() = runTest(dispatcher) {
        replan(byTransit(leaving = "2026-12-20T09:00:00+09:00"))
        begin()
    }

    @Test
    fun `with a time an older version stored on the clock of the phone`() = runTest(dispatcher) {
        replan(byTransit(leaving = "2026-12-23T09:00:00+08:00"))
        assertEquals("2026-12-23T10:00:00+09:00", fixture.stored(TRIP).storedTour.transitAnchorTime)
        begin()
    }

    @Test
    fun `with the names of its places that came later`() = runTest(dispatcher) {
        val nameless = places.map { it.copy(name = CommonCopy.NAME_NOT_LOADED) }
        val draftId = requireNotNull(
            fixture.viewModel.prepareReplan(fixture.store(byTransit().copy(selectedPoints = nameless, orderedPoints = nameless))),
        )
        fixture.drafts.supplementPointNames(draftId, places.associate { it.id to it.name })
        generate()
        assertEquals(places, fixture.stored(TRIP).storedTour.selectedPoints)
        begin()
    }

    @Test
    fun `after it was kept for a map app`() = runTest(dispatcher) {
        replan(byTransit().forExternalMap())
        assertNull(fixture.stored(TRIP).storedTour.externalMap)
        begin()
    }

    @Test
    fun `after it was stopped on the way to its first place`() = runTest(dispatcher) {
        for (mode in listOf(TravelMode.WALK, TravelMode.BIKE, TravelMode.DRIVE, TravelMode.TRANSIT)) {
            val trip = if (mode == TravelMode.TRANSIT) byTransit() else byTransit().copy(mode = mode, mapProvider = MapProvider.GOOGLE)
            val onTheWay = NavigationProgress(TRIP, state = NavigationState.NAVIGATING, isStartAStop = true)
            // Another run of the app: this one knows no route of the trip.
            afterRestart().also { it.save(fromElsewhere(trip), onTheWay) }.stopTrip(TRIP)

            fixture.viewModel.configureSaved(fixture.stored(TRIP))
            generate()

            begin()
            fixture.repository.delete(TRIP)
        }
    }

    /** [trip] with the way from somewhere else to its first place and on through the others. */
    private suspend fun fromElsewhere(trip: TourPlan): TourPlan =
        fixture.planner.replanRemaining(trip, GeoPoint(34.9, 139.0), emptySet(), "2026-12-22T11:00:00+09:00", keepOrder = true)

    private suspend fun TestScope.replan(trip: TourPlan) {
        fixture.viewModel.configureSaved(fixture.store(trip))
        generate()
    }

    private fun TestScope.generate() {
        fixture.viewModel.generate()
        advanceUntilIdle()
        assertNull(fixture.state.errorMessage)
    }

    /** What guidance does with the trip: it reads it, begins and stores its first step. */
    private suspend fun begin() {
        val ready = loaded(fixture.repository)
        val first = NavigationEngine(ready.plan, ready.progress, ready.hasOldTimes).start().progress
        fixture.repository.noteRuntimeProgress(first)

        val stored = fixture.repository.saveProgressResultOnLatestPlan(ready.plan, ready.progress, first)

        assertEquals(first, stored.progress)
        assertEquals(first, afterRestart().get(TRIP)?.progress)
        fixture.repository.clearRuntimeProgress(TRIP)
    }

    private suspend fun loaded(repository: TourRepository): TripToGuide {
        val saved = requireNotNull(repository.get(TRIP))
        return requireNotNull(repository.readyToGuide(saved, now = fixture.clock::millis) { _, _ -> error("The route is there") })
    }

    private fun afterRestart() = TourRepository(fixture.dao, ApiHttpClient.defaultJson)

    /** From the first of its places through the others, now or at the chosen time. */
    private fun byTransit(leaving: String? = null) = TourPlan(
        id = TRIP,
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = places,
        orderedPoints = places,
        legs = emptyList(),
        mode = TravelMode.TRANSIT,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
        initialStart = places.first().coordinate,
        transitTimeMode = if (leaving == null) TransitTimeMode.NOW else TransitTimeMode.DEPART_AT,
        transitAnchorTime = leaving,
        mapProvider = MapProvider.TRANSITOUS,
    )

    private companion object {
        const val TRIP = "TEST_ONLY_TRIP"
    }
}
