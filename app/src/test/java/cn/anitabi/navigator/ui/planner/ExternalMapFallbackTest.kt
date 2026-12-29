package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.routing.NoRouteException
import cn.anitabi.navigator.core.routing.ProviderAwareRoadRoutingProvider
import cn.anitabi.navigator.core.routing.ProviderAwareTransitJourneyProvider
import cn.anitabi.navigator.core.routing.RoadRoute
import cn.anitabi.navigator.core.routing.RoadRouteSegment
import cn.anitabi.navigator.core.routing.RoutingProviderContext
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.TransitJourney
import cn.anitabi.navigator.core.routing.TransitJourneyQuery
import cn.anitabi.navigator.core.routing.TransitRideUnavailableException
import cn.anitabi.navigator.core.routing.TravelMatrix
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.data.local.TourPlanDao
import cn.anitabi.navigator.data.local.TourPlanEntity
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.security.KeyService
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
class ExternalMapFallbackTest {
    private val dispatcher = StandardTestDispatcher()
    private val routes = SwitchableRoutes()
    private val dao = InMemoryTourPlanDao()
    private val repository = TourRepository(dao, ApiHttpClient.defaultJson)
    private var territory = TerritoryRegion.MAINLAND_CHINA

    /** In a line from south to north, given in another order. */
    private val points = listOf(3, 1, 2).map { PilgrimagePoint("point-$it", "Point $it", GeoPoint(30.0 + it, 120.0)) }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a used up quota offers the same trip for a user selected map and saves nothing yet`() = runTest(dispatcher) {
        val viewModel = viewModel()
        routes.failure = ApiException.QuotaExhausted()
        viewModel.generate()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(PlannerProblem.ROUTE_SERVICE, state.problem)
        assertTrue(state.errorMessage, state.errorMessage.orEmpty().startsWith("路线查询次数用完了"))
        assertNull(state.plan)
        assertTrue(dao.entities.isEmpty())
        val offered = requireNotNull(state.externalMapPlan)
        assertEquals(ExternalMapApp.CHOOSE, offered.externalMap)
        assertEquals(listOf("point-3", "point-2", "point-1"), offered.orderedPoints.map { it.id })
        assertEquals(offered.orderedPoints.map { it.id }, offered.legs.map { it.destinationPointId })
    }

    @Test
    fun `taking the offer saves the trip and shows it like any other route`() = runTest(dispatcher) {
        val viewModel = viewModel()
        routes.failure = ApiException.QuotaExhausted()
        viewModel.generate()
        advanceUntilIdle()
        val callsBefore = routes.calls

        viewModel.useExternalMap()
        advanceUntilIdle()

        val state = viewModel.state.value
        val plan = requireNotNull(state.plan)
        assertNull(state.errorMessage)
        assertNull(state.externalMapPlan)
        assertFalse(state.isLoading)
        assertEquals(plan.orderedPoints, state.draftOrder)
        assertEquals("Nothing may be asked of a service again", callsBefore, routes.calls)

        val reopened = requireNotNull(TourRepository(dao, ApiHttpClient.defaultJson).get(plan.id))
        assertEquals(plan, reopened.plan)
        assertFalse(reopened.routeNeedsRefresh)
    }

    @Test
    fun `Japanese transit also lets the user choose the map`() = runTest(dispatcher) {
        territory = TerritoryRegion.JAPAN
        val viewModel = viewModel()
        viewModel.setMode(TravelMode.TRANSIT)
        routes.failure = ApiException.QuotaExhausted()
        viewModel.generate()
        advanceUntilIdle()

        assertEquals(PlannerProblem.ROUTE_SERVICE, viewModel.state.value.problem)
        val offered = requireNotNull(viewModel.state.value.externalMapPlan)
        assertEquals(ExternalMapApp.CHOOSE, offered.externalMap)
        assertEquals(TravelMode.TRANSIT, offered.mode)
        assertEquals(15, offered.dwellMinutes)
    }

    @Test
    fun `the order can still be changed without a service`() = runTest(dispatcher) {
        val viewModel = viewModel()
        routes.failure = ApiException.Network(IOException("TEST_ONLY"))
        viewModel.generate()
        advanceUntilIdle()
        viewModel.useExternalMap()
        advanceUntilIdle()

        viewModel.moveDraft(1, 2)
        viewModel.applyManualOrder()
        advanceUntilIdle()

        val plan = requireNotNull(viewModel.state.value.plan)
        assertNull(viewModel.state.value.errorMessage)
        assertEquals(ExternalMapApp.CHOOSE, plan.externalMap)
        assertEquals(listOf("point-3", "point-1", "point-2"), plan.orderedPoints.map { it.id })
        assertEquals(plan.orderedPoints.map { it.id }, plan.legs.map { it.destinationPointId })
        assertTrue(plan.isOrderByHand)
    }

    @Test
    fun `an input change takes the offer back`() = runTest(dispatcher) {
        val changes = listOf<(PlannerViewModel) -> Unit>(
            { it.setMode(TravelMode.DRIVE) },
            { it.setEndPolicy(EndPolicy.RETURN_TO_START) },
            { it.setStartPoint("point-2") },
            { it.setUseCurrentLocation() },
            { it.setFixedEndPoint("point-2") },
            { it.setObjective(RouteObjective.SHORTEST) },
            { it.setDwellMinutes("30") },
        )
        for (change in changes) {
            val viewModel = viewModel()
            routes.failure = ApiException.NoRoute()
            viewModel.generate()
            advanceUntilIdle()
            assertNotNull(viewModel.state.value.externalMapPlan)

            change(viewModel)

            assertNull(viewModel.state.value.externalMapPlan)
        }
    }

    @Test
    fun `planning a saved external trip again tries this app first`() = runTest(dispatcher) {
        val viewModel = viewModel()
        routes.failure = ApiException.QuotaExhausted()
        viewModel.generate()
        advanceUntilIdle()
        viewModel.useExternalMap()
        advanceUntilIdle()
        val id = requireNotNull(viewModel.state.value.plan).id

        viewModel.configureSaved(requireNotNull(repository.get(id)))
        viewModel.generate()
        advanceUntilIdle()
        assertNull(viewModel.state.value.plan)
        assertEquals(id, viewModel.state.value.externalMapPlan?.id)

        routes.failure = null
        viewModel.generate()
        advanceUntilIdle()
        val planned = requireNotNull(viewModel.state.value.plan)
        assertNull(planned.externalMap)
        assertTrue(planned.legs.all { it.distanceMeters > 0 })
        assertNull(requireNotNull(repository.get(id)).plan.externalMap)
    }

    @Test
    fun `a saved trip goes on after the stops already visited`() = runTest(dispatcher) {
        val viewModel = viewModel()
        routes.failure = null
        viewModel.generate()
        advanceUntilIdle()
        val plan = requireNotNull(viewModel.state.value.plan)
        val visited = NavigationProgress(plan.id, completedPointIds = setOf("point-3", "point-1"), state = NavigationState.PLANNED)
        repository.save(plan, visited)

        viewModel.configureSaved(requireNotNull(repository.get(plan.id)))
        routes.failure = ApiException.UpstreamUnavailable()
        viewModel.generate()
        advanceUntilIdle()
        viewModel.useExternalMap()
        advanceUntilIdle()

        val saved = requireNotNull(repository.get(plan.id))
        assertEquals(listOf("point-3", "point-1", "point-2"), saved.plan.orderedPoints.map { it.id })
        assertEquals(visited.copy(legIndex = 2), saved.progress)
        assertEquals("point-2", saved.plan.legs[2].destinationPointId)
    }

    @Test
    fun `a trip stopped before its first place is led to its start by the map app`() = runTest(dispatcher) {
        val viewModel = viewModel()
        routes.failure = null
        viewModel.generate()
        advanceUntilIdle()
        val plan = requireNotNull(viewModel.state.value.plan)
        // Guidance in this app counts the start from the first moment, wherever the user is.
        repository.save(plan, NavigationProgress(plan.id, completedPointIds = setOf("point-3"), state = NavigationState.PLANNED))

        viewModel.configureSaved(requireNotNull(repository.get(plan.id)))
        routes.failure = ApiException.UpstreamUnavailable()
        viewModel.generate()
        advanceUntilIdle()
        viewModel.useExternalMap()
        advanceUntilIdle()

        val saved = requireNotNull(repository.get(plan.id))
        assertEquals("point-3", saved.plan.legs[requireNotNull(saved.progress).legIndex].destinationPointId)
        assertEquals(emptySet<String>(), saved.storedTour.completedPointIds)
        assertTrue(saved.storedTour.isUnstarted)
    }

    @Test
    fun `only failures a map app can get around are offered one`() {
        val helpful = listOf(
            ApiException.QuotaExhausted(), ApiException.RateLimited(), ApiException.UpstreamUnavailable(),
            ApiException.BackendUnavailable(), ApiException.NoRoute(), ApiException.Network(IOException("TEST_ONLY")),
            // Something between the phone and the server answered, such as a firewall.
            ApiException.Http(status = 403),
            NoRouteException("TEST_ONLY"), TransitRideUnavailableException(),
            ApiException.KeyMissing(KeyService.GOOGLE), ApiException.KeyRejected(KeyService.GOOGLE, KeyProblem.INVALID),
        )
        val useless = listOf(
            ApiException.ClientUpgradeRequired(), ApiException.MixedMapProviders(), ApiException.RegionUnresolved(),
            ApiException.InvalidArgument(), MissingLocationPermissionException(), LocationUnavailableException("TEST_ONLY"),
            IllegalStateException("TEST_ONLY"),
        )
        assertEquals(emptyList<Throwable>(), helpful.filterNot(::isExternalMapFailure))
        assertEquals(emptyList<Throwable>(), useless.filter(::isExternalMapFailure))
    }

    private fun viewModel() = PlannerViewModel(
        planner = TourPlanner(
            roadProvider = routes,
            transitProvider = routes,
            classifyTerritory = { territory },
            regionDataVersion = { "TEST_ONLY-region-v1" },
        ),
        repository = repository,
        locationProvider = object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint = GeoPoint(30.0, 120.0)
        },
    ).also { it.configure(Anime(1, "TEST_ONLY"), points) }
}

/** Plans straight lines, or fails with [failure]. */
private class SwitchableRoutes : ProviderAwareRoadRoutingProvider, ProviderAwareTransitJourneyProvider {
    var failure: Exception? = null
    var calls = 0
        private set

    override suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
    ): TravelMatrix {
        answer()
        val costs = points.map { from -> points.map { to -> kotlin.math.abs(from.latitude - to.latitude) } }
        return TravelMatrix(costs, costs)
    }

    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>, context: RoutingProviderContext): RoadRoute {
        answer()
        return RoadRoute(
            points.zipWithNext { from, to ->
                RoadRouteSegment(
                    geometry = listOf(from, to),
                    steps = emptyList(),
                    distanceMeters = 100.0,
                    durationSeconds = 60.0,
                    provider = context.provider,
                )
            },
        )
    }

    override suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        context: RoutingProviderContext,
    ): TransitJourney {
        answer()
        error("TEST_ONLY")
    }

    override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney =
        error("Provider context is required")

    override suspend fun matrix(mode: TravelMode, points: List<GeoPoint>, objective: RouteObjective): TravelMatrix =
        error("Provider context is required")

    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute =
        error("Provider context is required")

    private fun answer() {
        calls += 1
        failure?.let { throw it }
    }
}

private class InMemoryTourPlanDao : TourPlanDao {
    val entities = linkedMapOf<String, TourPlanEntity>()

    override suspend fun get(id: String): TourPlanEntity? = entities[id]
    override suspend fun getMostRecent(): TourPlanEntity? = entities.values.lastOrNull()
    override suspend fun getIdsMostRecentFirst(): List<String> = entities.keys.reversed()
    override suspend fun upsert(entity: TourPlanEntity) {
        entities[entity.id] = entity
    }
    override suspend fun delete(id: String) { entities.remove(id) }
    override suspend fun finishLegacyMigration(id: String, storedTourJson: String, updatedAtEpochMillis: Long) = Unit
    override suspend fun recordMigrationError(id: String, message: String) = Unit
    override suspend fun getMostRecentMigrationError(): String? = null
}
