package cn.anitabi.navigator.ui.planner

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.NoticePresentation
import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.hasLeft
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.design.FoldArrow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TIMELINE_LINE
import cn.anitabi.navigator.ui.design.TIMELINE_RAIL
import cn.anitabi.navigator.ui.design.WorkColors
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.timelineScale
import cn.anitabi.navigator.ui.navigation.LineBadge
import cn.anitabi.navigator.ui.navigation.LinePaint
import cn.anitabi.navigator.ui.navigation.defaultTransitBlue
import cn.anitabi.navigator.ui.navigation.picture
import cn.anitabi.navigator.ui.navigation.rideLength
import cn.anitabi.navigator.ui.navigation.rideName
import cn.anitabi.navigator.ui.navigation.towards
import cn.anitabi.navigator.ui.navigation.transitVehicle
import cn.anitabi.navigator.ui.navigation.wordBeside
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import java.time.Instant

/** A line in a colour closer to the paper than this could not be seen on it. */
private const val LEAST_LINE_CONTRAST = 1.6

/** With text this large the time of a stop stands above its name, so that neither is squeezed. */
private const val STACKED_TEXT = 1.5f

private val RIDE_LINE = 7.dp
private val STOP_DOT = 14.dp
private val STOP_RING = 3.dp
private val PASSED_DOT = 10.dp
private val PASSED_RING = 2.dp
private val VEHICLE_ICON = 20.dp

/** One piece of the line that runs down beside the rows. */
internal data class RailLine(val color: Color, val width: Dp, val dotted: Boolean = false)

/** The thin line beside walks and between places. */
@Composable
internal fun plainLine() = RailLine(LocalAppColors.current.inkMuted, TIMELINE_LINE, dotted = true)

/** The thick line beside a ride, in the colour that the line has on the map. */
@Composable
internal fun rideLine(paint: LinePaint?): RailLine {
    val c = LocalAppColors.current
    val ground = paint?.ground?.takeIf { WorkColors.contrast(it, c.surface.toArgb()) >= LEAST_LINE_CONTRAST }
    return RailLine(ground?.let(::Color) ?: defaultTransitBlue, RIDE_LINE)
}

/**
 * A row beside the rail, whose [mark] stands [markDrop] below the top. The rows touch each other,
 * so the lines [above] and [below] the marks run through; null where the line begins or ends.
 */
@Composable
internal fun RailRow(
    above: RailLine?,
    below: RailLine?,
    markDrop: Dp,
    modifier: Modifier = Modifier,
    mark: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val railWidth = TIMELINE_RAIL * timelineScale()
    Row(
        modifier.fillMaxWidth().drawBehind {
            val rail = railWidth.toPx() / 2
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - rail else rail
            val middle = markDrop.toPx().coerceAtMost(size.height)
            fun segment(line: RailLine, start: Float, end: Float) {
                if (end <= start) return
                val dots = if (line.dotted) PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 7.dp.toPx())) else null
                drawLine(line.color, Offset(x, start), Offset(x, end), line.width.toPx(),
                    cap = if (line.dotted) StrokeCap.Round else StrokeCap.Butt, pathEffect = dots)
            }
            above?.let { segment(it, 0f, middle) }
            below?.let { segment(it, middle, size.height) }
        },
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(railWidth), contentAlignment = Alignment.TopCenter) { mark() }
        Box(Modifier.weight(1f).padding(start = Space.m)) { content() }
    }
}

/** A place where the user gets on or off, sets out or arrives, read aloud as one piece. */
@Composable
internal fun StopRow(
    name: String,
    time: String?,
    above: RailLine?,
    below: RailLine?,
    modifier: Modifier = Modifier,
    details: List<String> = emptyList(),
    ring: Color = LocalAppColors.current.inkMuted,
    isStation: Boolean = false,
) {
    val c = LocalAppColors.current
    val dot = STOP_DOT * timelineScale()
    val drop = Space.s + (dot + Space.xs) / 2
    RailRow(
        above, below, drop, modifier.semantics(mergeDescendants = true) {},
        mark = {
            Box(Modifier.padding(top = drop - dot / 2).size(dot).background(c.surface, CircleShape).border(STOP_RING, ring, CircleShape))
        },
    ) {
        Column(Modifier.padding(vertical = Space.s)) {
            NameAndTime(name, time, if (isStation) FontWeight.SemiBold else FontWeight.Medium)
            if (details.isNotEmpty()) MutedLine(details.joinToString(" · "))
        }
    }
}

