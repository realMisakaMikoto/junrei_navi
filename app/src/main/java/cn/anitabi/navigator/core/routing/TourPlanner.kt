package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.DaySchedule
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.isDomestic
import cn.anitabi.navigator.core.model.currentProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.externalMapLegs
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.core.navigation.wayFrom
import cn.anitabi.navigator.core.region.JapanRegion
import cn.anitabi.navigator.core.region.JourneyProviderResolutionException
import cn.anitabi.navigator.core.region.ResolvedJourneyProvider
import cn.anitabi.navigator.core.region.resolveJourneyProvider
import cn.anitabi.navigator.data.network.ApiException
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToLong
import kotlinx.coroutines.withTimeoutOrNull

class TourPlanner(
    private val roadProvider: RoadRoutingProvider,
    private val transitProvider: TransitJourneyProvider,
    private val optimizer: TourOptimizer = TourOptimizer(),
    private val classifyRegion: (GeoPoint) -> JapanRegion = { JapanRegion.NON_JAPAN },
    classifyTerritory: ((GeoPoint) -> TerritoryRegion?)? = null,
    internal val regionDataVersion: () -> String? = { null },
) {
    private val explicitTerritoryClassifier = classifyTerritory
    private val classifyTerritoryPoint: (GeoPoint) -> TerritoryRegion? = classifyTerritory ?: { point ->
        if (classifyRegion(point) == JapanRegion.JAPAN) TerritoryRegion.JAPAN else TerritoryRegion.OTHER
    }

    /** Who will plan public transport between these points: Baidu, Transitous or Google. */
    fun transitProvider(points: List<PilgrimagePoint>): MapProvider {
        require(points.isNotEmpty()) { "Select at least one pilgrimage point" }
        return routeProvider(TravelMode.TRANSIT, points.first().coordinate, points)
    }

    fun routeProvider(
        mode: TravelMode,
        start: GeoPoint,
        points: List<PilgrimagePoint>,
    ): MapProvider = resolveRouting(mode, start, points).provider

    suspend fun planRoad(request: RoadPlanRequest): TourPlan {
        require(request.mode != TravelMode.TRANSIT) { "Road planner requires drive, bike or walk mode" }
        require(request.selectedPoints.isNotEmpty()) { "Select at least one pilgrimage point" }
        val startPoint = request.startPointId?.let { id ->
            request.selectedPoints.singleOrNull { it.id == id }
                ?: throw IllegalArgumentException("Start point must be selected")
        }
        val stops = request.selectedPoints.filterNot { it.id == request.startPointId }
        require(stops.isNotEmpty()) { "At least one stop must remain after the start" }
        val fixedEndPointId = if (request.endPolicy == EndPolicy.FIXED) {
            val fixedId = requireNotNull(request.fixedEndPointId) { "A fixed end point is required" }
            stops.singleOrNull { it.id == fixedId }?.id
                ?: throw IllegalArgumentException("Fixed end must be a selected point other than the start")
        } else {
            null
        }
        val regionalRouting = resolveRouting(request.mode, request.start, request.selectedPoints)
        val routingContext = regionalRouting.routingContext()
        val initialOrder = explicitOrder(
            request.manualOrderPointIds, request.selectedPoints, request.startPointId,
            request.endPolicy, request.fixedEndPointId,
        )?.filterNot { it.id == request.startPointId } ?: orderRoadStops(
            start = request.start,
            stops = stops,
            mode = request.mode,
            objective = request.objective,
            endPolicy = request.endPolicy,
            fixedEndPointId = fixedEndPointId,
            returnTo = request.start,
            routingContext = routingContext,
        )
        val (orderedStops, routeCoordinates, route) = orderedRoad(
            request.start, initialOrder, request.mode, request.objective, request.endPolicy, request.start,
            routingContext, automatic = request.manualOrderPointIds == null,
            combineCoincident = request.manualOrigin || request.schedule != null,
        )
        val orderedPoints = listOfNotNull(startPoint) + orderedStops
        val legs = route.toTourLegs(
            points = routeCoordinates,
            mode = request.mode,
            destinationPointIds = orderedStops.map { it.id } +
                if (request.endPolicy == EndPolicy.RETURN_TO_START) listOf(null) else emptyList(),
        )
        return TourPlan(
            id = UUID.randomUUID().toString(),
            anime = request.anime,
            selectedPoints = request.selectedPoints,
            orderedPoints = orderedPoints,
            legs = legs,
            mode = request.mode,
            objective = request.objective,
            endPolicy = request.endPolicy,
            estimatedDurationSeconds = route.segments.sumOf { it.durationSeconds },
            attribution = legs.routeAttribution(routingContext.provider),
            dwellMinutes = request.dwellMinutes,
            schedule = request.schedule,
            initialStart = request.start,
            state = NavigationState.PLANNED,
            mapProvider = routingContext.provider,
            coordinateSystem = routingContext.responseCoordinateSystem,
            regionDataVersion = regionDataVersion(),
            isOrderByHand = request.manualOrderPointIds != null,
        )
    }

    /** The stops after the start in the user's own order, or by straight lines; asks no route service. */
    fun orderStopsOffline(
        start: GeoPoint,
        points: List<PilgrimagePoint>,
        startPointId: String?,
        endPolicy: EndPolicy,
        fixedEndPointId: String?,
        manualOrderPointIds: List<String>?,
    ): List<PilgrimagePoint> =
        explicitOrder(manualOrderPointIds, points, startPointId, endPolicy, fixedEndPointId)
            ?.filterNot { it.id == startPointId }
            ?: optimizer.approximateGlobalOrder(
                start = start,
                points = points.filterNot { it.id == startPointId },
                endPolicy = endPolicy,
                fixedEndPointId = fixedEndPointId,
            )

    suspend fun planTransit(
        request: TransitPlanRequest,
        onProgress: (completedSegments: Int, segmentCount: Int) -> Unit = { _, _ -> },
    ): TourPlan {
        require(request.selectedPoints.isNotEmpty()) { "Select at least one pilgrimage point" }
        require(request.dwellMinutes >= 0) { "Dwell time cannot be negative" }
        val regionalRouting = resolveRouting(TravelMode.TRANSIT, request.start, request.selectedPoints)
        if (regionalRouting.provider == MapProvider.BAIDU) {
            require(request.timeMode != TransitTimeMode.ARRIVE_BY) {
                "Baidu transit does not support arrive-by planning"
            }
            require(request.transitTravelModes.isEmpty()) { "Baidu transit does not support transit-mode filters" }
        }
        val routingContext = regionalRouting.routingContext()
        val startPoint = request.startPointId?.let { id ->
            request.selectedPoints.singleOrNull { it.id == id }
                ?: throw IllegalArgumentException("Start point must be selected")
        }
        val initialStops = orderStopsOffline(
            start = request.start,
            points = request.selectedPoints,
            startPointId = request.startPointId,
            endPolicy = request.endPolicy,
            fixedEndPointId = request.fixedEndPointId,
            manualOrderPointIds = request.manualOrderPointIds,
        )
        val initialRoute = buildTransitItinerary(
            start = request.start,
            orderedStops = initialStops,
            timeMode = request.timeMode,
            anchorTime = requireNotNull(request.anchorTime) { "In-app transit requires an anchor time" },
            routingPreference = request.routingPreference,
            transitTravelModes = request.transitTravelModes,
            dwellMinutes = request.dwellMinutes,
            schedule = request.schedule,
            returnToStart = request.endPolicy == EndPolicy.RETURN_TO_START,
            routingContext = routingContext,
            onProgress = onProgress,
        )
        val (orderedStops, itinerary) = if (routingContext.provider.isDomestic && request.manualOrderPointIds == null) {
            improveTransitEnd(request, initialStops, initialRoute, routingContext)
        } else initialStops to initialRoute
        return TourPlan(
            id = UUID.randomUUID().toString(),
            anime = request.anime,
            selectedPoints = request.selectedPoints,
            orderedPoints = listOfNotNull(startPoint) + orderedStops,
            legs = itinerary.legs,
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = request.endPolicy,
            estimatedDurationSeconds = itinerary.estimatedDurationSeconds(
                finalDwellMinutes = if (request.endPolicy == EndPolicy.RETURN_TO_START) 0 else
                    request.schedule?.stay(orderedStops.lastOrNull()?.id, request.dwellMinutes) ?: request.dwellMinutes,
            ),
            attribution = itinerary.legs.routeAttribution(routingContext.provider),
            departureTime = itinerary.departureTime,
            arrivalTime = itinerary.arrivalTime,
            transitTimeMode = request.timeMode,
            transitAnchorTime = if (request.timeMode == TransitTimeMode.NOW) {
                null
            } else {
                formatTransitDepartureTime(OffsetDateTime.parse(request.anchorTime))
            },
            transitRoutingPreference = request.routingPreference,
            transitTravelModes = request.transitTravelModes,
            dwellMinutes = request.dwellMinutes,
            schedule = request.schedule,
            initialStart = request.start,
            state = NavigationState.PLANNED,
            mapProvider = routingContext.provider,
            coordinateSystem = routingContext.responseCoordinateSystem,
            regionDataVersion = regionDataVersion(),
            isOrderByHand = request.manualOrderPointIds != null,
        )
    }

    /**
     * The way on from [currentLocation] through the places not visited yet. They are put in the
     * order that suits the new position, unless the order is to be kept, as one made by hand is.
     */
    suspend fun replanRemaining(
        plan: TourPlan,
        currentLocation: GeoPoint,
        completedPointIds: Set<String>,
        currentTime: String,
        keepOrder: Boolean = plan.isOrderByHand,
        missedRide: TransitLegDetails? = null,
        accessSeconds: Double = 0.0,
    ): TourPlan {
        val remaining = plan.orderedPoints.filterNot { it.id in completedPointIds }
        val originalStart = plan.initialStart ?: plan.legs.firstOrNull()?.from ?: currentLocation
        requirePlanRouting(plan, currentLocation, remaining, originalStart)
        val routingContext = plan.routingContext()
        if (remaining.isEmpty()) {
            val returnItinerary = if (plan.endPolicy != EndPolicy.RETURN_TO_START) {
                null
            } else if (plan.mode == TravelMode.TRANSIT) {
                buildTransitItinerary(
                    start = currentLocation,
                    orderedStops = emptyList(),
                    timeMode = TransitTimeMode.NOW,
                    anchorTime = currentTime,
                    accessSeconds = accessSeconds,
                    missedRide = missedRide,
                    routingPreference = plan.transitRoutingPreference,
                    transitTravelModes = plan.transitTravelModes,
                    dwellMinutes = plan.dwellMinutes,
                    schedule = plan.schedule,
                    returnToStart = true,
                    returnDestination = originalStart,
                    routingContext = routingContext,
                )
            } else {
                null
            }
            val returnLegs = if (plan.endPolicy != EndPolicy.RETURN_TO_START) {
                emptyList()
            } else if (plan.mode == TravelMode.TRANSIT) {
                requireNotNull(returnItinerary).legs
            } else {
                val coordinates = listOf(currentLocation, originalStart)
                roadDirections(plan.mode, coordinates, routingContext).toTourLegs(
                    points = coordinates,
                    mode = plan.mode,
                    destinationPointIds = listOf(null),
                )
            }
            return plan.copy(
                orderedPoints = emptyList(),
                legs = returnLegs,
                estimatedDurationSeconds = returnItinerary?.estimatedDurationSeconds() ?:
                    returnLegs.sumOf(TourLeg::durationSeconds),
                attribution = returnLegs.routeAttribution(routingContext.provider),
                departureTime = returnItinerary?.departureTime ?: plan.departureTime,
                arrivalTime = returnItinerary?.arrivalTime ?: plan.arrivalTime,
                transitTimeMode = if (plan.mode == TravelMode.TRANSIT) TransitTimeMode.NOW else plan.transitTimeMode,
                transitAnchorTime = if (plan.mode == TravelMode.TRANSIT) null else plan.transitAnchorTime,
                initialStart = originalStart,
                mapProvider = routingContext.provider,
                coordinateSystem = routingContext.responseCoordinateSystem,
            )
        }

        val legs: List<TourLeg>
        var transitItinerary: BuiltTransitItinerary? = null
        val orderedRemaining: List<PilgrimagePoint>
        val fixedEndPointId = remaining.last().id.takeIf { plan.endPolicy == EndPolicy.FIXED }
        if (plan.mode == TravelMode.TRANSIT) {
            orderedRemaining = if (keepOrder) remaining else optimizer.approximateGlobalOrder(
                start = currentLocation,
                points = remaining,
                endPolicy = plan.endPolicy,
                fixedEndPointId = fixedEndPointId,
                returnTo = originalStart,
            )
            transitItinerary = buildTransitItinerary(
                start = currentLocation,
                orderedStops = orderedRemaining,
                timeMode = TransitTimeMode.NOW,
                anchorTime = currentTime,
                accessSeconds = accessSeconds,
                missedRide = missedRide,
                routingPreference = plan.transitRoutingPreference,
                transitTravelModes = plan.transitTravelModes,
                dwellMinutes = plan.dwellMinutes,
                schedule = plan.schedule,
                returnToStart = plan.endPolicy == EndPolicy.RETURN_TO_START,
                returnDestination = originalStart,
                routingContext = routingContext,
            )
            legs = transitItinerary.legs
        } else {
            val initialOrder = if (keepOrder) remaining else orderRoadStops(
                start = currentLocation,
                stops = remaining,
                mode = plan.mode,
                objective = plan.objective,
                endPolicy = plan.endPolicy,
                fixedEndPointId = fixedEndPointId,
                returnTo = originalStart,
                routingContext = routingContext,
            )
            val (ordered, coordinates, road) = orderedRoad(
                currentLocation, initialOrder, plan.mode, plan.objective, plan.endPolicy, originalStart,
                routingContext, automatic = !keepOrder,
            )
            orderedRemaining = ordered
            legs = road.toTourLegs(
                points = coordinates,
                mode = plan.mode,
                destinationPointIds = orderedRemaining.map { it.id } +
                    if (plan.endPolicy == EndPolicy.RETURN_TO_START) listOf(null) else emptyList(),
            )
        }
        return plan.copy(
            orderedPoints = orderedRemaining,
            legs = legs,
            estimatedDurationSeconds = transitItinerary?.estimatedDurationSeconds(
                finalDwellMinutes = if (plan.endPolicy == EndPolicy.RETURN_TO_START) 0 else plan.stayAt(orderedRemaining.lastOrNull()?.id),
            ) ?: legs.sumOf(TourLeg::durationSeconds),
            attribution = legs.routeAttribution(routingContext.provider),
            departureTime = transitItinerary?.departureTime ?: plan.departureTime,
            arrivalTime = transitItinerary?.arrivalTime ?: plan.arrivalTime,
            transitTimeMode = if (plan.mode == TravelMode.TRANSIT) TransitTimeMode.NOW else plan.transitTimeMode,
            transitAnchorTime = if (plan.mode == TravelMode.TRANSIT) null else plan.transitAnchorTime,
            initialStart = originalStart,
            mapProvider = routingContext.provider,
            coordinateSystem = routingContext.responseCoordinateSystem,
        )
    }

    suspend fun rebuild(plan: TourPlan, orderedPoints: List<PilgrimagePoint>): TourPlan {
        require(
            orderedPoints.size == plan.selectedPoints.size &&
                orderedPoints.map { it.id }.toSet() == plan.selectedPoints.map { it.id }.toSet(),
        ) {
            "Manual order must contain every selected point exactly once"
        }
        val start = plan.initialStart ?: plan.legs.firstOrNull()?.from ?: orderedPoints.first().coordinate
        requirePlanRouting(plan, start, orderedPoints, plan.initialStart ?: start)
        plan.externalMap?.let { app -> return plan.copy(orderedPoints = orderedPoints).forExternalMap(app) }
        val routingContext = plan.routingContext()
        val visits = if (orderedPoints.firstOrNull()?.coordinate == start) orderedPoints.drop(1) else orderedPoints
        var transitItinerary: BuiltTransitItinerary? = null
        val legs = if (plan.mode == TravelMode.TRANSIT) {
            val timeMode = plan.transitTimeMode
            val anchorTime = if (timeMode == TransitTimeMode.NOW) {
                requireNotNull(plan.departureTime)
            } else {
                requireNotNull(plan.transitAnchorTime)
            }
            transitItinerary = buildTransitItinerary(
                start = start,
                orderedStops = visits,
                timeMode = timeMode,
                anchorTime = anchorTime,
                routingPreference = plan.transitRoutingPreference,
                transitTravelModes = plan.transitTravelModes,
                dwellMinutes = plan.dwellMinutes,
                schedule = plan.schedule,
                returnToStart = plan.endPolicy == EndPolicy.RETURN_TO_START,
                routingContext = routingContext,
            )
            transitItinerary.legs
        } else {
            val coordinates = buildRouteCoordinates(start, visits, plan.endPolicy)
            refreshChangedRoadLegs(
                plan = plan,
                coordinates = coordinates,
                destinationPointIds = visits.map { it.id } +
                    if (plan.endPolicy == EndPolicy.RETURN_TO_START) listOf(null) else emptyList(),
                routingContext = routingContext,
            )
        }
        return plan.copy(
            orderedPoints = orderedPoints,
            legs = legs,
            estimatedDurationSeconds = transitItinerary?.estimatedDurationSeconds(
                finalDwellMinutes = if (plan.endPolicy == EndPolicy.RETURN_TO_START) 0 else plan.stayAt(visits.lastOrNull()?.id),
            ) ?: legs.sumOf(TourLeg::durationSeconds),
            attribution = legs.routeAttribution(routingContext.provider),
            departureTime = transitItinerary?.departureTime ?: plan.departureTime,
            arrivalTime = transitItinerary?.arrivalTime ?: plan.arrivalTime,
            mapProvider = routingContext.provider,
            coordinateSystem = routingContext.responseCoordinateSystem,
        )
    }

    internal suspend fun rebuildActiveFutureSuffix(
        plan: TourPlan,
        start: GeoPoint,
        orderedFuturePoints: List<PilgrimagePoint>,
        transitAnchorTime: String,
        reusableRoadLegs: List<TourLeg>,
    ): ActiveFutureSuffix {
        val originalStart = plan.initialStart ?: start
        requirePlanRouting(plan, start, orderedFuturePoints, originalStart)
        if (plan.externalMap != null) {
            return ActiveFutureSuffix(
                legs = plan.externalMapLegs(start, orderedFuturePoints, returnTo = originalStart),
                estimatedDurationSeconds = 0.0,
            )
        }
        val routingContext = plan.routingContext()
        if (plan.mode == TravelMode.TRANSIT) {
            val itinerary = buildTransitItinerary(
                start = start,
                orderedStops = orderedFuturePoints,
                timeMode = TransitTimeMode.NOW,
                anchorTime = transitAnchorTime,
                routingPreference = plan.transitRoutingPreference,
                transitTravelModes = plan.transitTravelModes,
                dwellMinutes = plan.dwellMinutes,
                schedule = plan.schedule,
                returnToStart = plan.endPolicy == EndPolicy.RETURN_TO_START,
                returnDestination = originalStart,
                routingContext = routingContext,
            )
            return ActiveFutureSuffix(
                legs = itinerary.legs,
                estimatedDurationSeconds = itinerary.estimatedDurationSeconds(
                    finalDwellMinutes = if (plan.endPolicy == EndPolicy.RETURN_TO_START) {
                        0
                    } else {
                        plan.stayAt(orderedFuturePoints.lastOrNull()?.id)
                    },
                ),
                arrivalTime = itinerary.arrivalTime,
            )
        }

        val coordinates = listOf(start) + orderedFuturePoints.map(PilgrimagePoint::coordinate) +
            if (plan.endPolicy == EndPolicy.RETURN_TO_START) listOf(originalStart) else emptyList()
        val destinationPointIds = orderedFuturePoints.map(PilgrimagePoint::id) +
            if (plan.endPolicy == EndPolicy.RETURN_TO_START) listOf(null) else emptyList()
        val legs = if (coordinates.size < 2) {
            emptyList()
        } else {
            refreshChangedRoadLegs(
                plan = plan.copy(legs = reusableRoadLegs),
                coordinates = coordinates,
                destinationPointIds = destinationPointIds,
                routingContext = routingContext,
            )
        }
        return ActiveFutureSuffix(
            legs = legs,
            estimatedDurationSeconds = legs.sumOf(TourLeg::durationSeconds),
        )
    }

    /**
     * Only the last two movable visits can be exchanged without invalidating a long suffix of
     * departure times. One extra attempt, at most three directions, including the return or fixed end.
     * Without dated rides there is no evidence a new connection works, so keep the local order.
     */
    private suspend fun improveTransitEnd(
        request: TransitPlanRequest,
        stops: List<PilgrimagePoint>,
        baseline: BuiltTransitItinerary,
        context: RoutingProviderContext,
    ): Pair<List<PilgrimagePoint>, BuiltTransitItinerary> {
        val original = stops to baseline
        val index = stops.size - if (request.endPolicy == EndPolicy.FIXED) 3 else 2
        if (index < 0 || baseline.legs.none { it.transit != null }) return original
        val anchor = OffsetDateTime.parse(request.anchorTime)
        val finish = baseline.verifiedUntil(anchor, stops, request) ?: return original
        val at = baseline.verifiedUntil(anchor, stops, request, index) ?: return original
        val swapped = stops.toMutableList().also { java.util.Collections.swap(it, index, index + 1) }
        val suffix = try {
            withTimeoutOrNull(3_000L) {
                buildTransitItinerary(
                    start = stops.getOrNull(index - 1)?.coordinate ?: request.start,
                    orderedStops = swapped.drop(index),
                    timeMode = request.timeMode,
                    anchorTime = at.toString(),
                    routingPreference = request.routingPreference,
                    transitTravelModes = request.transitTravelModes,
                    dwellMinutes = request.dwellMinutes,
                    schedule = request.schedule,
                    returnToStart = request.endPolicy == EndPolicy.RETURN_TO_START,
                    returnDestination = request.start,
                    routingContext = context,
                )
            } ?: return original
        } catch (_: ApiException) {
            return original
        } catch (_: TransitSegmentUnavailableException) {
            return original
        } catch (_: TransitRideUnavailableException) {
            return original
        }
        val candidate = BuiltTransitItinerary(
            baseline.segments.take(index) + suffix.segments,
            if (index == 0) suffix.departureTime else baseline.departureTime,
            suffix.arrivalTime,
        )
        val alternative = candidate.verifiedUntil(anchor, swapped, request) ?: return original
        return if (alternative.isBefore(finish)) swapped to candidate else original
    }

    private suspend fun buildTransitItinerary(
        start: GeoPoint,
        orderedStops: List<PilgrimagePoint>,
        timeMode: TransitTimeMode,
        anchorTime: String,
        routingPreference: TransitRoutingPreference,
        transitTravelModes: Set<TransitTravelMode>,
        dwellMinutes: Int,
        schedule: DaySchedule?,
        returnToStart: Boolean,
        returnDestination: GeoPoint = start,
        accessSeconds: Double = 0.0,
        missedRide: TransitLegDetails? = null,
        routingContext: RoutingProviderContext,
        onProgress: (completedSegments: Int, segmentCount: Int) -> Unit = { _, _ -> },
    ): BuiltTransitItinerary {
        val destinations = orderedStops.map { it.coordinate } +
            if (returnToStart) listOf(returnDestination) else emptyList()
        val normalizedAnchor = formatTransitDepartureTime(OffsetDateTime.parse(anchorTime))
        if (destinations.isEmpty()) {
            return BuiltTransitItinerary(emptyList(), normalizedAnchor, normalizedAnchor)
        }
        val itinerary = if (timeMode == TransitTimeMode.ARRIVE_BY) {
            buildArriveByTransitItinerary(
                start = start,
                destinations = destinations,
                orderedStops = orderedStops,
                arrivalTime = normalizedAnchor,
                routingPreference = routingPreference,
                transitTravelModes = transitTravelModes,
                dwellMinutes = dwellMinutes,
                schedule = schedule,
                routingContext = routingContext,
                onProgress = onProgress,
            )
        } else {
            buildDepartAtTransitItinerary(
                start = start,
                destinations = destinations,
                orderedStops = orderedStops,
                departureTime = normalizedAnchor,
                accessSeconds = accessSeconds,
                missedRide = missedRide,
                routingPreference = routingPreference,
                transitTravelModes = transitTravelModes,
                dwellMinutes = dwellMinutes,
                schedule = schedule,
                routingContext = routingContext,
                onProgress = onProgress,
            )
        }
        if (itinerary.lacksExpectedRide()) throw TransitRideUnavailableException()
        return itinerary
    }

    private suspend fun buildDepartAtTransitItinerary(
        start: GeoPoint,
        destinations: List<GeoPoint>,
        orderedStops: List<PilgrimagePoint>,
        departureTime: String,
        missedRide: TransitLegDetails?,
        accessSeconds: Double,
        routingPreference: TransitRoutingPreference,
        transitTravelModes: Set<TransitTravelMode>,
        dwellMinutes: Int,
        schedule: DaySchedule?,
        routingContext: RoutingProviderContext,
        onProgress: (completedSegments: Int, segmentCount: Int) -> Unit,
    ): BuiltTransitItinerary {
        val segmentLegs = mutableListOf<List<TourLeg>>()
        var from = start
        var nextDeparture = departureTime
        var actualDeparture = departureTime
        var actualArrival = departureTime
        destinations.forEachIndexed { index, destination ->
            suspend fun lookup(time: String) = transitJourneyOrWalk(
                from = from,
                to = destination,
                query = TransitJourneyQuery(
                    departureTime = time,
                    routingPreference = routingPreference,
                    transitTravelModes = transitTravelModes,
                ),
                segmentIndex = index,
                segmentCount = destinations.size,
                routingContext = routingContext,
            )
            val journey = if (index == 0 && missedRide != null) {
                nextJourney(missedRide, OffsetDateTime.parse(nextDeparture).toInstant(), accessSeconds) { lookup(it.toString()) }
            } else lookup(nextDeparture)
            if (index == 0) {
                actualDeparture = formatTransitDepartureTime(OffsetDateTime.parse(journey.departureTime))
            }
            actualArrival = formatTransitDepartureTime(OffsetDateTime.parse(journey.arrivalTime))
            segmentLegs += journey.withDestinationPointId(orderedStops.getOrNull(index)?.id)
            onProgress(index + 1, destinations.size)
            if (index < destinations.lastIndex) {
                nextDeparture = formatTransitDepartureTime(
                    OffsetDateTime.parse(journey.arrivalTime).plusMinutes(
                        (schedule?.stay(orderedStops.getOrNull(index)?.id, dwellMinutes) ?: dwellMinutes).toLong(),
                    ),
                )
            }
            from = destination
        }
        return BuiltTransitItinerary(segmentLegs, actualDeparture, actualArrival)
    }

    private suspend fun buildArriveByTransitItinerary(
        start: GeoPoint,
        destinations: List<GeoPoint>,
        orderedStops: List<PilgrimagePoint>,
        arrivalTime: String,
        routingPreference: TransitRoutingPreference,
        transitTravelModes: Set<TransitTravelMode>,
        dwellMinutes: Int,
        schedule: DaySchedule?,
        routingContext: RoutingProviderContext,
        onProgress: (completedSegments: Int, segmentCount: Int) -> Unit,
    ): BuiltTransitItinerary {
        val origins = listOf(start) + destinations.dropLast(1)
        val segmentLegs = MutableList<List<TourLeg>>(destinations.size) { emptyList() }
        var previousArrivalDeadline = arrivalTime
        var actualDeparture = arrivalTime
        var actualArrival = arrivalTime
        var completedSegments = 0
        for (index in destinations.indices.reversed()) {
            val journey = transitJourneyOrWalk(
                from = origins[index],
                to = destinations[index],
                query = TransitJourneyQuery(
                    arrivalTime = previousArrivalDeadline,
                    routingPreference = routingPreference,
                    transitTravelModes = transitTravelModes,
                ),
                segmentIndex = index,
                segmentCount = destinations.size,
                routingContext = routingContext,
            )
            if (index == destinations.lastIndex) {
                actualArrival = formatTransitDepartureTime(OffsetDateTime.parse(journey.arrivalTime))
            }
            actualDeparture = formatTransitDepartureTime(OffsetDateTime.parse(journey.departureTime))
            segmentLegs[index] = journey.withDestinationPointId(orderedStops.getOrNull(index)?.id)
            completedSegments += 1
            onProgress(completedSegments, destinations.size)
            if (index > 0) {
                previousArrivalDeadline = formatTransitDepartureTime(
                    OffsetDateTime.parse(journey.departureTime).minusMinutes(
                        (schedule?.stay(orderedStops.getOrNull(index - 1)?.id, dwellMinutes) ?: dwellMinutes).toLong(),
                    ),
                )
            }
        }
        return BuiltTransitItinerary(segmentLegs, actualDeparture, actualArrival)
    }

    private suspend fun transitJourneyOrWalk(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        segmentIndex: Int,
        segmentCount: Int,
        routingContext: RoutingProviderContext,
    ): TransitJourney = if (from == to) {
        walkingConnector(from, to, query, routingContext)
    } else try {
        transitJourney(from, to, query, routingContext)
    } catch (transitFailure: ApiException.NoRoute) {
        try {
            walkingConnector(from, to, query, routingContext)
        } catch (walkingFailure: ApiException.NoRoute) {
            throw TransitSegmentUnavailableException(
                segmentNumber = segmentIndex + 1,
                segmentCount = segmentCount,
                from = from,
                to = to,
                cause = walkingFailure,
            )
        }
    }

    private suspend fun walkingConnector(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        routingContext: RoutingProviderContext,
    ): TransitJourney {
        val route = if (from == to) {
            RoadRoute(
                listOf(
                    RoadRouteSegment(
                        geometry = listOf(from),
                        steps = emptyList(),
                        distanceMeters = 0.0,
                        durationSeconds = 0.0,
                        provider = routingContext.provider,
                        coordinateSystem = routingContext.responseCoordinateSystem,
                    ),
                ),
            )
        } else {
            roadDirections(TravelMode.WALK, listOf(from, to), routingContext.walkingContext())
        }
        return route.toWalkingJourney(from, to, query)
    }

    private fun TransitJourney.withDestinationPointId(pointId: String?): List<TourLeg> =
        legs.mapIndexed { index, leg ->
            if (index == legs.lastIndex) leg.copy(destinationPointId = pointId) else leg
        }

    private fun buildRouteCoordinates(
        start: GeoPoint,
        orderedStops: List<PilgrimagePoint>,
        endPolicy: EndPolicy,
    ): List<GeoPoint> = listOf(start) + orderedStops.map { it.coordinate } +
        if (endPolicy == EndPolicy.RETURN_TO_START) listOf(start) else emptyList()

    private suspend fun orderRoadStops(
        start: GeoPoint,
        stops: List<PilgrimagePoint>,
        mode: TravelMode,
        objective: RouteObjective,
        endPolicy: EndPolicy,
        fixedEndPointId: String?,
        returnTo: GeoPoint,
        routingContext: RoutingProviderContext,
    ): List<PilgrimagePoint> {
        if (routingContext.provider.isDomestic) {
            return optimizer.approximateGlobalOrder(start, stops, endPolicy, fixedEndPointId, returnTo)
        }
        return optimizer.orderByRoad(start, stops, endPolicy, fixedEndPointId, returnTo) { locations ->
            val matrix = roadMatrixProvider(mode, locations, objective, routingContext)
            when (objective) {
                RouteObjective.FASTEST -> matrix.durations
                RouteObjective.SHORTEST -> matrix.distances
            }
        }
    }

    private suspend fun orderedRoad(
        start: GeoPoint,
        stops: List<PilgrimagePoint>,
        mode: TravelMode,
        objective: RouteObjective,
        endPolicy: EndPolicy,
        returnTo: GeoPoint,
        context: RoutingProviderContext,
        automatic: Boolean,
        combineCoincident: Boolean = false,
    ): OrderedRoad {
        val coordinates = listOf(start) + stops.map { it.coordinate } +
            if (endPolicy == EndPolicy.RETURN_TO_START) listOf(returnTo) else emptyList()
        suspend fun directions(path: List<GeoPoint>) =
            roadDirections(mode, path, context, combineCoincident || context.provider.isDomestic)
        val initial = OrderedRoad(stops, coordinates, directions(coordinates))
        if (!automatic || !context.provider.isDomestic) return initial
        return initial.improveDomesticOrder(objective, endPolicy == EndPolicy.FIXED, ::directions)
    }

    private suspend fun roadDirections(
        mode: TravelMode,
        locations: List<GeoPoint>,
        routingContext: RoutingProviderContext,
        combineCoincident: Boolean = false,
    ): RoadRoute {
        // A manual start may be the exact first camera position. Keep its arrival and
        // dwell event without asking a directions provider for a zero-distance route.
        val unique = if (combineCoincident) locations.filterIndexed { i, point -> i == 0 || point != locations[i - 1] } else locations
        if (unique.size != locations.size) {
            val routed = if (unique.size > 1) roadDirections(mode, unique, routingContext).segments.iterator()
                else emptyList<RoadRouteSegment>().iterator()
            return RoadRoute(locations.zipWithNext { from, to ->
                if (from == to) RoadRouteSegment(listOf(from), emptyList(), 0.0, 0.0,
                    routingContext.provider, routingContext.responseCoordinateSystem)
                else routed.next()
            })
        }
        val segments = TourRequestBatcher.routeBatches(locations).flatMap { batch ->
            roadDirectionsProvider(mode, batch, routingContext).segments
        }
        if (segments.size != locations.size - 1 || segments.any { !routingContext.accepts(it.provider, it.coordinateSystem) }) {
            throw ApiException.InvalidResponse(
                IllegalStateException("Route segments mix providers or coordinate systems"),
            )
        }
        return RoadRoute(segments)
    }

    private suspend fun refreshChangedRoadLegs(
        plan: TourPlan,
        coordinates: List<GeoPoint>,
        destinationPointIds: List<String?>,
        routingContext: RoutingProviderContext,
    ): List<TourLeg> {
        val legCount = coordinates.size - 1
        val usedLegIndexes = mutableSetOf<Int>()
        val refreshed = MutableList<TourLeg?>(legCount) { index ->
            val reusableIndex = plan.legs.indices.firstOrNull { candidateIndex ->
                candidateIndex !in usedLegIndexes && plan.legs[candidateIndex].let { candidate ->
                    candidate.mode == plan.mode &&
                        routingContext.accepts(candidate.provider, candidate.coordinateSystem) &&
                        candidate.from == coordinates[index] &&
                        candidate.to == coordinates[index + 1] &&
                        candidate.destinationPointId == destinationPointIds.getOrNull(index)
                }
            }
            if (reusableIndex == null) {
                null
            } else {
                usedLegIndexes += reusableIndex
                plan.legs[reusableIndex]
            }
        }
        val changedIndexes = refreshed.indices.filter { refreshed[it] == null }
        if (changedIndexes.isEmpty()) return refreshed.map { requireNotNull(it) }

        changedLegRanges(changedIndexes).forEach { range ->
            val requestPoints = coordinates.slice(range.first..range.last + 1)
            val segments = roadDirectionsProvider(plan.mode, requestPoints, routingContext).segments
            check(segments.size == range.count()) { "Route leg count does not match changed locations" }
            if (segments.any { !routingContext.accepts(it.provider, it.coordinateSystem) }) {
                throw ApiException.InvalidResponse(
                    IllegalStateException("Route segments mix providers or coordinate systems"),
                )
            }
            segments.forEachIndexed { offset, segment ->
                val index = range.first + offset
                refreshed[index] = TourLeg(
                    from = coordinates[index],
                    to = coordinates[index + 1],
                    mode = plan.mode,
                    geometry = segment.geometry,
                    steps = segment.steps,
                    distanceMeters = segment.distanceMeters,
                    durationSeconds = segment.durationSeconds,
                    source = segment.provider.routeSource(),
                    provider = segment.provider,
                    amapReason = segment.amapReason,
                    baiduPause = segment.baiduPause,
                    coordinateSystem = segment.coordinateSystem,
                    destinationPointId = destinationPointIds.getOrNull(index),
                )
            }
        }
        return refreshed.map { requireNotNull(it) }
    }

    private fun changedLegRanges(changedIndexes: List<Int>): List<IntRange> {
        val maxLegs = TourRequestBatcher.MAX_ROUTE_LOCATIONS - 1
        val ranges = mutableListOf<IntRange>()
        var start = changedIndexes.first()
        var end = start
        changedIndexes.drop(1).forEach { index ->
            if (index == end + 1 && index - start < maxLegs) {
                end = index
            } else {
                ranges += start..end
                start = index
                end = index
            }
        }
        ranges += start..end
        return ranges
    }

    /**
     * Asks once more for the way from the ride at [legIndex] of [plan] to the next place, as the
     * timetable had it, to see how its rides are running now. The plan itself stays as it is.
     */
    suspend fun wayAsItRuns(plan: TourPlan, legIndex: Int, plannedDepartureMillis: Long): List<TourLeg> {
        val way = plan.wayFrom(legIndex)
        val leavesAt = Instant.ofEpochMilli(plannedDepartureMillis) - TIME_TO_THE_PLATFORM
        val query = TransitJourneyQuery(
            departureTime = leavesAt.truncatedTo(ChronoUnit.SECONDS).toString(),
            routingPreference = plan.transitRoutingPreference,
            transitTravelModes = plan.transitTravelModes,
        )
        return transitJourney(way.first().from, way.last().to, query, plan.routingContext()).legs
    }

    /** Read-only departure board. Only the chosen stop pair is sent, never the phone position. */
    internal suspend fun departuresFrom(plan: TourPlan, index: Int, after: Instant): List<String> {
        val leg = plan.legs.getOrNull(index) ?: return emptyList()
        val ride = leg.transit ?: return emptyList()
        val query = TransitJourneyQuery(
            departureTime = after.truncatedTo(ChronoUnit.SECONDS).toString(),
            routingPreference = plan.transitRoutingPreference,
            transitTravelModes = plan.transitTravelModes,
        )
        val journey = transitJourney(leg.from, leg.to, query, plan.routingContext())
        val same = journey.legs.firstNotNullOfOrNull(TourLeg::transit)
            ?.takeIf { it.sameServiceAs(ride) && !it.cancelled && it.arrivalStop == ride.arrivalStop } ?: return emptyList()
        return (listOfNotNull(same.departureTime) + same.laterDepartures).filter {
            (timetableMillisOrNull(it) ?: Long.MIN_VALUE) >= after.toEpochMilli()
        }
    }

    private suspend fun transitJourney(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        routingContext: RoutingProviderContext,
    ): TransitJourney {
        val provider = transitProvider as? ProviderAwareTransitJourneyProvider
            ?: requireGoogleOnlyProvider(routingContext, "transit") { transitProvider }
        val journey = if (provider is ProviderAwareTransitJourneyProvider) {
            provider.journey(from, to, query, routingContext)
        } else {
            provider.journey(from, to, query)
        }
        // Google may have planned the ride in Japan, or the walk that stands in for one.
        val acceptedContexts = setOf(routingContext, routingContext.walkingContext())
        if (acceptedContexts.none { accepted -> journey.legs.all { accepted.accepts(it.provider, it.coordinateSystem) } }) {
            throw ApiException.InvalidResponse(
                IllegalStateException("Transit legs mix providers or coordinate systems"),
            )
        }
        return journey
    }

    private suspend fun roadMatrixProvider(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        routingContext: RoutingProviderContext,
    ): TravelMatrix {
        val provider = roadProvider as? ProviderAwareRoadRoutingProvider
            ?: requireGoogleOnlyProvider(routingContext, "road matrix") { roadProvider }
        // A window's first point is where it starts; ordering never asks how to get back to it.
        return if (provider is ProviderAwareRoadRoutingProvider) {
            provider.matrixFromStart(mode, points, objective, routingContext)
        } else {
            provider.matrix(mode, points, objective)
        }
    }

    private suspend fun roadDirectionsProvider(
        mode: TravelMode,
        points: List<GeoPoint>,
        routingContext: RoutingProviderContext,
    ): RoadRoute {
        val provider = roadProvider as? ProviderAwareRoadRoutingProvider
            ?: requireGoogleOnlyProvider(routingContext, "road route") { roadProvider }
        return if (provider is ProviderAwareRoadRoutingProvider) {
            provider.directions(mode, points, routingContext)
        } else {
            provider.directions(mode, points)
        }
    }

    private fun <T> requireGoogleOnlyProvider(
        routingContext: RoutingProviderContext,
        operation: String,
        provider: () -> T,
    ): T {
        require(routingContext == RoutingProviderContext.GOOGLE) {
            "$operation provider does not support explicit regional dispatch"
        }
        return provider()
    }

    private fun resolveRouting(
        mode: TravelMode,
        start: GeoPoint,
        points: List<PilgrimagePoint>,
    ): ResolvedJourneyProvider = resolveRoutingCoordinates(
        mode = mode,
        start = start,
        destinations = points.map(PilgrimagePoint::coordinate),
    )

    private fun resolveRoutingCoordinates(
        mode: TravelMode,
        start: GeoPoint,
        destinations: List<GeoPoint>,
    ): ResolvedJourneyProvider = try {
        resolveJourneyProvider(
            start = start,
            destinations = destinations,
            mode = mode,
            classify = classifyTerritoryPoint,
        )
    } catch (exception: JourneyProviderResolutionException.MixedTransitRegions) {
        if (explicitTerritoryClassifier == null) throw MixedTransitRegionException()
        throw exception
    }

    private fun requirePlanRouting(
        plan: TourPlan,
        start: GeoPoint,
        orderedPoints: List<PilgrimagePoint>,
        returnDestination: GeoPoint,
    ) {
        val destinations = orderedPoints.map(PilgrimagePoint::coordinate) +
            if (plan.endPolicy == EndPolicy.RETURN_TO_START) listOf(returnDestination) else emptyList()
        val resolved = resolveRoutingCoordinates(plan.mode, start, destinations)
        require(resolved.provider == plan.mapProvider.currentProvider) {
            "Map provider no longer matches the current journey"
        }
    }

}

