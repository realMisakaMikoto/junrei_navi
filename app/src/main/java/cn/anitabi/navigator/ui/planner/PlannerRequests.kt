package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.routing.RoadPlanRequest
import cn.anitabi.navigator.core.routing.TransitPlanRequest
import cn.anitabi.navigator.core.routing.formatTransitDepartureTime
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private const val DEFAULT_STAY_MINUTES = 15

/** Google limits transit queries to the past 7 days and the next 100 days. */
internal const val TRANSIT_PAST_DAYS = 7L
internal const val TRANSIT_FUTURE_DAYS = 100L

/** The settings on screen as the route planner takes them; [start] is where the trip really begins. */
internal fun PlannerUiState.roadRequest(anime: Anime, start: GeoPoint) = RoadPlanRequest(
    anime = anime,
    selectedPoints = selectedPoints,
    start = start,
    startPointId = startPoint?.id,
    mode = mode,
    objective = objective,
    endPolicy = endPolicy,
    fixedEndPointId = fixedEndPointId,
    manualOrderPointIds = manualOrderIds(),
)

internal fun PlannerUiState.transitRequest(anime: Anime, start: GeoPoint, clock: Clock) = TransitPlanRequest(
    anime = anime,
    selectedPoints = selectedPoints,
    start = start,
    startPointId = startPoint?.id,
    endPolicy = endPolicy,
    fixedEndPointId = fixedEndPointId,
    manualOrderPointIds = manualOrderIds(),
    timeMode = transitTimeMode,
    anchorTime = formatTransitDepartureTime(
        resolveTransitAnchor(
            mode = transitTimeMode,
            date = transitDate,
            time = transitTime,
            now = currentTransitPlanningTime(clock.withZone(ZoneId.of(transitZoneId))),
        ).toOffsetDateTime(),
    ),
    routingPreference = transitRoutingPreference,
    transitTravelModes = transitTravelModes,
    dwellMinutes = dwellMinutesInput.toIntOrNull() ?: DEFAULT_STAY_MINUTES,
)

private fun PlannerUiState.manualOrderIds(): List<String>? =
    draftOrder.map(PilgrimagePoint::id).takeIf { manualOrderRequested }

internal fun resolveTransitAnchor(
    mode: TransitTimeMode,
    date: LocalDate,
    time: LocalTime,
    now: ZonedDateTime,
): ZonedDateTime {
    if (mode == TransitTimeMode.NOW) return now
    val selected = LocalDateTime.of(date, time).atZone(now.zone)
    if (selected.toInstant().isBefore(now.toInstant().minus(TRANSIT_PAST_DAYS, ChronoUnit.DAYS))) {
        throw InvalidTransitScheduleException(RouteErrorCopy.TRANSIT_PAST)
    }
    if (selected.toInstant().isAfter(now.toInstant().plus(TRANSIT_FUTURE_DAYS, ChronoUnit.DAYS))) {
        throw InvalidTransitScheduleException(RouteErrorCopy.TRANSIT_FUTURE)
    }
    return selected
}

/** [reason] is written for the user. */
class InvalidTransitScheduleException(val reason: String) : IllegalArgumentException(reason)

internal fun currentTransitPlanningTime(clock: Clock): ZonedDateTime = ZonedDateTime.now(clock)