@Composable
private fun NameAndTime(name: String, time: String?, weight: FontWeight, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    val c = LocalAppColors.current
    val clock: @Composable (Modifier) -> Unit = { place ->
        time?.let { Text(it, place, color = c.ink, style = style.merge(NumericTextStyle)) }
    }
    if (LocalDensity.current.fontScale >= STACKED_TEXT) {
        clock(Modifier)
        Text(name, color = c.ink, style = style, fontWeight = weight)
        return
    }
    Row(verticalAlignment = Alignment.Top) {
        Text(name, Modifier.weight(1f), color = c.ink, style = style, fontWeight = weight)
        clock(Modifier.padding(start = Space.m))
    }
}

/** Never cut: what stands here is what the user has to find at the station. */
@Composable
internal fun MutedLine(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)

/** How a ride is shown where it stands. */
internal data class RideSetting(
    /** How long it takes, where a stop has no time of its own that says so. */
    val durationSeconds: Double? = null,
    /** How long the user waits for it at the stop. */
    val waitSeconds: Double? = null,
    /** About when it is at its stops, where it has no timetable. */
    val estimate: RideEstimate? = null,
    val isOnBoard: Boolean = false,
    /** Says whose time the first time is, where nothing above has. */
    val saysLocalTime: Boolean = false,
    /** What to say of a ride that does not run; null where something else says it already. */
    val cancelledWords: String? = TransitCopy.CANCELLED,
    val forecast: (@Composable (inTimetable: Boolean) -> Unit)? = null,
    val cursor: cn.anitabi.navigator.core.navigation.RideProgress? = null,
)

/**
 * A ride from the stop to get on to the one to get off: when and where it leaves, its line and
 * direction, whether it is on time and what else to know about it, and on a tap the stops between.
 */
@Composable
internal fun RideRows(
    ride: TransitLegDetails,
    now: Instant,
    paint: LinePaint?,
    above: RailLine?,
    below: RailLine?,
    modifier: Modifier = Modifier,
    setting: RideSetting = RideSetting(),
    plan: TourPlan? = null,
) {
    val times = ride.timesAtStops(now)
    val estimated = setting.estimate?.inWords(now)
    val line = rideLine(paint)
    val connection = if (!setting.isOnBoard) plan?.legs?.connectionFor(ride) else null
    val wait = setting.waitSeconds?.takeIf { connection == null }?.let { TransitCopy.waitAtMost(CommonCopy.travelTime(it)) }
    val cursor = if (setting.cursor != null) remember(ride.departureStop, ride.arrivalStop, ride.intermediateStops) {
        RailCursor()
    } else null
    val centre = Space.s + (STOP_DOT * timelineScale() + Space.xs) / 2
    Column(modifier.fillMaxWidth().rideCursor(cursor, setting.cursor)) {
        if (connection != null) Notice(connection.words(ride, now), warning = connection.tight || connection.interrupted)
        StopRow(
            ride.departureStop ?: NavigationCopy.DEPARTURE_STOP,
            times.departure?.let { if (setting.saysLocalTime) NavigationCopy.localTime(it) else it } ?: estimated?.departure,
            above, below = line, ring = line.color, isStation = true, modifier = cursor.pin(0, centre),
            details = listOfNotNull(
                ride.departurePlatform?.let(NavigationCopy::platform),
                ride.departureEntrance?.let(TransitCopy::entrance),
                wait,
            ),
        )
        RideOnTheWay(ride, now, paint, line, setting, plan, cursor)
        StopRow(
            ride.arrivalStop ?: NavigationCopy.ARRIVAL_STOP,
            times.arrival?.let { if (setting.saysLocalTime && times.departure == null) NavigationCopy.localTime(it) else it } ?: estimated?.arrival,
            above = line, below, ring = line.color, isStation = true,
            modifier = cursor.pin(setting.cursor?.total ?: (ride.intermediateStops.size + 1), centre),
            details = listOfNotNull(
                ride.arrivalPlatform?.let(NavigationCopy::platform),
                ride.arrivalExit?.let(TransitCopy::exit),
            ),
        )
    }
}

