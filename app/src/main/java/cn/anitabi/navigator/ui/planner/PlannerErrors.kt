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
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import java.util.Locale

/**
 * Why no route came back, on a block of muted paper with a warning mark. When one stretch of
 * the way is to blame it offers the details, and when a map app may do better, the way there.
 */
@Composable
internal fun PlannerErrorCard(
    message: String,
    unavailableRouteSegment: UnavailableRouteSegment?,
    onShowDetails: () -> Unit,
    modifier: Modifier = Modifier,
    onUseExternalMap: (() -> Unit)? = null,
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
                PlannerCopy.FAILED,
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
            onUseExternalMap?.let { ExternalMapAction(it) }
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
