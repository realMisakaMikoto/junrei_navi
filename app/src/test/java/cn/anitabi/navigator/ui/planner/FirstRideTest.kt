package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TransitJourneyQuery
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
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

/** Routes whose first ride has left. The clock of these tests stands at 11:00 in Tokyo. */
@OptIn(ExperimentalCoroutinesApi::class)
class FirstRideTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel
    private val now get() = fixture.clock.instant()
    private val work = Anime(1, "TEST_ONLY")
    private val places = placesNorthOf(35.0, "a", "b")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `the first ride of a route is missed once it has left`() {
        val left = ride("2026-12-22T10:12:00+09:00")
        val ahead = ride("2026-12-22T11:20:00+09:00")
        assertEquals(left.transit, trip(walk(), left, ahead).missedRide(now))
        assertNull("The walk to the station still makes it", trip(walk(), ahead).missedRide(now))
        assertNull(trip(ahead, left).missedRide(now))
    }

    @Test
    fun `a ride without a time of its own is never missed`() {
        val byAmap = trip(walk(), ride(departure = null)).copy(departureTime = "2026-12-22T08:00:00+08:00")
        assertNull("The trip was asked for two hours ago", byAmap.missedRide(now))
        assertNull(trip(walk()).copy(departureTime = "2026-12-22T08:00:00+08:00").missedRide(now))
        assertNull(trip(ride("10:12")).missedRide(now))
        assertNull(trip().missedRide(now))
    }

    @Test
    fun `a route for a chosen time leaves now once its first ride is gone`() = runTest(dispatcher) {
        viewModel.configure(work, places)
        viewModel.setMode(TravelMode.TRANSIT)
        viewModel.setTransitSchedule(TransitTimeMode.DEPART_AT, LocalDate.of(2026, 12, 22), LocalTime.of(9, 0))
        generate()
        assertNotNull(fixture.state.errorMessage, fixture.state.plan)

        viewModel.leaveNow()
        assertEquals("The card says what will be asked for", TransitTimeMode.NOW, fixture.state.transitTimeMode)
        generate()

        assertLeavesNow(fixture.routes.journeys.last())
        assertNotNull(fixture.state.errorMessage, fixture.state.plan)
    }

    @Test
    fun `leaving now keeps the route on screen and its places when that is what was asked for`() = runTest(dispatcher) {
        viewModel.configure(work, places)
        viewModel.setMode(TravelMode.TRANSIT)
        generate()
        val before = fixture.state

        viewModel.leaveNow()

        assertNotNull(before.plan)
        assertEquals(before, fixture.state)
    }

    @Test
    fun `a saved trip whose ride has left leaves now and says so`() = runTest(dispatcher) {
        open(chosen = TransitTimeMode.ARRIVE_BY, anchor = "2026-12-22T12:00:00+09:00", ride = "2026-12-22T10:12:00+09:00")
        viewModel.leaveNow()
        assertEquals("The planner may not change a saved trip", TransitTimeMode.ARRIVE_BY, fixture.state.transitTimeMode)
        generate()

        assertLeavesNow(fixture.routes.journeys.first())
        assertEquals(listOf(PreviewCopy.LEAVES_NOW), fixture.state.notices)
        assertEquals(TransitTimeMode.NOW, fixture.stored(TRIP).storedTour.transitTimeMode)
    }

    @Test
    fun `a saved trip that still catches its ride keeps the time that was chosen`() = runTest(dispatcher) {
        open(chosen = TransitTimeMode.ARRIVE_BY, anchor = "2026-12-22T12:00:00+09:00", ride = "2026-12-22T11:20:00+09:00")
        generate()

        assertNotNull(fixture.routes.journeys.first().arrivalTime)
        assertEquals(emptyList<String>(), fixture.state.notices)
    }

    @Test
    fun `a saved trip whose time has passed says that`() = runTest(dispatcher) {
        open(chosen = TransitTimeMode.DEPART_AT, anchor = "2026-12-22T10:00:00+09:00", ride = "2026-12-22T10:12:00+09:00")
        generate()

        assertLeavesNow(fixture.routes.journeys.first())
        assertEquals(listOf(SavedTripCopy.TIME_PASSED), fixture.state.notices)
    }

    private suspend fun open(chosen: TransitTimeMode, anchor: String, ride: String) {
        fixture.repository.saveGenerated(trip(ride(ride)).copy(transitTimeMode = chosen, transitAnchorTime = anchor))
        viewModel.configureSaved(fixture.stored(TRIP))
    }

    private fun TestScope.generate() {
        viewModel.generate()
        advanceUntilIdle()
    }

    private fun assertLeavesNow(asked: TransitJourneyQuery) {
        assertNull("The same time would only find the ride that has left", asked.arrivalTime)
        assertEquals(now, asked.departureTime?.let(OffsetDateTime::parse)?.toInstant())
    }

    private fun walk() = leg(TravelMode.WALK, transit = null)

    private fun ride(departure: String?) =
        leg(TravelMode.TRANSIT, TransitLegDetails("TRAIN", departureTime = departure, departureTimeZone = "Asia/Tokyo"))

    private fun leg(mode: TravelMode, transit: TransitLegDetails?) = TourLeg(
        from = places[0].coordinate,
        to = places[1].coordinate,
        mode = mode,
        geometry = emptyList(),
        steps = emptyList(),
        distanceMeters = 900.0,
        durationSeconds = 300.0,
        source = "TEST_ONLY",
        transit = transit,
    )

    private fun trip(vararg legs: TourLeg) = TourPlan(
        id = TRIP,
        anime = work,
        selectedPoints = places,
        orderedPoints = places,
        legs = legs.toList(),
        mode = TravelMode.TRANSIT,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 300.0,
        attribution = emptyList(),
        initialStart = places.first().coordinate,
        transitTimeMode = TransitTimeMode.NOW,
        mapProvider = MapProvider.GOOGLE,
    )

    private companion object {
        const val TRIP = "TEST_ONLY_TRIP"
    }
}
