package cn.anitabi.navigator.ui.navigation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.LocationFixQuality
import cn.anitabi.navigator.core.navigation.locationFixQuality
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import kotlinx.coroutines.delay

/** A tap finishes only the current leg, which can end at a transfer rather than a visit. */
internal data class ArrivalTarget(val name: String, val transfer: Boolean, val meters: Double?)

internal fun arrivalTarget(plan: TourPlan, state: NavigationRuntimeState): ArrivalTarget? {
    val index = state.progress?.legIndex ?: return null
    val leg = plan.legs.getOrNull(index) ?: return null
    val transfer = leg.destinationPointId == null && index < plan.legs.lastIndex
    val name = if (transfer) {
        leg.transit?.arrivalStop?.takeIf { it.isNotBlank() }
            ?: plan.legs.getOrNull(index + 1)?.transit?.departureStop?.takeIf { it.isNotBlank() }
            ?: "本段终点"
    } else headedForName(plan, state) ?: "返程终点"
    val distance = when {
        state.isLocationStale || state.isLocationLost || state.isExactLocationMissing -> null
        state.currentTargetDistanceMeters != null -> state.currentTargetDistanceMeters
        locationFixQuality(state.currentLocationAccuracyMeters ?: Double.NaN) != LocationFixQuality.PRECISE -> null
        else -> state.currentLocation?.let { TourOptimizer.haversineMeters(it, leg.to) }
    }
    return ArrivalTarget(name, transfer, distance?.takeIf { it.isFinite() && it >= 0.0 })
}

/** Also checked against the service just before committing, in case the leg advanced during a tap. */
internal fun arrivalKey(plan: TourPlan, state: NavigationRuntimeState): String? {
    val progress = state.progress ?: return null
    if (!state.isRunning || state.isRerouting || progress.isPaused || progress.state != NavigationState.NAVIGATING) return null
    val leg = plan.legs.getOrNull(progress.legIndex) ?: return null
    return "${plan.id}:${progress.legIndex}:${leg.destinationPointId}:${leg.to.hashCode()}:${progress.completedPointIds.size}:${plan.externalMap}"
}

/** Undo precedes any write, spoken instruction or automatic advance, even on a final zero-minute stop. */
@Composable
internal fun rememberManualArrival(
    plan: TourPlan,
    state: NavigationRuntimeState,
    commit: () -> Unit,
): () -> Unit {
    val key = arrivalKey(plan, state)
    val target = key?.let { arrivalTarget(plan, state) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var allowTimer by rememberSaveable { mutableStateOf(false) }
    val close = target?.meters?.let { it <= 100.0 } == true
    val currentCommit by rememberUpdatedState(commit)
    if (pending != null && key != pending) LaunchedEffect(key, pending) { pending = null }
    if (key != null && pending == key && target != null) {
        val cancel = { pending = null }
        val accept = {
            if (pending == key) {
                pending = null
                currentCommit()
            }
        }
        val distance = target.meters
        val timed = allowTimer && close
        if (!close && allowTimer) LaunchedEffect(key) { allowTimer = false }
        val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
            6000L, containsText = true, containsControls = true) ?: 6000L
        val lifecycle = LocalLifecycleOwner.current
        if (timed) LaunchedEffect(key, lifecycle, timeout) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(timeout)
                accept()
            }
        }
        InkDialog(
            onDismissRequest = cancel,
            title = { Text("标记到达「${target.name}」？") },
            text = {
                Text(when {
                    timed && target.transfer -> "即将进入下一段，误触可撤销。"
                    timed -> "即将计入到访，误触可撤销。"
                    distance == null -> "还无法确认当前位置。确认到达后才会计入进度。"
                    else -> "距本段终点直线约 ${CommonCopy.distance(distance)}。请确认已到达，或撤销并继续导航。"
                })
            },
            confirmButton = { DialogAction("确认到达", accept, primary = true) },
            dismissButton = { DialogAction("撤销", cancel) },
        )
    }
    return {
        if (key != null && pending == null) {
            allowTimer = close
            pending = key
        }
    }
}
