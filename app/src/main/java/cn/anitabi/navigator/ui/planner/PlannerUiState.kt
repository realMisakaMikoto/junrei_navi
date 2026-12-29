package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import java.time.LocalDate
import java.time.LocalTime

/** What kind of thing went wrong, so the card can name it and offer the one thing that helps. */
enum class PlannerProblem {
    /** No route came back. */
    ROUTE,

    /** The same, and the page where the route service is chosen can do something about it. */
    ROUTE_SERVICE,

    /** The trip begins where the user is, and the app may not know where that is. */
    START_LOCATION,

    /** The system's own location switch is off. */
    LOCATION_OFF,

    /** Everything is allowed, but no position arrived. */
    NO_POSITION,

    /** A route is there, but navigation may not start. */
    NAVIGATION,

    /** The phone did not keep what was planned. */
    SAVE,
}

/** A saved trip can be planned again unless it is under way. */
internal val REPLANNABLE_STATES = setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED)

data class PlannerUiState(
    val draftId: String? = null,
    val draftRecoveryError: String? = null,
    val isRestoringDraft: Boolean = false,
    val anime: Anime? = null,
    val selectedPoints: List<PilgrimagePoint> = emptyList(),
    val mode: TravelMode = TravelMode.WALK,
    val objective: RouteObjective = RouteObjective.FASTEST,
    val endPolicy: EndPolicy = EndPolicy.OPEN,
    val startPointId: String? = null,
    val useCurrentLocation: Boolean = false,
    val fixedEndPointId: String? = null,
    val transitTimeMode: TransitTimeMode = TransitTimeMode.NOW,
    val transitDate: LocalDate = LocalDate.of(1970, 1, 1),
    val transitTime: LocalTime = LocalTime.MIDNIGHT,
    val transitZoneId: String = "UTC",
    val transitRoutingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    val transitTravelModes: Set<TransitTravelMode> = emptySet(),
    /** Who plans transit for these points; AMap cannot plan arrive-by trips or filter vehicles. */
    val transitProvider: MapProvider? = null,
    val transitRegionError: String? = null,
    val dwellMinutesInput: String = "15",
    val schedule: cn.anitabi.navigator.core.model.DaySchedule? = null,
    val plan: TourPlan? = null,
    /** The saved trip this planner was opened from, whose places and settings stay as they are. */
    val restoredTourId: String? = null,
    val restoredNavigationState: NavigationState? = null,
    /** Places the saved trip has already been to. */
    val completedPointIds: Set<String> = emptySet(),
    /** Planning the saved trip again begins where the user is now, if that can be found out. */
    val replansFromHere: Boolean = false,
    /** Where the saved trip sets out, which need not be one of its places. */
    val savedStart: GeoPoint? = null,
    val manualOrigin: PilgrimagePoint? = null,
    val draftOrder: List<PilgrimagePoint> = emptyList(),
    val orderChanged: Boolean = false,
    val manualOrderRequested: Boolean = false,
    val isLoading: Boolean = false,
    /** The user asked for a saved trip to be planned again; it starts once the planner is on screen. */
    val isReplanRequested: Boolean = false,
    val plannedTransitSegments: Int = 0,
    val totalTransitSegments: Int = 0,
    val errorMessage: String? = null,
    val problem: PlannerProblem = PlannerProblem.ROUTE,
    /** Counts what went wrong, so the same failure told twice is noticed twice. */
    val errorSerial: Int = 0,
    val unavailableRouteSegment: UnavailableRouteSegment? = null,
    /** The same trip for a map app, offered after a failure that app may get around. */
    val externalMapPlan: TourPlan? = null,
    /** What the route in [plan] does otherwise than the saved trip said. */
    val notices: List<String> = emptyList(),
) {
    val canGenerate: Boolean
        get() = !isLoading && !isRestoringDraft && draftRecoveryError == null && anime != null && selectedPoints.isNotEmpty() &&
            (restoredNavigationState == null || restoredNavigationState in REPLANNABLE_STATES)

    val isSavedTrip: Boolean get() = restoredTourId != null

    /** A single place cannot be both where the trip begins and where it goes. */
    val startsHere: Boolean get() = manualOrigin == null && (useCurrentLocation || selectedPoints.size == 1)

    /** The chosen place the trip begins at; null when it begins where the user is. */
    val startPoint: PilgrimagePoint?
        get() = if (startsHere || manualOrigin != null) null else selectedPoints.firstOrNull { it.id == startPointId } ?: selectedPoints.firstOrNull()

    fun transitSegmentCount(): Int =
        selectedPoints.size -
            (if (startPoint == null) 0 else 1) +
            (if (endPolicy == EndPolicy.RETURN_TO_START) 1 else 0)

    fun canMove(fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex !in draftOrder.indices || toIndex !in draftOrder.indices) return false
        val isStartLocked = draftOrder.first().id == startPointId
        if (isStartLocked && (fromIndex == 0 || toIndex == 0)) return false
        val isEndLocked = endPolicy == EndPolicy.FIXED
        return !isEndLocked || fromIndex != draftOrder.lastIndex && toIndex != draftOrder.lastIndex
    }
}