/** Route services count a few minutes from the street to the train, also for somebody who starts at the station. */
private val TIME_TO_THE_PLATFORM: Duration = Duration.ofMinutes(5)

private fun ResolvedJourneyProvider.routingContext(): RoutingProviderContext = RoutingProviderContext(provider)

private fun TourPlan.routingContext(): RoutingProviderContext {
    require(coordinateSystem == CoordinateSystem.WGS84) { "Tour routes must be WGS-84" }
    return RoutingProviderContext(mapProvider.currentProvider)
}

/** Never reuse an old mainland leg when rebuilding a new SDK route. */
private fun RoutingProviderContext.accepts(provider: MapProvider, coordinateSystem: CoordinateSystem): Boolean =
    coordinateSystem == responseCoordinateSystem &&
        provider == this.provider

/** Whole seconds only: Transitous takes the microseconds of an Android clock for another day. */
private val transitDepartureTimeFormatter = DateTimeFormatterBuilder()
    .append(DateTimeFormatter.ISO_LOCAL_DATE)
    .appendLiteral('T')
    .appendPattern("HH:mm:ss")
    .appendOffsetId()
    .toFormatter(Locale.ROOT)

internal fun formatTransitDepartureTime(value: OffsetDateTime): String =
    transitDepartureTimeFormatter.format(value)

