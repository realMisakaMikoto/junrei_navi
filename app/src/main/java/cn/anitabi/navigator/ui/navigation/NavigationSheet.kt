package cn.anitabi.navigator.ui.navigation

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isExternalMapNavigation
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.home.layers.LayerSlots

/** Overlay or notification access is missing; the message comes from the navigation service. */
private const val VISIBLE_CONTROL_MESSAGE = "悬浮窗或可见的导航通知"
private val COMPACT_PANEL_HEIGHT = 360.dp
private const val LARGE_FONT_SCALE = 1.5f

/** Everything the navigation card can ask for. Defaults do nothing, so tests pass only what they check. */
internal class NavigationActions(
    /** Leaves the screen; navigation keeps running and home offers a way back. Null hides the button. */
    val onBack: (() -> Unit)? = null,
    val onStop: () -> Unit = {},
    val onArrived: () -> Unit = {},
    val onRefreshTransit: () -> Unit = {},
    val onOpenExternalLeg: () -> Unit = {},
    val onStartNextExternalLeg: () -> Unit = {},
    val onPauseExternal: () -> Unit = {},
    val onResumeExternal: () -> Unit = {},
    val onEditFuture: () -> Unit = {},
    /** Opens the system page for background running. Null hides the one-time tip. */
    val onOpenBackgroundSettings: (() -> Unit)? = null,
    val onDismissBackgroundTip: () -> Unit = {},
)

/**
 * Card slots for the navigation screen. The header names the tour and the next stop and stays
 * visible at every card height; the body holds progress, the transit leg and the stop list;
 * the footer keeps the actions within reach.
 */
internal fun navigationSlots(
    plan: TourPlan,
    state: NavigationRuntimeState,
    actions: NavigationActions,
    showTransit: Boolean,
): LayerSlots = LayerSlots(
    header = { NavigationHeader(plan, state, actions.onBack) },
    body = {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .testTag(TestTags.NAVIGATION_CONTROL_PANEL),
        ) { NavigationBody(plan, state, actions, showTransit) }
    },
    footer = { NavigationFooter(plan, state, actions) },
)

/**
 * The navigation card on its own, without the map. Kept for the presentation tests and any
 * caller that lays the card out itself. Small or large-font panels scroll as one column.
 */
@Composable
internal fun NavigationDetailPanel(
    plan: TourPlan,
    state: NavigationRuntimeState,
    onStop: () -> Unit,
    onArrived: () -> Unit,
    onRefreshTransit: () -> Unit,
    onOpenExternalLeg: () -> Unit,
    onStartNextExternalLeg: () -> Unit,
    onPauseExternal: () -> Unit,
    onResumeExternal: () -> Unit,
    onEditFuture: () -> Unit,
    modifier: Modifier = Modifier,
    transitDetailsScrollable: Boolean,
    fillAvailableHeight: Boolean,
) {
    val actions = NavigationActions(
        onStop = onStop, onArrived = onArrived, onRefreshTransit = onRefreshTransit,
        onOpenExternalLeg = onOpenExternalLeg, onStartNextExternalLeg = onStartNextExternalLeg,
        onPauseExternal = onPauseExternal, onResumeExternal = onResumeExternal, onEditFuture = onEditFuture,
    )
    Surface(
        color = LocalAppColors.current.surface,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.testTag(TestTags.NAVIGATION_CONTROL_PANEL),
    ) {
        BoxWithConstraints {
            val scrollAll = !fillAvailableHeight || maxHeight < COMPACT_PANEL_HEIGHT ||
                LocalDensity.current.fontScale >= LARGE_FONT_SCALE
            val padded = Modifier.padding(horizontal = Space.l)
            if (scrollAll) {
                Column(
                    (if (fillAvailableHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                        .verticalScroll(rememberScrollState())
                        .then(padded),
                ) {
                    NavigationHeader(plan, state, onBack = null)
                    NavigationBody(plan, state, actions, transitDetailsScrollable)
                    NavigationFooter(plan, state, actions)
                }
            } else {
                Column(Modifier.fillMaxSize().then(padded)) {
                    NavigationHeader(plan, state, onBack = null)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        NavigationBody(plan, state, actions, transitDetailsScrollable)
                    }
                    NavigationFooter(plan, state, actions)
                }
            }
        }
    }
}

@Composable
private fun NavigationHeader(plan: TourPlan, state: NavigationRuntimeState, onBack: (() -> Unit)?) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth().padding(bottom = Space.xs), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).padding(top = Space.xs)) {
            Text(
                plan.anime.nameCn ?: plan.anime.name,
                color = c.inkMuted,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                navigationHeadline(plan, state),
                color = c.ink,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        if (onBack != null) IconAction(Icons.Rounded.Close, CommonCopy.BACK, onBack)
    }
}

