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
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import kotlinx.coroutines.delay

/** Undo precedes any write, spoken instruction or automatic advance, even on a final zero-minute stop. */
@Composable
internal fun rememberManualArrival(
    plan: TourPlan,
    state: NavigationRuntimeState,
    commit: () -> Unit,
): () -> Unit {
    val progress = state.progress
    val target = headedForId(plan, state)
    val key = if (!state.isRunning || state.isRerouting || progress == null || progress.isPaused || state.isTripOver) null
        else "${plan.id}:${progress.legIndex}:$target:${progress.completedPointIds.size}:${plan.externalMap}"
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val currentCommit by rememberUpdatedState(commit)
    if (pending != null && key != pending) LaunchedEffect(key, pending) { pending = null }
    if (key != null && pending == key) {
        val cancel = { pending = null }
        val accept = {
            if (pending == key) {
                pending = null
                currentCommit()
            }
        }
        val distance = state.currentTargetDistanceMeters?.takeUnless { state.isLocationStale || state.isLocationLost }
        val close = distance != null && distance <= 100.0
        val name = headedForName(plan, state) ?: "返程终点"
        val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
            6000L, containsText = true, containsControls = true) ?: 6000L
        val lifecycle = LocalLifecycleOwner.current
        if (close) LaunchedEffect(key, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(timeout)
                accept()
            }
        }
        InkDialog(
            onDismissRequest = cancel,
            title = { Text("标记到达「$name」？") },
            text = {
                Text(when {
                    close -> "即将计入到访，误触可撤销。"
                    distance == null -> "还无法确认当前位置。确认到达后才会计入进度。"
                    else -> "距目标约 ${CommonCopy.distance(distance)}。请确认已到达，或撤销并继续导航。"
                })
            },
            confirmButton = { DialogAction("确认到达", accept, primary = true) },
            dismissButton = { DialogAction("撤销", cancel) },
        )
    }
    return { if (key != null && pending == null) pending = key }
}