data class RoadPlanRequest(
    val anime: Anime,
    val selectedPoints: List<PilgrimagePoint>,
    val start: GeoPoint,
    val startPointId: String? = null,
    val mode: TravelMode,
    val objective: RouteObjective,
    val endPolicy: EndPolicy,
    val fixedEndPointId: String? = null,
    val manualOrderPointIds: List<String>? = null,
    /** The stay at each place. The route is the same with any, but guidance waits that long before it goes on. */
    val dwellMinutes: Int = 15,
    val schedule: DaySchedule? = null,
    val manualOrigin: Boolean = false,
)

/** About twenty minutes on foot: closer than this, nobody waits for a ride. */
internal const val SHORT_WALK_METERS = 1_500.0

private fun List<TourLeg>.isShortWalk(): Boolean {
    if (isEmpty() || any { it.mode != TravelMode.WALK }) return false
    // The straight line too: a route may claim no length at all.
    val straight = TourOptimizer.haversineMeters(first().from, last().to)
    return maxOf(straight, sumOf(TourLeg::distanceMeters)) <= SHORT_WALK_METERS
}

data class TransitPlanRequest(
    val anime: Anime,
    val selectedPoints: List<PilgrimagePoint>,
    val start: GeoPoint,
    val startPointId: String? = null,
    val endPolicy: EndPolicy,
    val fixedEndPointId: String? = null,
    val manualOrderPointIds: List<String>? = null,
    val timeMode: TransitTimeMode,
    val anchorTime: String? = null,
    val routingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    val transitTravelModes: Set<TransitTravelMode> = emptySet(),
    val dwellMinutes: Int = 15,
    val schedule: DaySchedule? = null,
)

