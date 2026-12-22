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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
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
import cn.anitabi.navigator.ui.navigation.picture
import cn.anitabi.navigator.ui.navigation.placeName
import cn.anitabi.navigator.ui.navigation.rideLength
import cn.anitabi.navigator.ui.navigation.rideName
import cn.anitabi.navigator.ui.navigation.towards
import cn.anitabi.navigator.ui.navigation.vehicle
import cn.anitabi.navigator.ui.navigation.wordBeside
import cn.anitabi.navigator.ui.theme.NumericTextStyle

/** With text this large the numbers of the summary sit two to a row. */
private const val SUMMARY_LARGE_TEXT = 1.5f
private const val SUMMARY_LINES_SHOWN = 5

/** Text of a leg that is cut to two lines until its details are opened. */
private const val LEG_LONG_TEXT = 64
private val LEG_ICON = 28.dp

/** A whole transit trip at a glance: when it leaves and arrives, and what it is made of. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransitJourneySummary(plan: TourPlan, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val transitLegs = plan.legs.mapNotNull(TourLeg::transit)
    val firstTransit = transitLegs.firstOrNull()
    val lastTransit = transitLegs.lastOrNull()
    val departure = plan.departureTime ?: firstTransit?.departureTime
    val arrival = plan.arrivalTime ?: lastTransit?.arrivalTime
    val walkingDistance = plan.legs.filter { it.mode == TravelMode.WALK }.sumOf(TourLeg::distanceMeters)
    val lineLabels = transitLegs.map(TransitLegDetails::rideName).distinct()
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
            SummaryValue(TransitCopy.rides(transitLegs.size), TransitCopy.RIDES, Modifier.weight(1f))
            SummaryValue(CommonCopy.distance(walkingDistance), TransitCopy.WALK, Modifier.weight(1f))
        }
        Text(
            "${transitPreferenceLabel(plan.transitRoutingPreference)} · " + transitTravelModesLabel(plan.transitTravelModes),
            color = c.inkMuted,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = Space.m),
        )
        if (lineLabels.isNotEmpty()) {
            Text(
                TransitCopy.by(lineLabels.take(SUMMARY_LINES_SHOWN).joinToString(" · ")) +
                    if (lineLabels.size > SUMMARY_LINES_SHOWN) " " + TransitCopy.moreLines(lineLabels.size) else "",
                color = c.ink,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = Space.xxs),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal data class TransitJourneySection(
    val legs: List<TourLeg>,
    val destinationPointId: String?,
)

internal fun groupTransitJourneySections(legs: List<TourLeg>): List<TransitJourneySection> {
    val result = mutableListOf<TransitJourneySection>()
    val pending = mutableListOf<TourLeg>()
    legs.forEach { leg ->
        pending += leg
        if (leg.destinationPointId != null) {
            result += TransitJourneySection(pending.toList(), leg.destinationPointId)
            pending.clear()
        }
    }
    if (pending.isNotEmpty()) result += TransitJourneySection(pending.toList(), null)
    return result
}

/** A walk that comes in several legs, one for every turn, is one row like any other walk. */
internal fun List<TourLeg>.withJoinedWalks(): List<TourLeg> = fold(emptyList()) { rows, leg ->
    val before = rows.lastOrNull()
    if (before?.mode != TravelMode.WALK || leg.mode != TravelMode.WALK) return@fold rows + leg
    rows.dropLast(1) + before.copy(
        to = leg.to,
        geometry = before.geometry + leg.geometry,
        steps = before.steps + leg.steps,
        distanceMeters = before.distanceMeters + leg.distanceMeters,
        durationSeconds = before.durationSeconds + leg.durationSeconds,
        destinationPointId = leg.destinationPointId,
    )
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
            val isWayBack = index == sections.lastIndex && plan.endPolicy == EndPolicy.RETURN_TO_START
            val destination = placeName(plan, section.destinationPointId)
                ?: if (isWayBack) TransitCopy.BACK_TO_START else TransitCopy.NEXT_STOP
            TimelineRow(
                number = firstNumber + plan.placeOf(section),
                mark = StopMark.NEXT,
                first = index == 0,
                last = section.legs.isEmpty(),
            ) {
                Column(Modifier.weight(1f).padding(vertical = Space.s)) {
                    Text(
                        TransitCopy.goTo(destination),
                        color = c.ink,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${CommonCopy.travelTime(section.legs.sumOf(TourLeg::durationSeconds))} · " +
                            CommonCopy.distance(section.legs.sumOf(TourLeg::distanceMeters)),
                        color = c.inkMuted,
                        style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle),
                    )
                }
            }
            val rows = section.legs.withJoinedWalks()
            rows.forEachIndexed { row, leg ->
                TransitTimelineLegRow(leg, showConnector = !(index == sections.lastIndex && row == rows.lastIndex))
            }
        }
    }
}

