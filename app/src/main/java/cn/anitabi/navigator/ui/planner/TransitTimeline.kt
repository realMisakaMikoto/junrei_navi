package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TIMELINE_LINE
import cn.anitabi.navigator.ui.design.TIMELINE_RAIL
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.TimelineRow
import cn.anitabi.navigator.ui.design.bleed
import cn.anitabi.navigator.ui.design.timelineScale
import cn.anitabi.navigator.ui.navigation.isRide
import cn.anitabi.navigator.ui.navigation.picture
import cn.anitabi.navigator.ui.navigation.rideLength
import cn.anitabi.navigator.ui.navigation.rideName
import cn.anitabi.navigator.ui.navigation.towards
import cn.anitabi.navigator.ui.navigation.vehicle
import cn.anitabi.navigator.ui.navigation.wordBeside
import cn.anitabi.navigator.ui.theme.NumericTextStyle

/** With text this large the numbers of the summary sit two to a row. */
private const val SUMMARY_LARGE_TEXT = 1.5f
private const val SUMMARY_RIDES_SHOWN = 5

private val LEG_ICON = 28.dp
private val VEHICLE_ICON = 18.dp

/** A whole transit trip at a glance: when it leaves and arrives, and what it is made of. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransitJourneySummary(plan: TourPlan, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val rides = plan.legs.filter(TourLeg::isRide)
    val firstTransit = rides.firstNotNullOfOrNull(TourLeg::transit)
    val lastTransit = rides.mapNotNull(TourLeg::transit).lastOrNull()
    val departure = plan.departureTime ?: firstTransit?.departureTime
    val arrival = plan.arrivalTime ?: lastTransit?.arrivalTime
    val walkingDistance = plan.legs.filter { it.mode == TravelMode.WALK }.sumOf(TourLeg::distanceMeters)
    val largeText = LocalDensity.current.fontScale >= SUMMARY_LARGE_TEXT
    Column(modifier.fillMaxWidth().clip(Shapes.card).background(c.surfaceMuted).padding(Space.l)) {
        Text(TransitCopy.TITLE, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        Text(
            formatTimeSpan(
                departure = departure?.let { formatTransitTime(it, firstTransit?.departureTimeZone) },
                arrival = arrival?.let { formatTransitTime(it, lastTransit?.arrivalTimeZone) },
            ) ?: TransitCopy.WHOLE_TRIP,
            color = c.ink,
            style = MaterialTheme.typography.titleLarge.merge(NumericTextStyle),
        )
        // The card's header already says how long the whole trip takes.
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = Space.l),
            maxItemsInEachRow = if (largeText) 2 else 3,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            SummaryValue(TransitCopy.count(plan.orderedPoints.size), TransitCopy.STOPS, Modifier.weight(1f))
            SummaryValue(TransitCopy.rides(rides.size), TransitCopy.RIDES, Modifier.weight(1f))
            SummaryValue(CommonCopy.distance(walkingDistance), TransitCopy.WALK, Modifier.weight(1f))
        }
        Text(
            "${transitPreferenceLabel(plan.transitRoutingPreference)} · " + transitTravelModesLabel(plan.transitTravelModes),
            color = c.inkMuted,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = Space.m),
        )
        if (rides.isNotEmpty()) SummaryRides(rides, Modifier.padding(top = Space.s))
    }
}

/** The rides in their order, each by the picture of its vehicle and its line. A long trip names only the first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryRides(rides: List<TourLeg>, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    FlowRow(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        rides.take(SUMMARY_RIDES_SHOWN).forEach { ride ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                VehicleIcon(ride, tint = c.ink)
                Text(
                    ride.rideName(),
                    color = c.ink,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = Space.xs),
                )
            }
        }
        val more = rides.size - SUMMARY_RIDES_SHOWN
        if (more > 0) Text(TransitCopy.moreRides(more), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What carries the user along [leg]. A screen reader says it where the words beside it leave it out. */
@Composable
private fun VehicleIcon(leg: TourLeg, tint: Color, title: String = leg.rideName()) {
    val vehicle = leg.vehicle()
    Icon(vehicle.picture(), vehicle.wordBeside(title), Modifier.size(VEHICLE_ICON), tint)
}

/**
 * The trip stop by stop on one line: each place to reach with its number, and under it the walks
 * and rides that lead there.
 */
