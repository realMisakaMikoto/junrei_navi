package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.observeTripLooks
import cn.anitabi.navigator.ui.copy.CommonCopy
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Names and pictures that reach a saved trip while it is planned again: they are no change of the trip. */
@OptIn(ExperimentalCoroutinesApi::class)
class LateLooksTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fixture by lazy { PlannerFixture(scope) }
    private val viewModel get() = fixture.viewModel
    private val named = placesNorthOf(35.0, "1::a", "1::b", "1::c")
    private val nameless = named.map { it.copy(name = CommonCopy.NAME_NOT_LOADED) }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `names that come while the route is looked up are kept along with it`() = runTest(dispatcher) {
        planAgainWhile(nameless) { namesArrive() }
        assertEquals(named.map { it.name }, storedNames())
    }

    @Test
    fun `so they are for a trip that an older version stored`() = runTest(dispatcher) {
        planAgainWhile(named.map { it.copy(name = CommonCopy.NAMELESS_PLACE) }) { namesArrive() }
        assertEquals(named.map { it.name }, storedNames())
    }

    @Test
    fun `a picture that comes while the route is looked up is kept along with it`() = runTest(dispatcher) {
        val picture = "https://image.anitabi.cn/points/synthetic/image.jpg"
        planAgainWhile(named.map { it.copy(imageUrl = null) }) {
            fixture.drafts.supplementPointImages(requireNotNull(fixture.state.draftId), mapOf("1::b" to picture))
        }
        assertEquals(picture, fixture.stored(TRIP).plan.orderedPoints[1].imageUrl)
    }

    @Test
    fun `the way out through a map app stays open once the names are there`() = runTest(dispatcher) {
        followTrips()
        fixture.position = { GeoPoint(35.0, 139.0) }
        fixture.routes.failure = ApiException.Network(IOException("TEST_ONLY"))
        viewModel.prepareReplan(fixture.store(trip(nameless)))
        viewModel.generate()
        advanceUntilIdle()
        assertNotNull(fixture.state.externalMapPlan)

        namesArrive()
        advanceUntilIdle()
        viewModel.useExternalMap()
        advanceUntilIdle()
        assertNull(fixture.state.errorMessage)
        assertNotNull(requireNotNull(fixture.state.plan).externalMap)
        assertEquals(named.map { it.name }, storedNames())
    }

    /** The route is written a moment after the names for it were read. */
    @Test
    fun `names that reach the record at the very last moment are not taken back`() = runTest(dispatcher) {
        val repository = fixture.repository
        val opened = fixture.store(trip(nameless))
        repository.supplementLooks(TRIP, named, isInHand = { false })

        val replanned = opened.plan.copy(initialStart = GeoPoint(35.001, 139.0))
        assertTrue(repository.saveReplannedIfCurrent(opened, replanned, NavigationProgress(TRIP)))
        assertEquals(named.map { it.name }, storedNames())
        assertEquals(replanned.initialStart, fixture.stored(TRIP).storedTour.start)

        val route = fixture.stored(TRIP).withNames(nameless)
        assertTrue(repository.publishRefreshedRouteIfCurrent(route, route.plan))
        assertEquals(named.map { it.name }, fixture.stored(TRIP).plan.orderedPoints.map { it.name })
    }

    /** The page of a start that failed holds the trip as it was then, and its way out through a map app stores it. */
    @Test
    fun `nor by a page that still shows the trip without them`() = runTest(dispatcher) {
        val shown = fixture.store(trip(nameless)).plan
        fixture.repository.supplementLooks(TRIP, named, isInHand = { false })

        val kept = fixture.repository.save(shown.forExternalMap(), NavigationProgress(TRIP))
        assertEquals(named.map { it.name }, storedNames())
        assertEquals("the map app is asked for them by name", named.map { it.name }, kept.orderedPoints.map { it.name })
        assertEquals(kept, fixture.stored(TRIP).plan)
    }

    /** Nobody sets out on any trip meanwhile. */
    private fun followTrips() =
        observeTripLooks(fixture.drafts, fixture.repository, scope, tripInHand = flowOf(null), isInHand = { false })

    private suspend fun TestScope.planAgainWhile(places: List<PilgrimagePoint>, arrive: () -> Unit) {
        followTrips()
        fixture.position = { GeoPoint(35.0, 139.0) }
        viewModel.prepareReplan(fixture.store(trip(places)))
        val answer = CompletableDeferred<Unit>().also { fixture.routes.gate = it }
        viewModel.generate()
        runCurrent()
        arrive()
        runCurrent()
        answer.complete(Unit)
        advanceUntilIdle()
        assertNull(fixture.state.errorMessage)
        assertEquals("the route is kept", requireNotNull(fixture.state.plan), fixture.stored(TRIP).plan)
    }

    private fun namesArrive() =
        fixture.drafts.supplementPointNames(requireNotNull(fixture.state.draftId), named.associate { it.id to it.name })

    private suspend fun storedNames() = fixture.stored(TRIP).storedTour.selectedPoints.map { it.name }

    private fun SavedTour.withNames(places: List<PilgrimagePoint>) = copy(
        storedTour = storedTour.copy(selectedPoints = places),
        plan = plan.copy(selectedPoints = places, orderedPoints = places),
    )

    private fun trip(places: List<PilgrimagePoint>) = TourPlan(
        id = TRIP, anime = Anime(1, "TEST_ONLY"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = places.first().coordinate,
    )

    private companion object {
        const val TRIP = "opened"
    }
}
