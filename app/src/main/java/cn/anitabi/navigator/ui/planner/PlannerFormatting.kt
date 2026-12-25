package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.navigation.PlaceClock
import cn.anitabi.navigator.ui.navigation.rideClock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** The clock time of [value] in [timeZone], the zone of the stop it belongs to. */
internal fun formatTransitTime(value: String, timeZone: String?): String =
    timeAtStopOrNull(value, timeZone)?.format(CLOCK) ?: value

/** Null for a text that is no moment, which is shown as it came. */
private fun timeAtStopOrNull(value: String, timeZone: String?): ZonedDateTime? = runCatching {
    val moment = OffsetDateTime.parse(value)
    timeZone?.let(ZoneId::of)?.let(moment::atZoneSameInstant) ?: moment.toZonedDateTime()
}.getOrNull()

/**
 * This clock time with the day of its [moment] before it, unless that is [usual]: the day a bare
 * time is taken for, which is today where no other time stands before it.
 */
internal fun String.withDay(moment: ZonedDateTime, now: Instant, usual: LocalDate? = null): String {
    val today = now.atZone(moment.zone).toLocalDate()
    val day = moment.toLocalDate()
    return if (day == (usual ?: today)) this else "${CommonCopy.day(day, today)} $this"
}

/**
 * When something that goes by a timetable leaves and arrives, each by the clock of its stop. The
 * next bus may only run on Monday: the departure says its day where that is not today, and the
 * arrival where it is not the day of the departure.
 */
internal data class RideTimes(val departure: String?, val arrival: String?) {
    /** Both in one line; null when neither is known. */
    fun line(): String? = when {
        departure != null && arrival != null -> "$departure → $arrival"
        departure != null -> TransitCopy.leaves(departure)
        arrival != null -> NavigationCopy.arrival(arrival)
        else -> null
    }
}

internal fun TransitLegDetails.times(now: Instant): RideTimes =
    rideTimes(departureTime, departureTimeZone, arrivalTime, arrivalTimeZone, now)

/** The times of the whole trip, by the clocks of its first and last stop; those of its rides where it names none itself. */
internal fun TourPlan.times(now: Instant): RideTimes {
    val rides = legs.mapNotNull(TourLeg::transit)
    val first = rides.firstOrNull()
    val last = rides.lastOrNull()
    return rideTimes(
        departureTime ?: first?.departureTime, first?.departureTimeZone,
        arrivalTime ?: last?.arrivalTime, last?.arrivalTimeZone, now,
    )
}

/** Stands over [times] and says whose time it is, where the phone shows another. */
internal fun TourPlan.timesTitle(now: Instant, clock: PlaceClock = rideClock()): String =
    if (times(now).line() != null && clock.isElsewhere(now)) TransitCopy.TITLE_THERE else TransitCopy.TITLE

private fun rideTimes(departure: String?, departureZone: String?, arrival: String?, arrivalZone: String?, now: Instant): RideTimes {
    val leaves = departure?.let { timeAtStopOrNull(it, departureZone) }
    fun inWords(time: String, zone: String?, usual: LocalDate? = null): String {
        val clock = formatTransitTime(time, zone)
        return timeAtStopOrNull(time, zone)?.let { clock.withDay(it, now, usual) } ?: clock
    }
    return RideTimes(
        departure = departure?.let { inWords(it, departureZone) },
        arrival = arrival?.let { inWords(it, arrivalZone, usual = leaves?.toLocalDate()) },
    )
}

/** Departure, arrival and length of a ride; without a timetable only its length. */
internal fun formatRideTime(transit: TransitLegDetails, durationSeconds: Double, now: Instant): String =
    listOfNotNull(transit.times(now).line(), CommonCopy.travelTime(durationSeconds)).joinToString(" · ")
