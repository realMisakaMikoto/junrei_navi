package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.navigation.TripEnds
import cn.anitabi.navigator.ui.navigation.ends
import cn.anitabi.navigator.ui.navigation.savedTripEnds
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
import org.junit.Before
import org.junit.Test

/** Where a saved trip begins and that it leads back, on the cards that plan it again. */
@OptIn(ExperimentalCoroutinesApi::class)
class SavedTripEndsTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val places = placesNorthOf(35.0, "a", "b", "c")
    private val oldStart = GeoPoint(35.0, 139.0)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a trip planned again from here begins at the current position`() = runTest(dispatcher) {
        fixture.position = { GeoPoint(35.02, 139.02) }
        open(fixture.store(trip()))
        assertEquals(TripEnds(start = "当前位置"), fixture.state.savedTripEnds())

        fixture.viewModel.generate()
        advanceUntilIdle()

        assertEquals(places, fixture.state.plan?.orderedPoints)
        assertEquals(TripEnds(start = "当前位置"), fixture.state.savedTripEnds())
    }

    @Test
    fun `a route from the old start is not said to begin at the current position`() = runTest(dispatcher) {
        open(fixture.store(trip()))
        fixture.viewModel.generate()
        advanceUntilIdle()

        assertEquals(listOf(SavedTripCopy.OLD_START), fixture.state.notices)
        assertEquals(TripEnds(start = "出发时的位置"), fixture.state.savedTripEnds())
    }

    @Test
    fun `a trip stopped on the way has set out already`() = runTest(dispatcher) {
        open(fixture.store(trip(), NavigationProgress(TRIP, legIndex = 1, completedPointIds = setOf("a"))))
        assertEquals(TripEnds(start = "出发时的位置"), fixture.state.savedTripEnds())
    }

    @Test
    fun `a round trip from one of its places says so also after it was planned again on the way`() = runTest(dispatcher) {
        val roundTrip = trip().copy(initialStart = places.first().coordinate, endPolicy = EndPolicy.RETURN_TO_START)
        val onTheWay = roundTrip.copy(orderedPoints = places.drop(2))
        val reached = NavigationProgress(TRIP, completedPointIds = linkedSetOf("a", "b"), state = NavigationState.PLANNED)
        for (saved in listOf(fixture.store(roundTrip), fixture.store(onTheWay, reached))) {
            open(saved)
            assertEquals(TripEnds(back = "回到出发点"), fixture.state.savedTripEnds())
        }
    }

    /** The card takes the place of the trip's own page, so both say the same. */
    private fun open(saved: SavedTour) {
        fixture.viewModel.configureSaved(saved)
        assertEquals(saved.storedTour.ends(), fixture.state.savedTripEnds())
    }

    private fun trip() = TourPlan(
        id = TRIP, anime = Anime(1, "Test"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = oldStart,
        regionDataVersion = "TEST_ONLY-region-v1",
    )

    private companion object {
        const val TRIP = "TEST_ONLY-trip"
    }
}