@Composable
private fun NavigationBody(
    plan: TourPlan,
    state: NavigationRuntimeState,
    actions: NavigationActions,
    showTransit: Boolean,
) {
    val c = LocalAppColors.current
    val external = plan.executionStrategy.isExternalMapNavigation()
    val progress = state.progress
    navigationStatusLine(plan, state)?.let { line ->
        Text(line, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
    if (state.instruction.isNotBlank()) {
        Text(
            state.instruction,
            color = c.ink,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = Space.xs).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    val total = plan.selectedPoints.size
    if (total > 0) {
        val completed = progress?.completedPointIds.orEmpty().size
        LinearProgressIndicator(
            progress = { (completed.toFloat() / total).coerceIn(0f, 1f) },
            color = c.ink,
            trackColor = c.surfaceStrong,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Space.m)
                .semantics { stateDescription = NavigationCopy.progress(completed, total) },
        )
    }
    if (external && progress?.isPaused == true) Notice(NavigationCopy.PAUSED, icon = Icons.Rounded.Pause)
    if (state.isRerouting && !external) {
        Notice(NavigationCopy.REROUTING, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    state.errorMessage?.let { message ->
        Notice(message, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, warning = true)
    }
    if (external && progress?.isPaused == true && state.errorMessage?.contains(VISIBLE_CONTROL_MESSAGE) == true) {
        VisibleControlSettings()
    }
    val openBackgroundSettings = actions.onOpenBackgroundSettings
    if (openBackgroundSettings != null && state.isRunning && !isTerminal(progress?.state)) {
        BackgroundTip(onOpen = openBackgroundSettings, onDismiss = actions.onDismissBackgroundTip)
    }
    if (showTransit) {
        HorizontalDivider(color = c.hairline, modifier = Modifier.padding(top = Space.m))
        TransitJourneyDetails(activeLeg(plan, state))
        OutlineButton(
            NavigationCopy.REFRESH_TRANSIT,
            onClick = actions.onRefreshTransit,
            enabled = !state.isRerouting,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(NavigationCopy.STOPS, Modifier.weight(1f))
        if (canEditFutureStops(plan, state)) TextAction(NavigationCopy.EDIT_FUTURE, actions.onEditFuture)
    }
    TripStopList(
        points = plan.orderedPoints,
        completedIds = progress?.completedPointIds.orEmpty(),
        currentId = navigationTargetId(plan, state).takeUnless { isTerminal(progress?.state) },
    )
    Text(
        navigationSource(plan),
        color = c.inkMuted,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(top = Space.m, bottom = Space.s),
    )
}

/** Shown once: navigation stops when the phone locks unless the system lets it run. */
@Composable
private fun BackgroundTip(onOpen: () -> Unit, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = Space.s)) {
        Notice(PermissionCopy.BACKGROUND_TIP)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(PermissionCopy.NOT_NOW, onDismiss)
            TextAction(SettingsCopy.OPEN_SYSTEM_SETTINGS, onOpen)
        }
    }
}

/** Shortcuts to the two system pages that let external hand-off show its controls. */
@Composable
private fun VisibleControlSettings() {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        OutlineButton(
            NavigationCopy.OVERLAY_SETTINGS,
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()),
                )
            },
            modifier = Modifier.weight(1f),
        )
        OutlineButton(
            NavigationCopy.NOTIFICATION_SETTINGS,
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun NavigationFooter(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions) {
    val progress = state.progress
    if (plan.executionStrategy.isExternalMapNavigation() && progress != null) {
        ExternalActions(plan, state, progress, actions)
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            OutlineButton(NavigationCopy.END, onClick = actions.onStop, modifier = Modifier.weight(1f))
            InkButton(
                NavigationCopy.ARRIVED,
                onClick = actions.onArrived,
                enabled = state.isRunning && progress?.state == NavigationState.NAVIGATING,
                icon = Icons.Rounded.Flag,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The tour continues in Google Maps or AMap; each step there is an explicit tap here. */
@Composable
private fun ExternalActions(
    plan: TourPlan,
    state: NavigationRuntimeState,
    progress: NavigationProgress,
    actions: NavigationActions,
) {
    val terminal = isTerminal(progress.state)
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (!terminal && !progress.isPaused) {
            val primary: Pair<String, () -> Unit>? = when (progress.state) {
                NavigationState.DWELLING -> NavigationCopy.LEAVE_EARLY to actions.onStartNextExternalLeg
                NavigationState.NEXT_STOP -> NavigationCopy.NEXT_LEG to actions.onStartNextExternalLeg
                NavigationState.NAVIGATING,
                NavigationState.ARRIVING,
                NavigationState.PLANNED,
                -> openLegLabel(plan) to actions.onOpenExternalLeg
                else -> null
            }
            val canArrive = state.isRunning &&
                progress.state in setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING)
            if (primary != null || canArrive) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    primary?.let { (label, onClick) -> InkButton(label, onClick = onClick, modifier = Modifier.weight(1f)) }
                    if (canArrive) OutlineButton(NavigationCopy.ARRIVED, onClick = actions.onArrived, modifier = Modifier.weight(1f))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            val needsResume = externalTransitNeedsResume(state.isRunning, progress.isPaused)
            if (!terminal) {
                OutlineButton(
                    if (needsResume) NavigationCopy.RESUME else NavigationCopy.PAUSE,
                    onClick = if (needsResume) actions.onResumeExternal else actions.onPauseExternal,
                    modifier = Modifier.weight(1f),
                )
            }
            OutlineButton(
                NavigationCopy.END_TRIP,
                onClick = actions.onStop,
                enabled = !terminal,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
