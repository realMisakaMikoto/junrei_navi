package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.endpoints
import cn.anitabi.navigator.ui.design.TimelineEnd
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.TimelineRow
import cn.anitabi.navigator.ui.design.bleed
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.navigation.LineBadge
import cn.anitabi.navigator.ui.navigation.TripPaints
import cn.anitabi.navigator.ui.navigation.isRide
import cn.anitabi.navigator.ui.navigation.picture
import cn.anitabi.navigator.ui.navigation.rememberNow
import cn.anitabi.navigator.ui.navigation.rideName
import cn.anitabi.navigator.ui.navigation.vehicle
import cn.anitabi.navigator.ui.navigation.wordBeside
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import java.time.Instant
import java.time.ZonedDateTime

/** With text this large the numbers of the summary sit two to a row. */
private const val SUMMARY_LARGE_TEXT = 1.5f

private val LEG_ICON = 28.dp
private val VEHICLE_ICON = 18.dp

/** A whole transit trip at a glance: when it leaves and arrives, and what it is made of. */
@Composable
internal fun TransitJourneySummary(plan: TourPlan, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        val arrival = if (plan.schedule?.returnPointId != null) "回站" else "到达末站"
        val range = if (plan.departureTime != null && plan.arrivalTime != null) " · 出发 → $arrival" else ""
        Text(plan.timesTitle() + range, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        Text(
            plan.times(rememberNow()).line() ?: TransitCopy.WHOLE_TRIP,
            color = c.ink,
            style = MaterialTheme.typography.titleLarge.merge(NumericTextStyle),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransitBreakdown(plan: TourPlan) {
    val c = LocalAppColors.current
    val rides = plan.legs.filter(TourLeg::isRide)
    val largeText = LocalDensity.current.fontScale >= SUMMARY_LARGE_TEXT
    Column(Modifier.fillMaxWidth().padding(vertical = Space.s)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = Space.l),
            maxItemsInEachRow = if (largeText) 2 else 3,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            SummaryValue(TransitCopy.count(plan.schedule.endpoints().numbers(plan.orderedPoints).count { it != null }), TransitCopy.STOPS, Modifier.weight(1f))
            SummaryValue(TransitCopy.rides(rides.size), TransitCopy.RIDES, Modifier.weight(1f))
            plan.walkInWords()?.let { SummaryValue(it, TransitCopy.WALK, Modifier.weight(1f)) }
        }
        Text(
            "${transitPreferenceLabel(plan.transitRoutingPreference)} · " + transitTravelModesLabel(plan.transitTravelModes),
            color = c.inkMuted,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = Space.m),
        )
    }
}

/**
 * The way in short, as a row of signs: how long each walk and taxi takes, and the line of each ride.
 * A long trip scrolls independently of the vertical timeline.
 */
@Composable
internal fun TransitStrip(plan: TourPlan, modifier: Modifier = Modifier, from: Int = 0, showCurrent: Boolean = false) {
    val c = LocalAppColors.current
    val paints = rememberPaints(plan)
    val way = remember(plan.legs, from, showCurrent) { plan.wayInShort(from, showCurrent) }
    Row(
        modifier.horizontalScroll(rememberScrollState()).clearAndSetSemantics {
            contentDescription = (if (showCurrent) "当前行程，" else "") + way.joinToString("，") { leg ->
                if (leg.isRide()) leg.rideName() else leg.rideName() + CommonCopy.travelTime(leg.durationSeconds)
            }
        },
        horizontalArrangement = Arrangement.spacedBy(Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        way.forEachIndexed { index, leg ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(VEHICLE_ICON), c.inkFaint)
                if (showCurrent && index == 0) Text("▶ ", color = c.location, style = MaterialTheme.typography.bodyMedium)
                VehicleIcon(leg, tint = if (showCurrent && index == 0) c.location else c.ink)
                if (leg.isRide()) {
                    LineBadge(leg.rideName(), leg.transit?.let(paints::of), Modifier.padding(start = Space.xxs))
                } else {
                    Text(
                        CommonCopy.travelTime(leg.durationSeconds),
                        color = c.ink,
                        style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle),
                    )
                }
            }
        }
    }
}

/** The colours of the lines of this trip, the same as on its map. */
@Composable
private fun rememberPaints(plan: TourPlan): TripPaints = remember(plan.legs) { TripPaints(plan.legs) }

/** What carries the user along [leg]. A screen reader says it where the words beside it leave it out. */
@Composable
private fun VehicleIcon(leg: TourLeg, tint: Color, title: String = leg.rideName()) {
    val vehicle = leg.vehicle()
    Icon(vehicle.picture(), vehicle.wordBeside(title), Modifier.size(VEHICLE_ICON), tint)
}

/**
 * The trip stop by stop on one line: each place to reach with its number, and under it the way there
 * from the place before, with the time of every stop where the user gets on or off.
 */
