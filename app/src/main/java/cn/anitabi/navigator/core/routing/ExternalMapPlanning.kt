package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import java.util.UUID

/**
 * The journey of [request] for a map app, for when it cannot be planned here. The stops keep the
 * user's own order, or are put in order by straight lines, so this works without any service.
 */
fun TourPlanner.planForExternalMap(request: RoadPlanRequest): TourPlan = TourPlan(
    id = UUID.randomUUID().toString(),
    anime = request.anime,
    selectedPoints = request.selectedPoints,
    orderedPoints = request.selectedPoints.startPoint(request.startPointId) + orderStopsOffline(
        start = request.start,
        points = request.selectedPoints,
        startPointId = request.startPointId,
        endPolicy = request.endPolicy,
        fixedEndPointId = request.fixedEndPointId,
        manualOrderPointIds = request.manualOrderPointIds,
    ),
    legs = emptyList(),
    mode = request.mode,
    objective = request.objective,
    endPolicy = request.endPolicy,
    estimatedDurationSeconds = 0.0,
    attribution = emptyList(),
    dwellMinutes = request.dwellMinutes,
    schedule = request.schedule,
    initialStart = request.start,
    state = NavigationState.PLANNED,
    mapProvider = routeProvider(request.mode, request.start, request.selectedPoints),
    regionDataVersion = regionDataVersion(),
    isOrderByHand = request.manualOrderPointIds != null,
).forExternalMap()

/** As for a road journey. The map app only plans for now, so the chosen time is kept but not used. */
fun TourPlanner.planForExternalMap(request: TransitPlanRequest): TourPlan = TourPlan(
    id = UUID.randomUUID().toString(),
    anime = request.anime,
    selectedPoints = request.selectedPoints,
    orderedPoints = request.selectedPoints.startPoint(request.startPointId) + orderStopsOffline(
        start = request.start,
        points = request.selectedPoints,
        startPointId = request.startPointId,
        endPolicy = request.endPolicy,
        fixedEndPointId = request.fixedEndPointId,
        manualOrderPointIds = request.manualOrderPointIds,
    ),
    legs = emptyList(),
    mode = TravelMode.TRANSIT,
    objective = RouteObjective.FASTEST,
    endPolicy = request.endPolicy,
    estimatedDurationSeconds = 0.0,
    attribution = emptyList(),
    transitTimeMode = request.timeMode,
    transitAnchorTime = request.anchorTime.takeUnless { request.timeMode == TransitTimeMode.NOW },
    transitRoutingPreference = request.routingPreference,
    transitTravelModes = request.transitTravelModes,
    dwellMinutes = request.dwellMinutes,
    schedule = request.schedule,
    initialStart = request.start,
    state = NavigationState.PLANNED,
    mapProvider = routeProvider(TravelMode.TRANSIT, request.start, request.selectedPoints),
    regionDataVersion = regionDataVersion(),
    isOrderByHand = request.manualOrderPointIds != null,
).forExternalMap()

private fun List<PilgrimagePoint>.startPoint(id: String?): List<PilgrimagePoint> = filter { it.id == id }
