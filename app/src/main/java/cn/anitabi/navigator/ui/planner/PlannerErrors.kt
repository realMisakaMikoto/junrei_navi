package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import java.util.Locale
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy

@Composable
internal fun PlannerErrorCard(
    message: String,
    unavailableRouteSegment: UnavailableRouteSegment?,
    onShowDetails: () -> Unit,
    modifier: Modifier = Modifier,
    showAmapExternalFallback: Boolean = false,
    onUseAmapExternalFallback: () -> Unit = {},
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Assertive },
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        PlannerCopy.FAILED,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (unavailableRouteSegment != null) {
                        TextButton(
                            onClick = onShowDetails,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("planner-no-route-details-action"),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = RouteDetailsLinkBlue),
                        ) {
                            Text(
                                RouteErrorCopy.DETAILS,
                                fontWeight = FontWeight.Bold,
                                textDecoration = TextDecoration.Underline,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                Text(message, style = MaterialTheme.typography.bodyMedium)
                if (showAmapExternalFallback) {
                    Text(
                        RouteErrorCopy.AMAP_FALLBACK_BODY,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    TextButton(
                        onClick = onUseAmapExternalFallback,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("planner-use-amap-external-fallback"),
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 6.dp),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Text(
                            RouteErrorCopy.AMAP_FALLBACK,
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnavailableRouteDetailsSheet(
    segment: UnavailableRouteSegment,
    onDismiss: () -> Unit,
    googleMapsLaunchFailed: Boolean,
    onOpenGoogleMaps: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("planner-no-route-details-sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    RouteErrorCopy.NO_DETAILS,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    RouteErrorCopy.segmentMissing(segment.segmentNumber, segment.segmentCount),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    UnavailableRouteEndpointDetails(
                        label = RouteErrorCopy.START,
                        endpoint = segment.origin,
                        modifier = Modifier.testTag("failed-segment-origin"),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    UnavailableRouteEndpointDetails(
                        label = RouteErrorCopy.END,
                        endpoint = segment.destination,
                        modifier = Modifier.testTag("failed-segment-destination"),
                    )
                }
            }
            Text(
                RouteErrorCopy.OPEN_GOOGLE_BODY,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            if (googleMapsLaunchFailed) {
                Text(
                    RouteErrorCopy.OPEN_GOOGLE_FAILED,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag("planner-google-maps-launch-error"),
                )
            }
            Button(
                onClick = onOpenGoogleMaps,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("planner-open-google-maps-route"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(RouteErrorCopy.OPEN_GOOGLE)
            }
        }
    }
}

@Composable
internal fun UnavailableRouteEndpointDetails(
    label: String,
    endpoint: UnavailableRouteEndpoint,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            endpoint.name,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            RouteErrorCopy.latitude(formatCoordinate(endpoint.coordinate.latitude)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle),
        )
        Text(
            RouteErrorCopy.longitude(formatCoordinate(endpoint.coordinate.longitude)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle),
        )
    }
}

internal fun formatCoordinate(value: Double): String = String.format(Locale.ROOT, "%.6f", value)

internal val RouteDetailsLinkBlue: Color
    @Composable get() = MaterialTheme.colorScheme.primary
