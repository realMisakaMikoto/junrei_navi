package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.ProviderAwareRoadRoutingProvider
import cn.anitabi.navigator.core.routing.ProviderAwareTransitJourneyProvider
import cn.anitabi.navigator.core.routing.RoadRoute
import cn.anitabi.navigator.core.routing.RoadRouteSegment
import cn.anitabi.navigator.core.routing.RoutingProviderContext
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.TransitJourney
import cn.anitabi.navigator.core.routing.TransitJourneyQuery
import cn.anitabi.navigator.core.routing.TravelMatrix
import cn.anitabi.navigator.data.local.TourPlanDao
import cn.anitabi.navigator.data.local.TourPlanEntity
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.MemoryDraftStorage
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.navigation.LocationUnavailableException
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A planner whose services answer from memory and remember what they were asked. */
internal class PlannerFixture(
    scope: CoroutineScope,
    val clock: Clock = Clock.fixed(Instant.parse("2026-12-22T02:00:00Z"), ZoneId.of("Asia/Shanghai")),
    classify: (GeoPoint) -> TerritoryRegion? = { TerritoryRegion.OTHER },
) {
    val routes = RecordedRoutes()
    val dao = MemoryTourDao()
    val repository = TourRepository(dao, ApiHttpClient.defaultJson)
    val draftStorage = MemoryDraftStorage()

    /** Saved trips that are walked to the end, as the draft repository is told. */
    val completedTours = mutableSetOf<String>()
    val drafts = PlannerDraftRepository(draftStorage, scope, isTourComplete = { it in completedTours })
    var isOffline = false
    var positionRequests = 0
        private set

    /** Where the user is; throws when that can not be found out. */
    var position: suspend () -> GeoPoint = { throw LocationUnavailableException("TEST_ONLY") }

    val planner = TourPlanner(
        roadProvider = routes,
        transitProvider = routes,
        classifyTerritory = classify,
        regionDataVersion = { "TEST_ONLY-region-v1" },
    )

    val viewModel = PlannerViewModel(
        planner = planner,
        repository = repository,
        locationProvider = object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint {
                positionRequests += 1
                return position()
            }
        },
        clock = clock,
        draftRepository = drafts,
        classify = classify,
        isOffline = { isOffline },
    )

    val state: PlannerUiState get() = viewModel.state.value

    suspend fun store(plan: TourPlan, progress: NavigationProgress? = null): SavedTour {
        repository.saveUnresolved(plan, progress)
        dao.writes = 0
        return requireNotNull(repository.get(plan.id))
    }

    suspend fun stored(id: String): SavedTour = requireNotNull(repository.get(id))

    /** The planner of the next launch: the same phone, and nothing left in memory but what was stored. */
    fun reopenedPlanner() = PlannerViewModel(
        planner = planner,
        repository = TourRepository(dao, ApiHttpClient.defaultJson),
        locationProvider = object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint = error("Opening a draft asks for nothing")
        },
        clock = clock,
        draftRepository = drafts,
    )
}

/** Places [ids] in a line to the north, a bit more than a kilometre apart. */
internal fun placesNorthOf(latitude: Double, vararg ids: String): List<PilgrimagePoint> =
    ids.mapIndexed { index, id -> PilgrimagePoint(id, "Place $id", GeoPoint(latitude + (index + 1) * 0.01, 139.0)) }

/** Straight lines at walking pace, or [failure]; [gate] holds the answer back. */
internal class RecordedRoutes : ProviderAwareRoadRoutingProvider, ProviderAwareTransitJourneyProvider {
    val roads = mutableListOf<List<GeoPoint>>()
    val journeys = mutableListOf<TransitJourneyQuery>()
    var matrices = 0
        private set
    var failure: Exception? = null
    var gate: CompletableDeferred<Unit>? = null

    /** Whether each journey begins with the way to a station, half way to the place. */
    var walksToStations = false

    val requests: Int get() = roads.size + journeys.size + matrices

    override suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
    ): TravelMatrix {
        matrices += 1
        answer()
        val costs = points.map { from -> points.map { to -> abs(from.latitude - to.latitude) } }
        return TravelMatrix(costs, costs)
    }

    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>, context: RoutingProviderContext): RoadRoute {
        roads += points
        answer()
        return RoadRoute(
            points.zipWithNext { from, to -> RoadRouteSegment(listOf(from, to), emptyList(), 100.0, 60.0, provider = context.provider) },
        )
    }

    override suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        context: RoutingProviderContext,
    ): TransitJourney {
        journeys += query
        answer()
        val departure = query.departureTime?.let(OffsetDateTime::parse) ?: OffsetDateTime.parse(query.arrivalTime).minusMinutes(RIDE_MINUTES)
        val station = GeoPoint((from.latitude + to.latitude) / 2, (from.longitude + to.longitude) / 2)
        val stops = if (walksToStations) listOf(from, station, to) else listOf(from, to)
        return TransitJourney(
            legs = stops.zipWithNext { start, end ->
                TourLeg(
                    start, end, TravelMode.TRANSIT, listOf(start, end), emptyList(), 100.0, RIDE_MINUTES * 60.0 / (stops.size - 1),
                    source = "TEST_ONLY", provider = context.provider,
                )
            },
            departureTime = departure.toString(),
            arrivalTime = departure.plusMinutes(RIDE_MINUTES).toString(),
        )
    }

    override suspend fun matrix(mode: TravelMode, points: List<GeoPoint>, objective: RouteObjective): TravelMatrix =
        error("Provider context is required")

    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute = error("Provider context is required")

    override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney =
        error("Provider context is required")

    private suspend fun answer() {
        gate?.await()
        failure?.let { throw it }
    }

    private companion object {
        const val RIDE_MINUTES = 10L
    }
}

internal class MemoryTourDao : TourPlanDao {
    val entities = linkedMapOf<String, TourPlanEntity>()
    var writes = 0
    var failWrites = false

    /** Runs when a trip has just been written and whoever wrote it does not know yet. */
    var onWritten: () -> Unit = {}

    /** Runs when a trip is about to be read. */
    var onRead: () -> Unit = {}

    /** As with the real storage, one who no longer waits for the answer gets none. */
    override suspend fun get(id: String): TourPlanEntity? {
        currentCoroutineContext().ensureActive()
        onRead()
        return entities[id]
    }

    override suspend fun getMostRecent(): TourPlanEntity? = entities.values.maxByOrNull { it.updatedAtEpochMillis }
    override suspend fun getIdsMostRecentFirst(): List<String> = entities.keys.reversed()
    override suspend fun upsert(entity: TourPlanEntity) {
        if (failWrites) throw IllegalStateException("TEST_ONLY storage is full")
        writes += 1
        entities[entity.id] = entity
        onWritten()
    }
    override suspend fun delete(id: String) {
        if (failWrites) throw IllegalStateException("TEST_ONLY storage is full")
        entities.remove(id)
    }
    override suspend fun finishLegacyMigration(id: String, storedTourJson: String, updatedAtEpochMillis: Long) = Unit
    override suspend fun recordMigrationError(id: String, message: String) = Unit
    override suspend fun getMostRecentMigrationError(): String? = null
}