data class UnavailableRouteSegment(
    val segmentNumber: Int,
    val segmentCount: Int,
    val origin: UnavailableRouteEndpoint,
    val destination: UnavailableRouteEndpoint,
)

data class UnavailableRouteEndpoint(
    val name: String,
    val coordinate: GeoPoint,
)

/** Tells what went wrong now; whatever was told before no longer holds. */
internal fun PlannerUiState.withError(message: String, problem: PlannerProblem = PlannerProblem.ROUTE): PlannerUiState =
    withoutRouteError().copy(errorMessage = message, problem = problem, errorSerial = errorSerial + 1)

internal fun PlannerUiState.withoutRouteError(): PlannerUiState = copy(
    errorMessage = null,
    problem = PlannerProblem.ROUTE,
    unavailableRouteSegment = null,
    externalMapPlan = null,
)

/** Another choice in the settings: a route or a failure found for the old one says nothing about it. */
internal fun PlannerUiState.withInputs(change: PlannerUiState.() -> PlannerUiState): PlannerUiState =
    if (isLoading) this else change().copy(plan = null, notices = emptyList()).withoutRouteError()

/**
 * A place put elsewhere by hand. Back in the order the route goes in, everything is as it was when
 * that route was made: nothing is left to be asked for, and the order is whose it was.
 */
internal fun PlannerUiState.withPlaceMoved(fromIndex: Int, toIndex: Int): PlannerUiState {
    if (isLoading || !canMove(fromIndex, toIndex)) return this
    val order = draftOrder.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }.toList()
    val isAsPlanned = plan != null && plan.orderedPoints.map(PilgrimagePoint::id) == order.map(PilgrimagePoint::id)
    return copy(
        draftOrder = order,
        orderChanged = !isAsPlanned,
        manualOrderRequested = !isAsPlanned || plan.isOrderByHand,
    ).withoutRouteError()
}

/** A route that has just been planned and stored. */
internal fun PlannerUiState.withPlan(plan: TourPlan, notices: List<String> = emptyList()): PlannerUiState =
    notLoading().withoutRouteError().copy(
        plan = plan,
        draftOrder = plan.orderedPoints,
        orderChanged = false,
        notices = notices,
    )

/** The settings without a route; an order made by hand stays one of them. */
internal fun PlannerUiState.withoutPlan(): PlannerUiState = copy(
    plan = null,
    draftOrder = if (manualOrderRequested) draftOrder else emptyList(),
    orderChanged = false,
    notices = emptyList(),
).withoutRouteError()

internal fun PlannerUiState.notLoading(): PlannerUiState =
    copy(isLoading = false, plannedTransitSegments = 0, totalTransitSegments = 0)