private data class BuiltTransitItinerary(
    /** The legs of each stretch between two stops. */
    val segments: List<List<TourLeg>>,
    val departureTime: String,
    val arrivalTime: String,
) {
    val legs: List<TourLeg> = segments.flatten()

    /**
     * True when walking would only hide that no ride was found. Stops a short walk apart need no
     * ride, so a trip of nothing else is planned as the walk it is.
     */
    fun lacksExpectedRide(): Boolean =
        legs.none { it.mode == TravelMode.TRANSIT } && segments.any { !it.isShortWalk() }

    /** Walks and dwell advance the clock. A dated departure before that clock is unreachable. */
    fun verifiedUntil(
        start: OffsetDateTime,
        stops: List<PilgrimagePoint>,
        request: TransitPlanRequest,
        count: Int = segments.size,
    ): OffsetDateTime? {
        var at = start
        for (index in 0 until count) {
            for (leg in segments[index]) {
                if (leg.mode != TravelMode.TRANSIT) {
                    at = at.plusSeconds(leg.durationSeconds.roundToLong())
                    continue
                }
                val ride = leg.transit ?: return null
                val departure = ride.departureTime?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: return null
                val arrival = ride.arrivalTime?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: return null
                if (departure.isBefore(at) || !arrival.isAfter(departure)) return null
                at = arrival
            }
            val id = stops.getOrNull(index)?.id ?: continue
            at = at.plusMinutes((request.schedule?.stay(id, request.dwellMinutes) ?: request.dwellMinutes).toLong())
        }
        return at
    }

    fun estimatedDurationSeconds(finalDwellMinutes: Int = 0): Double =
        Duration.between(
            OffsetDateTime.parse(departureTime),
            OffsetDateTime.parse(arrivalTime),
        ).seconds.coerceAtLeast(0).toDouble() + finalDwellMinutes * 60.0
}

