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
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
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

/** A phone that keeps Tokyo time plans trips in mainland China: what is asked and shown is the time there. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanningClockTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy {
        PlannerFixture(
            scope,
            clock = Clock.fixed(Instant.parse("2026-12-22T02:00:00Z"), ZoneId.of("Asia/Tokyo")),
            classify = { TerritoryRegion.MAINLAND_CHINA },
        )
    }
    private val viewModel get() = fixture.viewModel
    private val places = placesNorthOf(31.0, "a", "b", "c").map { it.copy(coordinate = GeoPoint(it.coordinate.latitude, 121.0)) }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a trip in a new order leaves at the same hour as the one before`() = runTest(dispatcher) {
        viewModel.configure(Anime(1, "TEST_ONLY"), places)
        viewModel.setMode(TravelMode.TRANSIT)
        generate()
        assertEquals(NOW_THERE, fixture.state.plan?.departureTime)

        viewModel.moveDraft(1, 2)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        assertEquals(listOf("a", "c", "b"), fixture.state.plan?.orderedPoints?.map { it.id })
        assertLeavesNow()
    }

    @Test
    fun `a saved trip planned again leaves at the hour it is there`() = runTest(dispatcher) {
        viewModel.configureSaved(fixture.store(trip()))
        generate()

        assertLeavesNow()
    }

    @Test
    fun `what is left of a stopped trip leaves at the hour it is there`() = runTest(dispatcher) {
        val stopped = NavigationProgress(TRIP, legIndex = 1, completedPointIds = setOf("a"), state = NavigationState.PLANNED)
        viewModel.configureSaved(fixture.store(trip().copy(initialStart = GeoPoint(31.0, 121.0)), stopped))
        generate()

        assertEquals(listOf("b", "c"), fixture.state.plan?.orderedPoints?.map { it.id })
        assertLeavesNow()
    }

    @Test
    fun `a chosen time that has passed becomes the hour it is there`() = runTest(dispatcher) {
        viewModel.configureSaved(fixture.store(leavingAt("2026-12-20T09:00:00+08:00")))
        generate()

        assertLeavesNow()
    }

    @Test
    fun `a time that was stored on the clock of the phone is the same moment on the clock there`() = runTest(dispatcher) {
        val id = viewModel.prepareReplan(fixture.store(leavingAt("2026-12-23T10:30:00+09:00")))
        advanceUntilIdle()
        generate()

        assertEquals("2026-12-23T09:30:00+08:00", fixture.routes.journeys.first().departureTime)
        assertEquals("2026-12-23T09:30:00+08:00", fixture.state.plan?.departureTime)
        assertEquals("2026-12-23T09:30:00+08:00", fixture.stored(TRIP).storedTour.transitAnchorTime)
        assertEquals("The time is kept, so there is nothing to tell", emptyList<String>(), fixture.state.notices)

        val reopened = fixture.reopenedPlanner()
        reopened.restoreDraft(requireNotNull(id))
        advanceUntilIdle()
        assertNull("The draft still says the same as the trip", reopened.state.value.draftRecoveryError)
        assertEquals("09:30", reopened.state.value.transitTime.toString())
    }

    /** Asked for and shown: AMap names no time of its own, so the card shows the one it was asked with. */
    private fun assertLeavesNow() {
        assertNotNull(fixture.state.errorMessage, fixture.state.plan)
        val firstOfRoute = fixture.routes.journeys[fixture.routes.journeys.size - requireNotNull(fixture.state.plan).legs.size]
        assertEquals(NOW_THERE, firstOfRoute.departureTime)
        assertEquals(NOW_THERE, fixture.state.plan?.departureTime)
        assertEquals("10:00", fixture.state.plan?.times(OffsetDateTime.parse(NOW_THERE).toInstant())?.departure)
    }

    private fun TestScope.generate() {
        viewModel.generate()
        advanceUntilIdle()
    }

    private fun leavingAt(time: String) = trip().copy(transitTimeMode = TransitTimeMode.DEPART_AT, transitAnchorTime = time)

    private fun trip() = TourPlan(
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
        transitTimeMode = TransitTimeMode.NOW,
        mapProvider = MapProvider.AMAP,
    )

    private companion object {
        const val TRIP = "TEST_ONLY_TRIP"

        /** Two in the morning in London, eleven in Tokyo. */
        const val NOW_THERE = "2026-12-22T10:00:00+08:00"
    }
}
