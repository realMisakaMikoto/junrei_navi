package cn.anitabi.navigator.ui.navigation

import android.content.Context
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
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.navigation.TripNeed
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.planner.LookAgain
import cn.anitabi.navigator.ui.planner.rememberGuidanceStarter
import cn.anitabi.navigator.ui.settings.isLocationSwitchedOn
import cn.anitabi.navigator.ui.settings.openAppSettings
import cn.anitabi.navigator.ui.settings.openLocationSettings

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
        isRetry = hasFailed && state.needs != TripNeed.LOCATION,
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
 * What went wrong. A permission is only asked for a few times by Android and its location switch
 * never, so with one of these in [needs] the way to the settings stands beside it. What controls a
 * trip in a map app has buttons of its own, see [ExternalTripSettings].
 */
@Composable
internal fun ProblemNotice(message: String, needs: TripNeed?) {
    val context = LocalContext.current
    var isPageMissing by remember(message) { mutableStateOf(false) }
    val announced = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
    if (needs == null || needs == TripNeed.CONTROL) {
        Notice(message, announced, warning = true)
        return
    }
    NoticeAction(
        if (isPageMissing) SettingsCopy.OPEN_FAILED else message,
        SettingsCopy.OPEN_SYSTEM_SETTINGS,
        onAction = {
            isPageMissing = !if (needs == TripNeed.LOCATION_SWITCH) openLocationSettings(context) else openAppSettings(context)
        },
        announced,
        warning = true,
    )
}

/**
 * Goes on with [plan] in the app, after asking for the position if it may not have it yet. Once the
 * user has allowed or switched on what the trip [needs], the message about it goes.
 */
@Composable
internal fun rememberGoOn(viewModel: NavigationViewModel, plan: TourPlan, needs: TripNeed?): () -> Unit {
    val context = LocalContext.current
    LookAgain(needs, plan) { if (needs != null && isMet(context, needs)) viewModel.needIsMet(needs) }
    return rememberGuidanceStarter(
        plan.id,
        onStart = { viewModel.resume(plan) },
        onDenied = { message -> viewModel.permissionDenied(message, TripNeed.LOCATION) },
    )
}

private fun isMet(context: Context, need: TripNeed): Boolean = when (need) {
    TripNeed.LOCATION -> AndroidLocationProvider.hasLocationPermission(context)
    TripNeed.EXACT_LOCATION -> AndroidLocationProvider.hasFineLocationPermission(context)
    TripNeed.LOCATION_SWITCH -> isLocationSwitchedOn(context)
    TripNeed.CONTROL -> NavigationControlAvailability.hasExternalTripControl(context)
}