@Composable
internal fun TransitJourneyTimeline(
    sections: List<TransitJourneySection>,
    plan: TourPlan,
    modifier: Modifier = Modifier,
    firstNumber: Int = 1,
    manualOrigin: String? = null,
) {
    val now = rememberNow()
    val paints = rememberPaints(plan)
    val starts = remember(plan, sections) { plan.estimatedStarts(sections) }
    val ends = plan.schedule.endpoints()
    val numbers = ends.numbers(plan.orderedPoints, firstNumber)
    val start = plan.orderedPoints.firstOrNull { it.id == ends.origin && it.id != sections.firstOrNull()?.destinationPointId }
    val origin = manualOrigin ?: start?.name
    Column(modifier.fillMaxWidth()) {
        if (starts.any { it != null }) MutedLine(TransitCopy.ESTIMATED, Modifier.padding(bottom = Space.s))
        if (origin != null) TimelineEnd("起点 · $origin", isStart = true)
        sections.forEachIndexed { index, section ->
            val rows = remember(plan, section) { section.rows(plan) }
            SectionHead(section, plan, number = numbers.getOrNull(plan.placeOf(section)),
                isFirst = index == 0 && origin == null, isLast = rows.isEmpty())
            SectionWay(section, rows, plan, paints, now, begins = starts[index], isLast = index == sections.lastIndex,
                manualOrigin = manualOrigin.takeIf { index == 0 })
        }
    }
}

@Composable
private fun SectionHead(section: TransitJourneySection, plan: TourPlan, number: Int?, isFirst: Boolean, isLast: Boolean) {
    val c = LocalAppColors.current
    TimelineRow(number = number, mark = StopMark.NEXT, first = isFirst, last = isLast) {
        Column(Modifier.weight(1f).padding(vertical = Space.s)) {
            Text(
                when (section.destinationPointId) {
                    null -> section.title(plan)
                    plan.schedule?.returnPointId -> "返程 · ${section.endName(plan)}"
                    plan.schedule.endpoints().origin -> "起点 · ${section.endName(plan)}"
                    else -> section.title(plan)
                },
                color = c.ink,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                section.lengthInWords(),
                color = c.inkMuted,
                style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle),
            )
        }
    }
}

/** From where the user sets out to where they arrive. Where nobody knows when, the head says all there is about both. */
@Composable
private fun SectionWay(
    section: TransitJourneySection,
    rows: List<JourneyRow>,
    plan: TourPlan,
    paints: TripPaints,
    now: Instant,
    begins: ZonedDateTime?,
    isLast: Boolean,
    manualOrigin: String?,
) {
    val times = remember(section, begins, now) { section.times(now, begins) }
    val estimates = remember(rows, begins) { rows.estimates(begins) }
    val plain = plainLine()
    val afterSection = plain.takeUnless { isLast }
    times.departure?.let { StopRow(manualOrigin ?: section.startName(plan), it, above = plain, below = plain) }
    rows.forEachIndexed { index, row ->
        val below = if (index == rows.lastIndex && times.arrival == null) afterSection else plain
        val ride = row.leg.transit
        if (ride == null) {
            WayRow(row, below)
        } else {
            val setting = RideSetting(row.leg.durationSeconds, row.waitSeconds, estimates[index])
            RideRows(ride, now, paints.of(ride), above = plain, below, setting = setting, plan = plan)
        }
    }
    times.arrival?.let { StopRow(section.endName(plan), it, above = plain, below = afterSection) }
}

/** A walk or a taxi on the line, or a ride of which nothing is known but that it is one. */
@Composable
private fun WayRow(row: JourneyRow, below: RailLine?) {
    val c = LocalAppColors.current
    // The timeline is one item of a list, and that forgets what has been scrolled out of sight.
    var expanded by rememberSaveable(row) { mutableStateOf(false) }
    // One line more moves the button too little to take it away from under the finger.
    val isMeant = hasSettledOn(expanded)
    val hasMore = row.directions.size > 1
    RailRow(
        above = plainLine(), below, markDrop = LEG_ICON / 2,
        mark = {
            Box(Modifier.size(LEG_ICON).background(c.surfaceMuted, CircleShape), contentAlignment = Alignment.Center) {
                VehicleIcon(row.leg, tint = if (row.leg.mode == TravelMode.WALK) c.inkMuted else c.ink, title = row.title)
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(top = Space.xxs, bottom = Space.m)) {
            Text(row.title, color = c.ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            MutedLine(row.leg.lengthInWords())
            // The turns of a longer walk are only worth their room when they are asked for.
            if (expanded || !hasMore) row.directions.forEach { MutedLine(it) }
            if (hasMore) {
                TextAction(
                    if (expanded) TransitCopy.HIDE_DETAILS else TransitCopy.SHOW_DETAILS,
                    { if (isMeant) expanded = !expanded },
                    Modifier.bleed(Space.m).heightIn(min = Size.touch),
                )
            }
        }
    }
}

internal fun isGoogleRouteInBeta(mode: TravelMode): Boolean = mode == TravelMode.WALK || mode == TravelMode.BIKE
