package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.search.withPlaces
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

/** Settings chosen for transit in Japan, and what becomes of them when the places are in mainland China. */
@OptIn(ExperimentalCoroutinesApi::class)
class TransitLimitsTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy {
        PlannerFixture(scope, classify = { if (it.longitude < 130) TerritoryRegion.MAINLAND_CHINA else TerritoryRegion.JAPAN })
    }
    private val viewModel get() = fixture.viewModel
    private val work = Anime(1, "TEST_ONLY")
    private val inJapan = placesNorthOf(35.0, "a", "b")
    private val inChina = placesNorthOf(31.0, "c", "d").map { it.copy(coordinate = GeoPoint(it.coordinate.latitude, 121.0)) }
    private val evening = LocalTime.of(18, 0)
    private val tomorrow = LocalDate.of(2026, 12, 23)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a time of arrival and a choice of vehicles made in Japan do not stop a trip in China`() = runTest(dispatcher) {
        arriveByWithoutSubway()

        moveTo(inChina)
        val shown = fixture.state.withinTransitLimits()
        assertEquals("The card says what will be asked for", TransitTimeMode.NOW, shown.transitTimeMode)
        assertEquals(emptySet<TransitTravelMode>(), shown.transitTravelModes)
        generate()

        assertNotNull(fixture.state.errorMessage, fixture.state.plan)
        val asked = fixture.routes.journeys.last()
        assertEquals("The trip leaves now", fixture.clock.instant(), asked.departureTime?.let(OffsetDateTime::parse)?.toInstant())
        assertNull(asked.arrivalTime)
        assertEquals(emptySet<TransitTravelMode>(), asked.transitTravelModes)
    }

    @Test
    fun `the choice holds again as soon as the places are in Japan`() = runTest(dispatcher) {
        arriveByWithoutSubway()
        moveTo(inChina)
        generate()

        moveTo(inJapan)
        assertEquals(fixture.state, fixture.state.withinTransitLimits())
        generate()

        assertNotNull(fixture.state.errorMessage, fixture.state.plan)
        val asked = fixture.routes.journeys.last()
        assertNotNull(asked.arrivalTime)
        assertEquals(setOf(TransitTravelMode.BUS, TransitTravelMode.TRAIN, TransitTravelMode.LIGHT_RAIL), asked.transitTravelModes)
    }

    @Test
    fun `a time of departure is known in China too`() = runTest(dispatcher) {
        viewModel.configure(work, inChina)
        viewModel.setMode(TravelMode.TRANSIT)
        viewModel.setTransitSchedule(TransitTimeMode.DEPART_AT, tomorrow, evening)

        assertEquals(TransitTimeMode.DEPART_AT, fixture.state.withinTransitLimits().transitTimeMode)
        generate()

        val leaves = fixture.routes.journeys.last().departureTime?.let(OffsetDateTime::parse)
        assertEquals(evening, leaves?.atZoneSameInstant(fixture.clock.zone)?.toLocalTime())
    }

    private fun TestScope.arriveByWithoutSubway() {
        viewModel.configure(work, inJapan)
        viewModel.setMode(TravelMode.TRANSIT)
        viewModel.setTransitSchedule(TransitTimeMode.ARRIVE_BY, tomorrow, evening)
        viewModel.toggleTransitTravelMode(TransitTravelMode.SUBWAY)
        advanceUntilIdle()
    }

    /** As the home screen does it: the same draft with other places, opened again. */
    private fun TestScope.moveTo(places: List<PilgrimagePoint>) {
        val id = requireNotNull(fixture.state.draftId)
        fixture.drafts.update(id) { it.withPlaces(listOf(work), work, places) }
        viewModel.restoreDraft(id)
        advanceUntilIdle()
        assertEquals(places, fixture.state.selectedPoints)
    }

    private fun TestScope.generate() {
        viewModel.generate()
        advanceUntilIdle()
    }
}
