package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** The chosen time in words. [now] is the clock where the places are; a time it has passed says so. */
internal fun transitScheduleLabel(
    mode: TransitTimeMode,
    date: LocalDate,
    time: LocalTime,
    now: LocalDateTime,
): String {
    if (mode == TransitTimeMode.NOW) return PlannerCopy.NOW
    val dayAndTime = "${CommonCopy.day(date, now.toLocalDate())} ${time.format(DateTimeFormatter.ofPattern("HH:mm"))}"
    val label = if (mode == TransitTimeMode.ARRIVE_BY) PlannerCopy.arriveBefore(dayAndTime) else PlannerCopy.departAt(dayAndTime)
    return if (LocalDateTime.of(date, time) < now.truncatedTo(ChronoUnit.MINUTES)) PlannerCopy.passed(label) else label
}

internal fun transitPreferenceLabel(preference: TransitRoutingPreference): String = when (preference) {
    TransitRoutingPreference.RECOMMENDED -> PlannerCopy.BEST
    TransitRoutingPreference.LESS_WALKING -> PlannerCopy.LESS_WALKING
    TransitRoutingPreference.FEWER_TRANSFERS -> PlannerCopy.FEWER_TRANSFERS
}

internal fun transitTravelModeLabel(mode: TransitTravelMode): String = when (mode) {
    TransitTravelMode.BUS -> PlannerCopy.BUS
    TransitTravelMode.SUBWAY -> PlannerCopy.SUBWAY
    TransitTravelMode.TRAIN -> PlannerCopy.TRAIN
    TransitTravelMode.LIGHT_RAIL -> PlannerCopy.LIGHT_RAIL
}

internal fun transitTravelModesLabel(storedModes: Set<TransitTravelMode>): String {
    if (storedModes.isEmpty()) return PlannerCopy.ALL_VEHICLES
    return allTransitTravelModes
        .filter(storedModes::contains)
        .joinToString("、", transform = ::transitTravelModeLabel)
}

internal fun transitOptionsSummaryLabel(
    preference: TransitRoutingPreference,
    storedModes: Set<TransitTravelMode>,
): String = "${transitPreferenceLabel(preference)} · ${transitTravelModesLabel(storedModes)}"

internal fun loadingRouteLabel(state: PlannerUiState): String {
    if (state.mode != TravelMode.TRANSIT || state.totalTransitSegments <= 0) return PlannerCopy.GENERATING
    val completed = state.plannedTransitSegments.coerceIn(0, state.totalTransitSegments)
    return if (completed < state.totalTransitSegments) {
        PlannerCopy.lookingUp(completed + 1, state.totalTransitSegments)
    } else {
        PlannerCopy.PUTTING_TOGETHER
    }
}
