package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.planner.formatTransitTime

/** The leg being travelled on an in-app transit tour: line, direction and the stops to get on and off. */
@Composable
internal fun TransitJourneyDetails(activeLeg: TourLeg?, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val transit = activeLeg?.transit
    val walking = activeLeg?.mode == TravelMode.WALK
    Column(modifier.fillMaxWidth().padding(vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (walking) Icons.AutoMirrored.Rounded.DirectionsWalk else Icons.Rounded.DirectionsBus,
                contentDescription = null,
                tint = c.ink,
            )
            Spacer(Modifier.width(Space.m))
            Column {
                Text(
                    transit?.line ?: when (activeLeg?.mode) {
                        TravelMode.WALK -> NavigationCopy.WALK
                        TravelMode.DRIVE -> NavigationCopy.TAXI
                        else -> NavigationCopy.TRANSIT
                    },
                    color = c.ink,
                    style = MaterialTheme.typography.titleMedium,
                )
                transit?.direction?.let { direction ->
                    Text(NavigationCopy.towards(direction), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (transit == null) {
            Text(
                when (activeLeg?.mode) {
                    TravelMode.WALK -> NavigationCopy.WALK_TO_NEXT
                    TravelMode.DRIVE -> NavigationCopy.TAXI_TO_NEXT
                    else -> CommonCopy.LOADING
                },
                color = c.inkMuted,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            return@Column
        }
        TransitStop(
            label = NavigationCopy.BOARD,
            name = transit.departureStop ?: NavigationCopy.DEPARTURE_STOP,
            details = transitStopDetails(transit.departureTime, transit.departureTimeZone, transit.departurePlatform),
            emphasized = true,
        )
        transit.stopCount?.let { count ->
            Text(NavigationCopy.stopCount(count), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        }
        transit.intermediateStops.forEach { stop ->
            TransitStop(label = NavigationCopy.VIA, name = stop, details = emptyList(), emphasized = false)
        }
        TransitStop(
            label = NavigationCopy.ALIGHT,
            name = transit.arrivalStop ?: NavigationCopy.ARRIVAL_STOP,
            details = transitStopDetails(transit.arrivalTime, transit.arrivalTimeZone, transit.arrivalPlatform),
            emphasized = true,
        )
        if (transit.cancelled) {
            Text(
                NavigationCopy.CANCELLED,
                color = c.warning,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
        } else if (transit.realtime) {
            Text(NavigationCopy.REALTIME, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** The local time at the stop and its platform, as far as the timetable gives them. */
internal fun transitStopDetails(time: String?, timeZone: String?, platform: String?): List<String> =
    listOfNotNull(time?.let { formatTransitTime(it, timeZone) }, platform?.let(NavigationCopy::platform))

@Composable
private fun TransitStop(label: String, name: String, details: List<String>, emphasized: Boolean) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = Space.xs, start = 2.dp)
                .size(if (emphasized) 10.dp else 7.dp)
                .background(if (emphasized) c.ink else c.inkFaint, CircleShape),
        )
        Column(Modifier.weight(1f).padding(start = Space.m)) {
            Text(label, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
            Text(
                name,
                color = c.ink,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
