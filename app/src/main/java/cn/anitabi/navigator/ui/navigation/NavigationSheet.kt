package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.design.Figure
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.InkProgress
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.planner.ExternalMapAction
import java.time.LocalTime
import kotlinx.coroutines.delay

private val COMPACT_PANEL_HEIGHT = 360.dp
private const val LARGE_FONT_SCALE = 1.5f

/** Everything the navigation card can ask for. Defaults do nothing, so tests pass only what they check. */
internal class NavigationActions(
    /** Leaves the screen; navigation keeps running and home offers a way back. Null hides the button. */
    val onBack: (() -> Unit)? = null,
    val onStop: () -> Unit = {},
    val onArrived: () -> Unit = {},
    val onRefreshTransit: () -> Unit = {},
    val onEditFuture: () -> Unit = {},
    /** Goes on in a map app after the rest of the route could not be planned. */
    val onUseExternalMap: () -> Unit = {},
    val externalTrip: ExternalTripActions = ExternalTripActions(),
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
    // A trip in a map app has nothing left to press once it is over.
    footer = if (plan.externalMap != null && isTerminal(state.progress?.state)) null else ({ NavigationFooter(plan, state, actions) }),
)

/**
 * A group label sits lower in its row than the row's middle, because it keeps more room above
 * it than below; an action beside it drops by half the difference to stand on the same line.
 */
private val LABEL_DROP = (Space.xl - Space.s) / 2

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
    onEditFuture: () -> Unit,
    modifier: Modifier = Modifier,
    transitDetailsScrollable: Boolean,
    fillAvailableHeight: Boolean,
) {
    val actions = NavigationActions(
        onStop = onStop, onArrived = onArrived, onRefreshTransit = onRefreshTransit, onEditFuture = onEditFuture,
    )
    Surface(
        color = LocalAppColors.current.surface,
        shape = Shapes.card,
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
    Column(Modifier.fillMaxWidth().padding(bottom = Space.xs)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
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
        // The header shows at every card height, so the two figures worth a glance live in it.
        navigationGlance(plan, state)?.let { glance -> GlanceRow(glance) }
    }
}

/** How often the arrival time is worked out again while no new position arrives; it shows minutes. */
private const val CLOCK_TICK_MILLIS = 10_000L

/** How far the stop is, and when the user gets there at the planned pace. */
@Composable
private fun GlanceRow(glance: NavigationGlance) {
    // Standing still leaves the time left unchanged, but the clock moves on and the arrival with it.
    val now by produceState(LocalTime.now(), glance) {
        value = LocalTime.now()
        while (true) {
            delay(CLOCK_TICK_MILLIS)
            value = LocalTime.now()
        }
    }
    // Large text puts the second figure under the first instead of breaking it in two.
    FlowRow(Modifier.fillMaxWidth().padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.xxl)) {
        Figure(CommonCopy.distance(glance.distanceMeters), caption = NavigationCopy.LEFT)
        glance.secondsLeft?.let { seconds -> Figure(arrivalClock(seconds, now), caption = NavigationCopy.ARRIVAL) }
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
    val progress = state.progress
    navigationStatusLine(plan, state)?.let { line ->
        Text(line, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
    if (state.instruction.isNotBlank() && state.instruction != navigationHeadline(plan, state)) {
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
        InkProgress(
            Modifier.padding(top = Space.m).semantics { stateDescription = NavigationCopy.progress(completed, total) },
            fraction = completed.toFloat() / total,
        )
    }
    if (state.isRerouting) {
        Notice(NavigationCopy.REROUTING, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    staleLocationNotice(plan, state)?.let { notice ->
        Notice(notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    state.errorMessage?.let { message ->
        Notice(message, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, warning = true)
    }
    if (state.offersExternalMap) ExternalMapAction(actions.onUseExternalMap)
    if (plan.externalMap != null && !isTerminal(progress?.state)) ExternalTripSettings()
    val openBackgroundSettings = actions.onOpenBackgroundSettings
    if (openBackgroundSettings != null && state.isRunning && !isTerminal(progress?.state)) {
        BackgroundTip(onOpen = openBackgroundSettings, onDismiss = actions.onDismissBackgroundTip)
    }
    if (showTransit) {
        TransitJourneyDetails(
            activeLeg(plan, state),
            Modifier.padding(top = Space.l).clip(Shapes.card).background(c.surfaceMuted).padding(horizontal = Space.l),
        )
        OutlineButton(
            NavigationCopy.REFRESH_TRANSIT,
            onClick = actions.onRefreshTransit,
            enabled = !state.isRerouting,
            modifier = Modifier.fillMaxWidth().padding(top = Space.s),
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(NavigationCopy.STOPS, Modifier.weight(1f))
        if (canEditFutureStops(plan, state)) {
            TextAction(NavigationCopy.EDIT_FUTURE, actions.onEditFuture, Modifier.offset(y = LABEL_DROP))
        }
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

@Composable
private fun NavigationFooter(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions) {
    val externalMap = plan.externalMap
    val progress = state.progress
    if (externalMap != null && progress != null) {
        ExternalTripFooter(externalMap, state, progress, actions.externalTrip)
        return
    }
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