@Composable
internal fun TransitJourneyTimeline(
    sections: List<TransitJourneySection>,
    plan: TourPlan,
    modifier: Modifier = Modifier,
    firstNumber: Int = 1,
) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        sections.forEachIndexed { index, section ->
            val rows = remember(plan, section) { section.rows(plan) }
            TimelineRow(
                number = firstNumber + plan.placeOf(section),
                mark = StopMark.NEXT,
                first = index == 0,
                last = rows.isEmpty(),
            ) {
                Column(Modifier.weight(1f).padding(vertical = Space.s)) {
                    Text(
                        section.title(plan),
                        color = c.ink,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${CommonCopy.travelTime(section.travelSeconds())} · " +
                            CommonCopy.distance(section.legs.sumOf(TourLeg::distanceMeters)),
                        color = c.inkMuted,
                        style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle),
                    )
                }
            }
            rows.forEachIndexed { number, row ->
                TransitTimelineLegRow(row, showConnector = !(index == sections.lastIndex && number == rows.lastIndex))
            }
        }
    }
}

/** One walk or ride on the line. [showConnector] is false for the last one, where the line ends. */
@Composable
private fun TransitTimelineLegRow(row: JourneyRow, showConnector: Boolean) {
    val c = LocalAppColors.current
    var expanded by remember(row) { mutableStateOf(false) }
    val line = c.hairline
    // The same rail as the numbered stops above and below, which widens with large text.
    val railWidth = TIMELINE_RAIL * timelineScale()
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val rail = railWidth.toPx() / 2
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - rail else rail
            val end = if (showConnector) size.height else LEG_ICON.toPx() / 2
            drawLine(line, Offset(x, 0f), Offset(x, end), TIMELINE_LINE.toPx())
        },
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(railWidth), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.size(LEG_ICON).background(c.surfaceMuted, CircleShape), contentAlignment = Alignment.Center) {
                VehicleIcon(row.leg, tint = if (row.leg.mode == TravelMode.WALK) c.inkMuted else c.ink, title = row.title)
            }
        }
        Column(Modifier.weight(1f).padding(start = Space.m, top = Space.xxs, bottom = Space.l)) {
            Text(row.title, color = c.ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            LegDetails(row, expanded)
            if (row.hasMore) {
                TextAction(
                    if (expanded) TransitCopy.HIDE_DETAILS else TransitCopy.SHOW_DETAILS,
                    { expanded = !expanded },
                    Modifier.bleed(Space.m).heightIn(min = Size.touch),
                )
            }
        }
    }
}

/** What is known about a leg under its name: times, direction and stops of a ride, length of a walk. */
@Composable
private fun LegDetails(row: JourneyRow, expanded: Boolean) {
    val transit = row.leg.transit
    val lines = if (expanded) Int.MAX_VALUE else 2
    when {
        transit != null -> {
            LegLine(formatRideTime(transit, row.leg.durationSeconds))
            transit.towards()?.let { LegLine(it) }
            row.stops?.let { LegLine(it, maxLines = lines) }
            transit.rideLength()?.let { LegLine(it) }
            if (expanded) {
                transit.departurePlatform?.let { LegLine(TransitCopy.boardPlatform(it)) }
                transit.arrivalPlatform?.let { LegLine(TransitCopy.alightPlatform(it)) }
                transit.intermediateStops.takeIf { it.isNotEmpty() }?.let { LegLine(TransitCopy.passing(it.joinToString(" → "))) }
            }
            RideStatus(cancelled = transit.cancelled, realtime = transit.realtime)
        }
        else -> {
            LegLine(TransitCopy.about(CommonCopy.travelTime(row.leg.durationSeconds), CommonCopy.distance(row.leg.distanceMeters)))
            // The turns of a longer walk are only worth their room when they are asked for.
            if (expanded || row.directions.size == 1) row.directions.forEach { LegLine(it, maxLines = lines) }
        }
    }
}

@Composable
private fun LegLine(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text,
        color = LocalAppColors.current.inkMuted,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RideStatus(cancelled: Boolean, realtime: Boolean) {
    val c = LocalAppColors.current
    when {
        cancelled -> Text(
            TransitCopy.CANCELLED,
            color = c.warning,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        realtime -> Text(TransitCopy.REALTIME, color = c.ink, style = MaterialTheme.typography.labelMedium)
    }
}

internal fun googleRouteBetaNotice(mode: TravelMode): String? = when (mode) {
    TravelMode.WALK, TravelMode.BIKE ->
        TransitCopy.BETA_NOTICE
    TravelMode.DRIVE, TravelMode.TRANSIT -> null
}
