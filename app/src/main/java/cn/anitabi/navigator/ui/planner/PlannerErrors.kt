package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.KeyCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import java.util.Locale

/**
 * What went wrong and what helps against it: the details of the stretch to blame, the page of the
 * system or of this app where it can be settled, or a map app. Nothing when there is no error.
 */
@Composable
internal fun PlannerRouteError(
    state: PlannerUiState,
    onUseExternalMap: () -> Unit,
    onOpenSettings: (PlannerProblem) -> Unit,
    modifier: Modifier = Modifier,
    chooseOrigin: (@Composable () -> Unit)? = null,
) {
    val message = state.errorMessage ?: return
    val problem = state.problem
    var showDetails by rememberSaveable(state.unavailableRouteSegment) { mutableStateOf(false) }
    val offer = state.externalMapPlan
    var choosing by androidx.compose.runtime.remember(offer) { mutableStateOf(false) }
    val target = offer?.nextMapTarget(state.completedPointIds)
    if (choosing && target != null) cn.anitabi.navigator.navigation.OpenMap(target) { choosing = false }
    PlannerErrorCard(
        message = message,
        unavailableRouteSegment = state.unavailableRouteSegment,
        onShowDetails = { showDetails = true },
        modifier = modifier,
        title = problem.title(),
        onUseExternalMap = if (target != null) ({ choosing = true }) else null,
        onFollowStops = onUseExternalMap.takeIf { offer != null && offer.legs.size > 1 },
        settingsLabel = problem.settingsLabel(),
        chooseOrigin = chooseOrigin,
        onOpenSettings = { onOpenSettings(problem) },
    )
    val segment = state.unavailableRouteSegment
    if (showDetails && segment != null) {
        UnavailableRouteDetailsSheet(segment = segment, onDismiss = { showDetails = false })
    }
}

/** The card stands above everything else, so a list left further down comes back up to show it. */
@Composable
internal fun ScrollToError(state: PlannerUiState, scrollToTop: suspend () -> Unit) {
    LaunchedEffect(state.errorSerial) { if (state.errorMessage != null) scrollToTop() }
}

private fun PlannerProblem.title(): String = when (this) {
    PlannerProblem.ROUTE, PlannerProblem.ROUTE_SERVICE -> PlannerCopy.FAILED
    PlannerProblem.START_LOCATION, PlannerProblem.LOCATION_OFF, PlannerProblem.NO_POSITION -> PlannerCopy.NO_START
    PlannerProblem.NAVIGATION -> PlannerCopy.NAVIGATION_FAILED
    PlannerProblem.SAVE -> PlannerCopy.NOT_KEPT
}

/** The way to the settings that help; null when there are none. */
private fun PlannerProblem.settingsLabel(): String? = when (this) {
    PlannerProblem.START_LOCATION, PlannerProblem.LOCATION_OFF, PlannerProblem.NAVIGATION -> SettingsCopy.OPEN_SYSTEM_SETTINGS
    PlannerProblem.ROUTE_SERVICE -> KeyCopy.OPEN
    PlannerProblem.ROUTE, PlannerProblem.NO_POSITION, PlannerProblem.SAVE -> null
}

/** One failure on a block of muted paper with a warning mark. */
@Composable
internal fun PlannerErrorCard(
    message: String,
    unavailableRouteSegment: UnavailableRouteSegment?,
    onShowDetails: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = PlannerCopy.FAILED,
    onUseExternalMap: (() -> Unit)? = null,
    onFollowStops: (() -> Unit)? = null,
    settingsLabel: String? = null,
    onOpenSettings: () -> Unit = {},
    chooseOrigin: (@Composable () -> Unit)? = null,
) {
    val c = LocalAppColors.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(Shapes.card)
            .background(c.surfaceMuted)
            .padding(start = Space.l, end = Space.xs, top = Space.xs, bottom = Space.l)
            .semantics { liveRegion = LiveRegionMode.Assertive },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = c.warning, modifier = Modifier.size(Size.icon))
            Spacer(Modifier.width(Space.s))
            Text(
                title,
                color = c.ink,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(vertical = Space.m),
            )
            if (unavailableRouteSegment != null) {
                TextAction(
                    RouteErrorCopy.DETAILS,
                    onShowDetails,
                    Modifier.heightIn(min = Size.touch).testTag(TestTags.PLANNER_NO_ROUTE_DETAILS_ACTION),
                )
            }
        }
        Column(Modifier.padding(end = Space.m)) {
            Text(message, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
            if (chooseOrigin != null) {
                chooseOrigin()
                settingsLabel?.let { TextAction(it, onOpenSettings, Modifier.fillMaxWidth()) }
            } else settingsLabel?.let { OutlineButton(it, onOpenSettings, Modifier.fillMaxWidth().padding(top = Space.m)) }
            onUseExternalMap?.let { ExternalMapAction(it) }
            onFollowStops?.let { TextAction("按行程逐段导航", it, Modifier.fillMaxWidth()) }
        }
    }
}

/** The stretch of the way that has no route: where it starts and ends, with coordinates to check on a map. */
@Composable
internal fun UnavailableRouteDetailsSheet(segment: UnavailableRouteSegment, onDismiss: () -> Unit) {
    InkDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("planner-no-route-details-sheet"),
        title = { Text(RouteErrorCopy.NO_DETAILS) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Text(
                    RouteErrorCopy.segmentMissing(segment.segmentNumber, segment.segmentCount),
                    style = MaterialTheme.typography.bodyMedium,
                )
                RowGroup {
                    UnavailableRouteEndpointDetails(RouteErrorCopy.START, segment.origin, Modifier.testTag("failed-segment-origin"))
                    UnavailableRouteEndpointDetails(RouteErrorCopy.END, segment.destination, Modifier.testTag("failed-segment-destination"))
                }
            }
        },
        confirmButton = { DialogAction(CommonCopy.CLOSE, onDismiss) },
    )
}

@Composable
internal fun UnavailableRouteEndpointDetails(label: String, endpoint: UnavailableRouteEndpoint, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val numbers = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle)
    Column(modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.m)) {
        Text(label, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        Text(endpoint.name, color = c.ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(RouteErrorCopy.latitude(formatCoordinate(endpoint.coordinate.latitude)), color = c.inkMuted, style = numbers)
        Text(RouteErrorCopy.longitude(formatCoordinate(endpoint.coordinate.longitude)), color = c.inkMuted, style = numbers)
    }
}

internal fun formatCoordinate(value: Double): String = String.format(Locale.ROOT, "%.6f", value)
