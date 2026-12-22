package cn.anitabi.navigator.ui.navigation

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.navigation.HandoffMode
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.externalTripStep
import cn.anitabi.navigator.navigation.externalTripStepLabel
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.planner.notificationSettingsIntent
import cn.anitabi.navigator.ui.planner.overlaySettingsIntent

/** What the card of a trip in a map app can ask for. */
internal class ExternalTripActions(
    val onStep: (HandoffMode) -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
)

/** The trip goes on in the map app; each step there is one tap here, as in the floating window. */
@Composable
internal fun ExternalTripFooter(
    app: ExternalMapApp,
    state: NavigationRuntimeState,
    progress: NavigationProgress,
    actions: ExternalTripActions,
) {
    if (progress.isOver) return
    val isWaiting = !state.isRunning
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (!isWaiting) {
            StepRow(app, progress, state.plan?.let { externalTripStepLabel(it, progress) }, actions.onStep)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            OutlineButton(
                if (isWaiting) ExternalMapCopy.RESUME else ExternalMapCopy.PAUSE,
                onClick = if (isWaiting) actions.onResume else actions.onPause,
                modifier = Modifier.weight(1f),
            )
            OutlineButton(
                NavigationCopy.END_TRIP,
                onClick = { actions.onStep(HandoffMode.END) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StepRow(app: ExternalMapApp, progress: NavigationProgress, label: String?, onStep: (HandoffMode) -> Unit) {
    val isOnTheWay = progress.state in setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        if (isOnTheWay) {
            // Both stay within reach: the arrival is only a guess until the user confirms it.
            InkButton(ExternalMapCopy.openIn(app), onClick = { onStep(HandoffMode.OPEN) }, modifier = Modifier.weight(1f))
            OutlineButton(
                NavigationCopy.ARRIVED,
                onClick = { onStep(HandoffMode.ARRIVE) },
                icon = Icons.Rounded.Flag,
                modifier = Modifier.weight(1f),
            )
        } else {
            val step = externalTripStep(progress)
            if (step != null && label != null) InkButton(label, onClick = { onStep(step) }, modifier = Modifier.weight(1f))
        }
    }
}

/** Ways to the system pages for whatever is still missing to control the trip from the map app. */
@Composable
internal fun ExternalTripSettings() {
    val context = LocalContext.current
    var missing by remember { mutableStateOf(missingControls(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { missing = missingControls(context) }
    if (!missing.overlay && !missing.notifications) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (missing.notifications) {
            TextAction(
                ExternalMapCopy.NOTIFICATION_SETTINGS,
                { runCatching { context.startActivity(notificationSettingsIntent(context)) } },
            )
        }
        if (missing.overlay) {
            TextAction(
                ExternalMapCopy.OVERLAY_SETTINGS,
                { runCatching { context.startActivity(overlaySettingsIntent(context)) } },
            )
        }
    }
}

private data class MissingControls(val overlay: Boolean, val notifications: Boolean)

private fun missingControls(context: Context) = MissingControls(
    overlay = !NavigationControlAvailability.canShowOverlay(context),
    notifications = !NavigationControlAvailability.notificationsVisible(context),
)