internal data class ActiveFutureSuffix(
    val legs: List<TourLeg>,
    val estimatedDurationSeconds: Double,
    val arrivalTime: String? = null,
)

class TransitSegmentUnavailableException(
    val segmentNumber: Int,
    val segmentCount: Int,
    val from: GeoPoint,
    val to: GeoPoint,
    cause: Throwable? = null,
) : Exception("Transit segment $segmentNumber of $segmentCount has no transit or walking route", cause)

class TransitRideUnavailableException : Exception("Transit itinerary contains no transit ride")

class MixedTransitRegionException : IllegalArgumentException("Transit cannot join places in Japan with places elsewhere")

/** Explicit user order bypasses only optimization, retaining regional checks and normal route windows. */
private fun explicitOrder(
    ids: List<String>?,
    points: List<PilgrimagePoint>,
    startPointId: String?,
    endPolicy: EndPolicy,
    fixedEndPointId: String?,
): List<PilgrimagePoint>? {
    if (ids == null) return null
    val byId = points.associateBy(PilgrimagePoint::id)
    require(ids.size == points.size && ids.toSet() == byId.keys) { "Manual order must contain every selected point exactly once" }
    require(startPointId == null || ids.firstOrNull() == startPointId) { "Manual order must preserve the selected start" }
    require(endPolicy != EndPolicy.FIXED || fixedEndPointId != null && ids.lastOrNull() == fixedEndPointId) {
        "Manual order must preserve the fixed end"
    }
    return ids.map(byId::getValue)
}
