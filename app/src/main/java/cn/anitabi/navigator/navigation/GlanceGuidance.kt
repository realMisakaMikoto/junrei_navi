package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.navigation.PlaceClock
import cn.anitabi.navigator.ui.navigation.activeLegIndex
import cn.anitabi.navigator.ui.navigation.arrival
import cn.anitabi.navigator.ui.navigation.placeGlance
import cn.anitabi.navigator.ui.navigation.rideName
import java.time.Instant
import kotlin.math.roundToInt

/** All surfaces use the same fix, station ordinal and arrival estimate. None of them run a second navigator. */
internal data class GlanceGuidance(
    val chip: String,
    val symbol: String,
    val action: String,
    val detail: String,
    val riding: Boolean = false,
) {
    val words get() = listOf(action, detail).filter(String::isNotEmpty).joinToString("，")
}

internal fun glanceGuidance(
    plan: TourPlan,
    state: NavigationRuntimeState,
    title: String,
    clock: PlaceClock,
    now: Instant = Instant.now(),
): GlanceGuidance? {
    if (!state.isRunning || plan.externalMap != null || state.progress?.isPaused == true ||
        state.progress?.state !in setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP)
    ) return null
    val index = activeLegIndex(plan, state)
    val leg = plan.legs.getOrNull(index) ?: return null
    val ride = leg.transit
    val position = state.rideProgress?.takeIf { it.legIndex == index }
    val unreliable = state.isLocationLost || state.isLocationStale || state.isExactLocationMissing
    val arrival = if (unreliable || state.hasOldTimes || state.isRerouting) null else {
        placeGlance(plan, state, now)?.arrival(clock, now)?.let { "预计 $it 到达" }
    }
    if (state.isRerouting || state.errorMessage != null) {
        return GlanceGuidance("更新", "…", state.errorMessage ?: "重新规划中", title)
    }
    if (ride != null) {
        val waiting = position?.onBoard != true
        val left = position?.remaining?.takeUnless { unreliable && !position.estimated }
        val estimated = position?.estimated == true
        val prefix = if (estimated) "约" else ""
        val station = if (waiting) ride.departureStop else ride.arrivalStop
        val gate = if (waiting) ride.departureEntrance?.let(TransitCopy::entrance) else ride.arrivalExit?.let(TransitCopy::exit)
        val chip = when {
            waiting -> "候车"
            left == null -> if (unreliable || position.locating) "定位中" else "乘车"
            left == 0 -> "${prefix}下车"
            left == 1 && !estimated -> "下站下车"
            else -> "$prefix${left}站"
        }
        val what = when {
            waiting -> "候车"
            left == null -> if (unreliable || position.locating) "定位中" else "乘车中"
            left == 0 -> "请下车"
            left == 1 -> "下一站下车"
            else -> "还剩 $left 站"
        }
        val action = listOfNotNull(leg.rideName(), "预计".takeIf { estimated }?.plus(what) ?: what).joinToString(" · ")
        val detail = listOfNotNull(station, gate, arrival).joinToString(" · ")
        return GlanceGuidance(chip, left?.let { "${it}站" } ?: "车", action, detail, riding = true)
    }
    if (unreliable) return GlanceGuidance("定位中", "…", "位置暂不可用", title)
    val cue = state.guidance
    val arrow = cue?.turn.arrow()
    val meters = cue?.distanceMeters?.takeIf { it.isFinite() && it >= 0 }
    val chip = when {
        meters == null -> if (cue?.turn == TurnKind.ARRIVE) "到达" else arrow
        meters >= 1_000 -> "$arrow${(meters / 1000).roundToInt()}km"
        else -> "$arrow${meters.roundToInt()}m"
    }
    val action = if (cue?.turn == null || cue.turn == TurnKind.ARRIVE || cue.instruction.isBlank()) title
        else if (meters == null || meters < 8) cue.instruction else "${CommonCopy.distance(meters)}后${cue.instruction}"
    val gates = plan.walkGates(index)
    val detail = (gates.filterNot { it in action } + listOfNotNull(arrival)).joinToString(" · ")
    return GlanceGuidance(chip, arrow, action, detail.ifEmpty { state.instruction.takeUnless { it == action }.orEmpty() })
}

private fun TurnKind?.arrow() = when (this) {
    TurnKind.LEFT, TurnKind.SHARP_LEFT -> "↰"
    TurnKind.RIGHT, TurnKind.SHARP_RIGHT -> "↱"
    TurnKind.SLIGHT_LEFT, TurnKind.KEEP_LEFT -> "↖"
    TurnKind.SLIGHT_RIGHT, TurnKind.KEEP_RIGHT -> "↗"
    TurnKind.U_TURN_LEFT, TurnKind.U_TURN_RIGHT -> "↶"
    TurnKind.ROUNDABOUT -> "↻"
    TurnKind.ARRIVE -> "⚑"
    else -> "↑"
}