@Composable
private fun RideOnTheWay(ride: TransitLegDetails, now: Instant, paint: LinePaint?, line: RailLine, setting: RideSetting, plan: TourPlan?, cursor: RailCursor?) {
    val stops = ride.passedStops(now, setting.estimate)
    // The timeline is one item of a list, and that forgets what has been scrolled out of sight.
    var isOpen by rememberSaveable(ride.departureStop, ride.line, ride.arrivalStop, setting.isOnBoard) { mutableStateOf(setting.isOnBoard) }
    val isMeant = hasSettledOn(isOpen)
    val (google, other) = remember(ride.notices) {
        ride.notices.filterNot { it.unverifiedLegacyWarning }.partition { it.fromGoogleMaps }
    }
    val canExpand = stops.isNotEmpty() || google.any { it.summary != null || it.text != null }
    val foldable = if (!canExpand) Modifier else {
        Modifier
            .clickable(
                onClickLabel = if (isOpen) CommonCopy.COLLAPSE else CommonCopy.EXPAND,
                role = Role.Button,
            ) { if (isMeant) isOpen = !isOpen }
            .semantics { stateDescription = if (isOpen) CommonCopy.UNFOLDED else CommonCopy.FOLDED }
    }
    RailRow(line, line, markDrop = 0.dp) {
        Column(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Column(
                Modifier.fillMaxWidth().clip(Shapes.badge).then(foldable).padding(vertical = Space.xs),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                RideHead(ride, paint)
                StandingLine(ride, now, setting)
                if (setting.forecast == null) ride.hoursInWords()?.let { MutedLine(it) }
                if (ride.isExample) MutedLine(TransitCopy.EXAMPLE_TRAIN)
            }
            DepartureLink(ride, paint, now, plan, setting.forecast?.let { forecast -> { forecast(true) } })
            setting.forecast?.invoke(false)
            remember(other) { other.groupedNotices() }.forEach { NoticeOfLine(it, ride, now) }
            // Keep the vehicle forecast separate from the number of stops the passenger rides.
            Column(Modifier.fillMaxWidth().clip(Shapes.badge).then(foldable)) {
                RideLength(ride, setting.durationSeconds, isOpen.takeIf { canExpand })
                google.forEach { GoogleLineNotice(it, isOpen) }
            }
            if (setting.forecast != null) ride.hoursInWords()?.let { MutedLine(it) }
        }
    }
    if (cursor != null) {
        val here = setting.cursor?.stop ?: 0
        val total = setting.cursor?.total
        if (total != null && total != stops.size + 1) {
            // A partial list has no trustworthy mapping between names and ordinals.
            if (here in 1 until total) {
                StopRow("已过 $here 站", null, line, line,
                    modifier = cursor.pin(here, Space.s + (STOP_DOT * timelineScale() + Space.xs) / 2), ring = line.color)
            } else RailRow(line, line, markDrop = 0.dp) { MutedLine("途经站资料不全") }
            return
        }
        stops.forEachIndexed { i, stop ->
            if (isOpen || setting.cursor?.onBoard == true && i + 1 in here..here + 1) {
                PassedStopRow(stop, line, cursor.pin(i + 1, Space.s + PASSED_DOT * timelineScale() / 2))
            }
        }
    } else AnimatedVisibility(visible = isOpen) {
        Column { stops.forEach { PassedStopRow(it, line) } }
    }
}

/** What to look for at the platform. The picture is read aloud where the line does not say what kind of vehicle it is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RideHead(ride: TransitLegDetails, paint: LinePaint?) {
    val c = LocalAppColors.current
    val vehicle = transitVehicle(ride.vehicleMode)
    val name = ride.rideName()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(vehicle.picture(), vehicle.wordBeside(name), Modifier.size(VEHICLE_ICON), tint = c.ink)
        LineBadge(name, paint, style = MaterialTheme.typography.bodyLarge)
        ride.service?.takeUnless { it in name }?.let {
            Text(it, color = c.ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
    }
    ride.towards()?.let { MutedLine(it) }
}

/**
 * Whether it runs, and whether on time. Said by itself when it changes while the user looks on, and
 * alone: merged into what is tapped here, all of the ride would be read again.
 */
