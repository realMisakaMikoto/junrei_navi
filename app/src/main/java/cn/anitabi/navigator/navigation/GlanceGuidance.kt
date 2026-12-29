package cn.anitabi.navigator.navigation

import androidx.annotation.DrawableRes
import cn.anitabi.navigator.R
import cn.anitabi.navigator.ui.navigation.TransitVehicle
import cn.anitabi.navigator.ui.navigation.vehicle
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
    @get:DrawableRes val icon: Int,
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
        return GlanceGuidance("更新", R.drawable.ic_glance_pending, state.errorMessage ?: "重新规划中", title)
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
        val icon = when (leg.vehicle()) {
            TransitVehicle.FERRY -> R.drawable.ic_glance_ferry
            TransitVehicle.COACH, TransitVehicle.BUS -> R.drawable.ic_glance_bus
            else -> R.drawable.ic_glance_train
        }
        return GlanceGuidance(chip, icon, action, detail, riding = true)
    }
    if (unreliable) return GlanceGuidance("定位中", R.drawable.ic_glance_pending, "位置暂不可用", title)
    val cue = state.guidance
    val icon = cue?.turn.turnIcon()
    val meters = cue?.distanceMeters?.takeIf { it.isFinite() && it >= 0 }
    val chip = when {
        meters == null -> if (cue?.turn == TurnKind.ARRIVE) "到达" else "导航"
        meters < 1000 -> "${meters.roundToInt()}m"
        meters < 9950 -> {
            val tenths = (meters / 100).roundToInt()
            if (tenths % 10 == 0) "${tenths / 10}km" else "${tenths / 10}.${tenths % 10}km"
        }
        else -> "${(meters / 1000).roundToInt()}km"
    }
    val action = if (cue?.turn == null || cue.turn == TurnKind.ARRIVE || cue.instruction.isBlank()) title
        else if (meters == null || meters < 8) cue.instruction else "${CommonCopy.distance(meters)}后${cue.instruction}"
    val gates = plan.walkGates(index)
    val detail = (gates.filterNot { it in action } + listOfNotNull(arrival)).joinToString(" · ")
    return GlanceGuidance(chip, icon, action, detail.ifEmpty { state.instruction.takeUnless { it == action }.orEmpty() })
}

/** Live Updates draw the small icon separately from short critical text. Use the full
 * silhouette for the maneuver so narrow status chips can hide text without losing direction. */
@DrawableRes
internal fun TurnKind?.turnIcon(): Int = when (this) {
    TurnKind.LEFT -> R.drawable.ic_glance_left
    TurnKind.RIGHT -> R.drawable.ic_glance_right
    TurnKind.SHARP_LEFT -> R.drawable.ic_glance_sharp_left
    TurnKind.SHARP_RIGHT -> R.drawable.ic_glance_sharp_right
    TurnKind.SLIGHT_LEFT -> R.drawable.ic_glance_slight_left
    TurnKind.SLIGHT_RIGHT -> R.drawable.ic_glance_slight_right
    TurnKind.KEEP_LEFT -> R.drawable.ic_glance_keep_left
    TurnKind.KEEP_RIGHT -> R.drawable.ic_glance_keep_right
    TurnKind.U_TURN_LEFT -> R.drawable.ic_glance_uturn_left
    TurnKind.U_TURN_RIGHT -> R.drawable.ic_glance_uturn_right
    TurnKind.STRAIGHT -> R.drawable.ic_glance_straight
    TurnKind.MERGE -> R.drawable.ic_glance_merge
    TurnKind.ROUNDABOUT -> R.drawable.ic_glance_roundabout
    TurnKind.FERRY -> R.drawable.ic_glance_ferry
    TurnKind.ARRIVE -> R.drawable.ic_glance_arrive
    null -> R.drawable.ic_glance_pending
}
