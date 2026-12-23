package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.planner.PlannerProblem
import cn.anitabi.navigator.ui.planner.isSolved
import cn.anitabi.navigator.ui.planner.rememberGuidanceStarter
import cn.anitabi.navigator.ui.settings.openAppSettings

/** What can be done about a trip the app does not lead just now. */
internal data class WaitingTrip(
    /** Why it does not go on is known, and trying again may help. */
    val isRetry: Boolean,
    /** The app is at it already; a second start would only begin it anew. */
    val isBusy: Boolean,
    /** "结束" was used, so there is nothing left to end. */
    val isStopped: Boolean,
)

internal fun waitingTrip(state: NavigationRuntimeState): WaitingTrip {
    val hasFailed = state.errorMessage != null
    return WaitingTrip(
        // Without the permission nothing was tried: the button asks for it and then goes on.
        isRetry = hasFailed && !state.needsLocationPermission,
        isBusy = state.isPreparing,
        isStopped = !hasFailed && !state.isPreparing && state.progress?.state == NavigationState.PLANNED,
    )
}

/**
 * Under a trip that waits: on with it, or an end to it. Both buttons stay where they are whatever
 * becomes of the trip, so that a second tap on the one that goes on can not end it.
 */
@Composable
internal fun RecoverFooter(state: NavigationRuntimeState, actions: NavigationActions) {
    val trip = waitingTrip(state)
    ButtonRow {
        val leave = actions.onBack.takeIf { trip.isStopped }
        if (leave != null) {
            OutlineButton(NavigationCopy.BACK_HOME, onClick = leave)
        } else {
            OutlineButton(NavigationCopy.END, onClick = actions.onStop)
        }
        InkButton(
            if (trip.isRetry) CommonCopy.RETRY else NavigationCopy.RESUME,
            onClick = actions.onResume,
            enabled = !trip.isBusy,
        )
    }
}

/**
 * What went wrong. A permission is only asked for a few times by Android and then given in its
 * settings alone, so with [needsPermission] the way there stands beside it.
 */
@Composable
internal fun ProblemNotice(message: String, needsPermission: Boolean) {
    val context = LocalContext.current
    var isPageMissing by remember(message) { mutableStateOf(false) }
    val announced = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
    if (needsPermission) {
        NoticeAction(
            if (isPageMissing) SettingsCopy.OPEN_FAILED else message,
            SettingsCopy.OPEN_SYSTEM_SETTINGS,
            onAction = { isPageMissing = !openAppSettings(context) },
            announced,
            warning = true,
        )
    } else {
        Notice(message, announced, warning = true)
    }
}

/** Goes on with [plan] in the app, after asking for the position if it may not have it yet. */
@Composable
internal fun rememberGoOn(viewModel: NavigationViewModel, plan: TourPlan, needsPermission: Boolean): () -> Unit {
    val context = LocalContext.current
    val start = rememberGuidanceStarter(plan.id, onStart = { viewModel.resume(plan) }, onDenied = viewModel::permissionDenied)
    LifecycleResumeEffect(needsPermission, plan) {
        // The user may come back from the system settings with what the message asked for.
        if (needsPermission && isSolved(context, PlannerProblem.NAVIGATION, plan)) viewModel.permissionGranted()
        onPauseOrDispose { }
    }
    return start
}
