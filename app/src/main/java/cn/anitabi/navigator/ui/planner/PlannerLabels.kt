package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import cn.anitabi.navigator.ui.copy.PlannerCopy

internal fun transitScheduleLabel(
    mode: TransitTimeMode,
    date: LocalDate,
    time: LocalTime,
    today: LocalDate,
): String {
    if (mode == TransitTimeMode.NOW) return "现在出发"
    val dateLabel = when {
        date == today -> "今天"
        date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
        else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
    }
    val timeLabel = time.format(DateTimeFormatter.ofPattern("HH:mm"))
    val action = if (mode == TransitTimeMode.ARRIVE_BY) "前到达" else "出发"
    return "$dateLabel $timeLabel $action"
}

internal fun transitPreferenceLabel(preference: TransitRoutingPreference): String = when (preference) {
    TransitRoutingPreference.RECOMMENDED -> PlannerCopy.BEST
    TransitRoutingPreference.LESS_WALKING -> PlannerCopy.LESS_WALKING
    TransitRoutingPreference.FEWER_TRANSFERS -> PlannerCopy.FEWER_TRANSFERS
}

internal fun transitTravelModeLabel(mode: TransitTravelMode): String = when (mode) {
    TransitTravelMode.BUS -> "公交"
    TransitTravelMode.SUBWAY -> "地铁"
    TransitTravelMode.TRAIN -> "火车"
    TransitTravelMode.LIGHT_RAIL -> "轻轨"
}

internal fun transitTravelModesLabel(storedModes: Set<TransitTravelMode>): String {
    if (storedModes.isEmpty()) return "全部方式"
    return allTransitTravelModes
        .filter(storedModes::contains)
        .joinToString("、", transform = ::transitTravelModeLabel)
}

internal fun transitOptionsSummaryLabel(
    preference: TransitRoutingPreference,
    storedModes: Set<TransitTravelMode>,
): String = "${transitPreferenceLabel(preference)} · ${transitTravelModesLabel(storedModes)}"

internal fun loadingRouteLabel(state: PlannerUiState): String {
    if (state.transitExecutionStrategy == TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN) {
        return "正在生成分段行程"
    }
    if (state.mode != TravelMode.TRANSIT || state.totalTransitSegments <= 0) return PlannerCopy.GENERATING
    val completed = state.plannedTransitSegments.coerceIn(0, state.totalTransitSegments)
    return if (completed < state.totalTransitSegments) {
        "正在查询第 ${completed + 1}/${state.totalTransitSegments} 段"
    } else {
        "正在整理完整路线"
    }
}
