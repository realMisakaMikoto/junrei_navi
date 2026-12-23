package cn.anitabi.navigator.ui.navigation

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.navigation.HandoffMode
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.navigation.externalTripStep
import cn.anitabi.navigator.navigation.externalTripStepLabel
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.planner.notificationSettingsIntent
import cn.anitabi.navigator.ui.planner.overlaySettingsIntent

/** The states between two places, in which the same buttons stand under a trip in a map app. */
internal val ON_THE_WAY = setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING)

/** What the card of a trip in a map app can ask for. */
internal class ExternalTripActions(
    val onStep: (HandoffMode) -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
)

/** One button of a trip in a map app. The one that [leadsOn] is drawn in ink; there is never a second one. */
internal class ExternalTripButton(
    val label: String,
    val leadsOn: Boolean = false,
    val icon: ImageVector? = null,
    val onClick: () -> Unit,
)

/**
 * The buttons of a trip in a map app, line by line. The same step leads on here as in the floating
 * window. Every button keeps its place while the trip changes, so that a tap meant for one of them
 * never lands on another; the last line has the way on at its end, as under every trip that waits.
 */
internal fun externalTripButtons(
    plan: TourPlan,
    progress: NavigationProgress,
    isRunning: Boolean,
    actions: ExternalTripActions,
): List<List<ExternalTripButton>> {
    if (progress.isOver) return emptyList()
    val end = ExternalTripButton(NavigationCopy.END_TRIP) { actions.onStep(HandoffMode.END) }
    if (!isRunning) return listOf(listOf(end, ExternalTripButton(ExternalMapCopy.RESUME, leadsOn = true, onClick = actions.onResume)))
    val pause = ExternalTripButton(ExternalMapCopy.PAUSE, onClick = actions.onPause)
    return listOf(stepButtons(plan, progress, actions.onStep), listOf(end, pause))
}

private fun stepButtons(plan: TourPlan, progress: NavigationProgress, onStep: (HandoffMode) -> Unit): List<ExternalTripButton> {
    val step = externalTripStep(progress) ?: return emptyList()
    val label = externalTripStepLabel(plan, progress) ?: return emptyList()
    val app = plan.externalMap
    if (app == null || progress.state !in ON_THE_WAY) return listOf(ExternalTripButton(label, leadsOn = true) { onStep(step) })
    // Both stay within reach: that the place is reached is only a guess until the user confirms it.
    val isClose = step == HandoffMode.ARRIVE
    return listOf(
        ExternalTripButton(ExternalMapCopy.openIn(app), leadsOn = !isClose) { onStep(HandoffMode.OPEN) },
        ExternalTripButton(if (isClose) label else NavigationCopy.ARRIVED, leadsOn = isClose, icon = Icons.Rounded.Flag) {
            onStep(HandoffMode.ARRIVE)
        },
    )
}

/** The trip goes on in the map app; each step there is one tap here, as in the floating window. */
@Composable
internal fun ExternalTripFooter(
    plan: TourPlan,
    progress: NavigationProgress,
    isRunning: Boolean,
    actions: ExternalTripActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        externalTripButtons(plan, progress, isRunning, actions).forEach { line ->
            ButtonRow {
                line.forEach { button ->
                    if (button.leadsOn) {
                        InkButton(button.label, onClick = button.onClick, icon = button.icon)
                    } else {
                        OutlineButton(button.label, onClick = button.onClick, icon = button.icon)
                    }
                }
            }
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
    var isPageMissing by remember { mutableStateOf(false) }
    val open = { page: Intent -> isPageMissing = runCatching { context.startActivity(page) }.isFailure }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (missing.notifications) TextAction(ExternalMapCopy.NOTIFICATION_SETTINGS, { open(notificationSettingsIntent(context)) })
        if (missing.overlay) TextAction(ExternalMapCopy.OVERLAY_SETTINGS, { open(overlaySettingsIntent(context)) })
    }
    if (isPageMissing) Notice(SettingsCopy.OPEN_FAILED, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, warning = true)
}

private data class MissingControls(val overlay: Boolean, val notifications: Boolean)

private fun missingControls(context: Context) = MissingControls(
    overlay = !NavigationControlAvailability.canShowOverlay(context),
    notifications = !NavigationControlAvailability.notificationsVisible(context),
)
