package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.roundToInt

private const val MILLIS_PER_MINUTE = 60_000.0

/** A shorter wait is none: the walk to the platform takes as long. */
private const val LEAST_WAIT_SECONDS = 60.0

/** Whether a ride runs as planned. [isTrouble] where the user has to know before they set out. */
internal data class RideStanding(val words: String, val isTrouble: Boolean = false)

/**
 * How this ride stands to its timetable, at its last stop for somebody who [isOnBoard] and at the
 * first one for everybody else. Null where nobody follows the ride: a planned time is no news.
 */
internal fun TransitLegDetails.standing(now: Instant, isOnBoard: Boolean = false): RideStanding? {
    if (!realtime) return null
    val planned = if (isOnBoard) scheduledArrivalTime else scheduledDepartureTime
    val expected = if (isOnBoard) arrivalTime else departureTime
    val late = minutesLate(isOnBoard) ?: return RideStanding(TransitCopy.REALTIME)
    val zone = if (isOnBoard) arrivalTimeZone else departureTimeZone
    val plannedClock = planned?.let { clockAt(it, zone, now, usual = expected?.let { time -> timeAtStopOrNull(time, zone) }) }.orEmpty()
    return when {
        late > 0 -> RideStanding(TransitCopy.late(late, plannedClock), isTrouble = true)
        late < 0 -> RideStanding(TransitCopy.early(-late, plannedClock), isTrouble = true)
        else -> RideStanding(TransitCopy.ON_TIME)
    }
}

/** How late this ride is in whole minutes, see [standing]; below zero for early. Null where nobody can tell. */
internal fun TransitLegDetails.minutesLate(isOnBoard: Boolean): Int? = when {
    !realtime -> null
    isOnBoard -> minutesLate(scheduledArrivalTime, arrivalTime)
    else -> minutesLate(scheduledDepartureTime, departureTime)
}

/** In whole minutes; below zero for early. Null where one of the two times is not known. */
private fun minutesLate(planned: String?, expected: String?): Int? {
    val from = planned?.let(::timetableMillisOrNull) ?: return null
    val to = expected?.let(::timetableMillisOrNull) ?: return null
    return ((to - from) / MILLIS_PER_MINUTE).roundToInt()
}

/** A stop on the way as the list of stops shows it. */
internal data class PassedStop(val name: String, val time: String?, val details: String?, val isOffPlan: Boolean)

/** The stops between the first and the last, each with its time by the clock of the first, or about when by [estimate]. */
internal fun TransitLegDetails.passedStops(now: Instant, estimate: RideEstimate? = null): List<PassedStop> {
    val zone = departureTimeZone ?: arrivalTimeZone
    val leaves = (if (isExample) scheduledDepartureTime else departureTime)?.let { timeAtStopOrNull(it, zone) }
    val stops = intermediateStops.filter { it.name.isNotBlank() }
    return stops.mapIndexed { index, stop ->
        val shown = stop.shown(zone, now, leaves, isFollowed = realtime)
        if (estimate == null || shown.time != null) return@mapIndexed shown
        shown.copy(time = roughly(estimate.atStop(index, stops.size), now, usual = estimate.leaves))
    }
}

private fun RideStop.shown(zone: String?, now: Instant, leaves: ZonedDateTime?, isFollowed: Boolean): PassedStop {
    val late = if (!isFollowed) null else minutesLate(scheduledDepartureTime, departureTime) ?: minutesLate(scheduledArrivalTime, arrivalTime)
    val standing = late?.takeIf { it != 0 }?.let { if (it > 0) TransitCopy.lateBy(it) else TransitCopy.earlyBy(-it) }
    return PassedStop(
        name = name,
        time = (departureTime ?: arrivalTime ?: scheduledArrivalTime)?.let { clockAt(it, zone, now, usual = leaves) },
        details = listOfNotNull(standing, platform?.let(NavigationCopy::platform)).joinToString(" · ").ifEmpty { null },
        isOffPlan = standing != null,
    )
}

/** When the next rides of the line leave, for somebody who misses this one. */
internal fun TransitLegDetails.laterInWords(now: Instant): String? {
    val leaves = departureTime?.let { timeAtStopOrNull(it, departureTimeZone) }
    if (leaves == null) return null
    val clocks = departures().drop(1).map { clockAt(it, now, usual = leaves) }
    return clocks.takeIf { it.isNotEmpty() }?.joinToString("、")?.let(TransitCopy::later)
}

/** When the railway last changed this notice. It is about today, so an older one says its day. */
internal fun RideNotice.updatedInWords(zone: String?, now: Instant): String? =
    updatedAt?.let { timeAtStopOrNull(it, zone ?: ZoneId.systemDefault().id) }?.let { TransitCopy.updated(clockAt(it, now, usual = null)) }

private fun clockAt(value: String, zone: String?, now: Instant, usual: ZonedDateTime?): String =
    timeAtStopOrNull(value, zone)?.let { clockAt(it, now, usual) } ?: value

internal fun clockAt(moment: ZonedDateTime, now: Instant, usual: ZonedDateTime?): String =
    CLOCK.format(moment).withDay(moment, now, usual?.toLocalDate())

/**
 * How long the user stands at the stop before the ride at [index] of these walks and rides leaves:
 * what is left of the time since the ride before it got in, after the walk between them.
 */
internal fun List<TourLeg>.waitBefore(index: Int): Double? {
    val leaves = getOrNull(index)?.transit?.departureTime?.let(::timetableMillisOrNull) ?: return null
    val before = subList(0, index).indexOfLast { it.transit != null }
    val arrives = getOrNull(before)?.transit?.arrivalTime?.let(::timetableMillisOrNull) ?: return null
    val between = subList(before + 1, index).sumOf(TourLeg::durationSeconds)
    return ((leaves - arrives) / MILLIS_PER_SECOND - between).takeIf { it >= LEAST_WAIT_SECONDS }
}