@Composable
private fun StandingLine(ride: TransitLegDetails, now: Instant, setting: RideSetting) {
    val c = LocalAppColors.current
    val standing = if (ride.cancelled) {
        setting.cancelledWords?.let { RideStanding(it, isTrouble = true) }
    } else {
        ride.standing(now, setting.isOnBoard && ride.hasLeft(now.toEpochMilli()))
    } ?: return
    Text(
        standing.words,
        Modifier.semantics(mergeDescendants = true) { liveRegion = if (ride.cancelled) LiveRegionMode.Assertive else LiveRegionMode.Polite },
        color = if (standing.isTrouble) c.warning else c.ink,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
    )
}

/** How many stops the user stays on for and how long that takes. [isOpen] is null where no stop is known by name. */
@Composable
private fun RideLength(ride: TransitLegDetails, durationSeconds: Double?, isOpen: Boolean?) {
    val words = listOfNotNull(ride.rideLength(), durationSeconds?.let(CommonCopy::travelTime)).joinToString(" · ")
    if (words.isEmpty() && isOpen == null) return
    Row(
        Modifier.fillMaxWidth().then(if (isOpen == null) Modifier else Modifier.heightIn(min = Size.touch)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            words.ifEmpty { TransitCopy.STOPS_ON_THE_WAY },
            Modifier.weight(1f, fill = false),
            color = LocalAppColors.current.ink,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (isOpen != null) FoldArrow(folded = !isOpen)
    }
}

@Composable
private fun PassedStopRow(stop: PassedStop, line: RailLine, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val dot = PASSED_DOT * timelineScale()
    val drop = Space.s + dot / 2
    RailRow(
        line, line, drop, modifier.semantics(mergeDescendants = true) {},
        mark = { Box(Modifier.padding(top = Space.s).size(dot).background(c.surface, CircleShape).border(PASSED_RING, line.color, CircleShape)) },
    ) {
        Column(Modifier.padding(vertical = Space.xs)) {
            NameAndTime(stop.name, stop.time, FontWeight.Normal, MaterialTheme.typography.bodyMedium)
            stop.details?.let {
                Text(it, color = if (stop.isOffPlan) c.warning else c.inkMuted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Maps shows the ordered headings below the stop count. Its own short status and
 * description open with the stops. Never infer an extra status, date or affected section. */
@Composable
private fun GoogleLineNotice(notice: RideNotice, expanded: Boolean) {
    val colors = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.xxs),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalAlignment = Alignment.Top,
    ) {
        if (notice.presentation == NoticePresentation.GOOGLE_WARNING) {
            Icon(Icons.Rounded.WarningAmber, contentDescription = "警告", tint = colors.warning,
                modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Text(notice.title, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
            if (expanded) {
                notice.summary?.let { MutedLine(it) }
                notice.text?.let { MutedLine(it) }
            }
        }
    }
}

/** What the railway says about its line at the moment. The headline comes first, and all of it on a tap. */
@Composable
private fun NoticeOfLine(group: NoticeGroup, ride: TransitLegDetails, now: Instant) {
    val notice = group.newest
    val zone = ride.departureTimeZone
    val text = notice.text
    if (text == null && group.versions.size == 1) {
        Notice(notice.title, warning = notice.warnsAboutRide)
        MutedLine(group.context(ride, now))
        return
    }
    var isOpen by rememberSaveable(notice.title) { mutableStateOf(false) }
    val isMeant = hasSettledOn(isOpen)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(Shapes.badge)
                .clickable(
                    onClickLabel = if (isOpen) CommonCopy.COLLAPSE else CommonCopy.EXPAND,
                    role = Role.Button,
                ) { if (isMeant) isOpen = !isOpen }
                .semantics { stateDescription = if (isOpen) CommonCopy.UNFOLDED else CommonCopy.FOLDED }
                .heightIn(min = Size.touch),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Notice(notice.title, Modifier.weight(1f), warning = notice.warnsAboutRide)
            FoldArrow(folded = !isOpen)
        }
        MutedLine(group.context(ride, now))
        if (isOpen) {
            text?.let { MutedLine(it) }
            group.versions.drop(1).forEach { earlier ->
                MutedLine(listOfNotNull(earlier.title, earlier.updatedInWords(zone, now), earlier.text)
                    .joinToString(" · "), Modifier.padding(top = Space.xs))
            }
        }
    }
}
