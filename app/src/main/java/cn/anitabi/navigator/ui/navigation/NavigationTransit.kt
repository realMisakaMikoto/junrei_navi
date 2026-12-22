package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.planner.formatTransitTime

/** As wide as the picture of the vehicle, so the names of the stops stand in line with the name of the ride. */
private val MARK_WIDTH = 24.dp
private val STOP_DOT = 10.dp
private val PASSED_DOT = 7.dp

/**
 * The timetable of a ride: its line, its direction, the stops to get on and off and what is
 * between them. [saysLocalTime] names whose time the first of its times is, where nothing above
 * has said so.
 */
@Composable
internal fun TransitJourneyDetails(ride: CardRide, modifier: Modifier = Modifier, saysLocalTime: Boolean = false) {
    val details = ride.details
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth().padding(vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (!ride.isUnderWay) Text(NavigationCopy.NEXT_RIDE, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        RideTitle(details)
        TransitStop(
            label = NavigationCopy.BOARD,
            name = details.departureStop ?: NavigationCopy.DEPARTURE_STOP,
            details = transitStopDetails(details.departureTime, details.departureTimeZone, details.departurePlatform, saysLocalTime),
        )
        StopsOnTheWay(details)
        TransitStop(
            label = NavigationCopy.ALIGHT,
            name = details.arrivalStop ?: NavigationCopy.ARRIVAL_STOP,
            details = transitStopDetails(
                details.arrivalTime,
                details.arrivalTimeZone,
                details.arrivalPlatform,
                saysLocalTime && details.departureTime == null,
            ),
        )
        RideNews(ride)
    }
}

/** The picture is part of what is read aloud: it tells a tram from a bus where the line does not. */
@Composable
private fun RideTitle(details: TransitLegDetails) {
    val c = LocalAppColors.current
    val vehicle = transitVehicle(details.vehicleMode)
    val name = details.rideName()
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Icon(vehicle.picture(), contentDescription = vehicle.wordBeside(name), tint = c.ink, modifier = Modifier.size(MARK_WIDTH))
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(name, color = c.ink, style = MaterialTheme.typography.titleMedium)
            details.direction?.takeIf(String::isNotBlank)?.let { direction ->
                Text(NavigationCopy.towards(direction), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** How many stops the user stays on for, and below it the names of those in between, as far as they are known. */
@Composable
private fun StopsOnTheWay(details: TransitLegDetails) {
    val c = LocalAppColors.current
    val heading = details.stopsHeading() ?: return
    Text(
        heading,
        color = c.inkMuted,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = MARK_WIDTH + Space.m),
    )
    details.passedStops().forEach { name ->
        StopLine(PASSED_DOT, c.inkFaint) { Text(name, color = c.ink, style = MaterialTheme.typography.bodyLarge) }
    }
}

private fun TransitLegDetails.passedStops(): List<String> = intermediateStops.filter(String::isNotBlank)

/** What stands above the names of the stops on the way, so that none of them has to say it again. */
internal fun TransitLegDetails.stopsHeading(): String? =
    listOfNotNull(rideLength(), TransitCopy.PASSING.takeIf { passedStops().isNotEmpty() }).joinToString(" · ").ifEmpty { null }

/** The banner says that the ride under way does not run; of one that is still ahead only the card can. */
@Composable
private fun RideNews(ride: CardRide) {
    val c = LocalAppColors.current
    when {
        ride.details.cancelled -> if (!ride.isUnderWay) {
            Text(
                NavigationCopy.CANCELLED,
                color = c.warning,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
        }
        ride.details.realtime -> Text(NavigationCopy.REALTIME, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * The local time at the stop and its platform, as far as the timetable gives them. [isNamed] adds
 * whose time it is.
 */
internal fun transitStopDetails(time: String?, timeZone: String?, platform: String?, isNamed: Boolean = false): List<String> {
    val shown = time?.let { formatTransitTime(it, timeZone) }
    return listOfNotNull(
        if (isNamed) shown?.let(NavigationCopy::localTime) else shown,
        platform?.let(NavigationCopy::platform),
    )
}

@Composable
private fun TransitStop(label: String, name: String, details: List<String>) {
    val c = LocalAppColors.current
    StopLine(STOP_DOT, c.ink) {
        Text(label, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
        Text(name, color = c.ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        if (details.isNotEmpty()) {
            Text(details.joinToString(" · "), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** One stop beside its mark, read aloud as one piece. */
@Composable
private fun StopLine(dot: Dp, color: Color, content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = Space.xs).width(MARK_WIDTH), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.size(dot).background(color, CircleShape))
        }
        Column(Modifier.weight(1f).padding(start = Space.m), content = content)
    }
}