/** Where the place a part leads to stands in the order, so it has the number it has on the map; the way back comes last. */
private fun TourPlan.placeOf(section: TransitJourneySection): Int =
    orderedPoints.indexOfFirst { it.id == section.destinationPointId }.takeIf { it >= 0 } ?: orderedPoints.size

/** One walk or ride on the line. [showConnector] is false for the last one, where the line ends. */
@Composable
internal fun TransitTimelineLegRow(leg: TourLeg, showConnector: Boolean) {
    val c = LocalAppColors.current
    val transit = leg.transit
    val vehicle = leg.vehicle()
    val name = transit?.rideName() ?: vehicle.word
    val walking = leg.mode == TravelMode.WALK
    val directions = if (walking) leg.steps.map(RouteStep::instruction).filter(String::isNotBlank) else emptyList()
    val stopLabel = transit?.let {
        listOfNotNull(it.departureStop, it.arrivalStop).joinToString(" → ").takeIf(String::isNotBlank)
    }
    val hasExtraDetails = if (walking) {
        directions.size > 1 || directions.any { it.length > LEG_LONG_TEXT }
    } else {
        transit != null && (
            transit.departurePlatform != null ||
                transit.arrivalPlatform != null ||
                transit.intermediateStops.isNotEmpty() ||
                stopLabel.orEmpty().length > LEG_LONG_TEXT
            )
    }
    var expanded by remember(leg) { mutableStateOf(false) }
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
                Icon(
                    vehicle.picture(),
                    contentDescription = vehicle.wordBeside(name),
                    tint = if (walking) c.inkMuted else c.ink,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = Space.m, top = Space.xxs, bottom = Space.l)) {
            Text(name, color = c.ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            LegDetails(leg, expanded, directions, stopLabel)
            if (hasExtraDetails) {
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
private fun LegDetails(leg: TourLeg, expanded: Boolean, directions: List<String>, stopLabel: String?) {
    val transit = leg.transit
    val lines = if (expanded) Int.MAX_VALUE else 2
    when {
        leg.mode == TravelMode.WALK -> {
            LegLine(TransitCopy.about(CommonCopy.travelTime(leg.durationSeconds), CommonCopy.distance(leg.distanceMeters)))
            // The turns of a longer walk are only worth their room when they are asked for.
            if (expanded || directions.size == 1) directions.forEach { LegLine(it, maxLines = lines) }
        }
        transit != null -> {
            LegLine(formatRideTime(transit, leg.durationSeconds))
            transit.towards()?.let { LegLine(it) }
            stopLabel?.let { LegLine(it, maxLines = lines) }
            transit.rideLength()?.let { LegLine(it) }
            if (expanded) {
                transit.departurePlatform?.let { LegLine(TransitCopy.boardPlatform(it)) }
                transit.arrivalPlatform?.let { LegLine(TransitCopy.alightPlatform(it)) }
                transit.intermediateStops.takeIf { it.isNotEmpty() }?.let { LegLine(TransitCopy.passing(it.joinToString(" → "))) }
            }
            RideStatus(cancelled = transit.cancelled, realtime = transit.realtime)
        }
        else -> LegLine(TransitCopy.about(CommonCopy.travelTime(leg.durationSeconds), CommonCopy.distance(leg.distanceMeters)))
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
        cancelled -> Text(TransitCopy.CANCELLED, color = c.warning, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        realtime -> Text(TransitCopy.REALTIME, color = c.ink, style = MaterialTheme.typography.labelMedium)
    }
}

internal fun googleRouteBetaNotice(mode: TravelMode): String? = when (mode) {
    TravelMode.WALK, TravelMode.BIKE ->
        TransitCopy.BETA_NOTICE
    TravelMode.DRIVE, TravelMode.TRANSIT -> null
}
