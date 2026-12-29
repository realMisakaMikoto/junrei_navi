package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.isDomestic
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.navigation.isRide
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

internal val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** [value] by the clock of its stop, which goes by [timeZone]. Null for a text that is no moment, which is shown as it came. */
internal fun timeAtStopOrNull(value: String, timeZone: String?): ZonedDateTime? = runCatching {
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

/** The same as the route service wrote it, with the zones of the two stops. */
private class Timetable(private val departure: String?, departureZone: String?, private val arrival: String?, arrivalZone: String?) {
    private val leaves = departure?.let { timeAtStopOrNull(it, departureZone) }
    private val arrives = arrival?.let { timeAtStopOrNull(it, arrivalZone) }

    fun inWords(now: Instant) = RideTimes(
        departure = leaves?.let { CLOCK.format(it).withDay(it, now) } ?: departure,
        arrival = arrives?.let { CLOCK.format(it).withDay(it, now, usual = leaves?.toLocalDate()) } ?: arrival,
    )

    /** True where the phone shows another time at one of these moments than stands here. */
    fun isElsewhere(phoneZone: ZoneId): Boolean =
        listOfNotNull(leaves, arrives).any { it.offset != phoneZone.rules.getOffset(it.toInstant()) }
}

private fun TransitLegDetails.timetable() = Timetable(departureTime, departureTimeZone, arrivalTime, arrivalTimeZone)

/** Of the whole trip, from its first stop to its last; by its rides where it names no times itself. */
private fun TourPlan.timetable(): Timetable {
    val rides = legs.mapNotNull(TourLeg::transit)
    val first = rides.firstOrNull()
    val last = rides.lastOrNull()
    val zone = MAINLAND_ZONE.id.takeIf { mapProvider.isDomestic }
    return Timetable(
        departureTime ?: first?.departureTime, first?.departureTimeZone ?: zone,
        arrivalTime ?: last?.arrivalTime, last?.arrivalTimeZone ?: zone,
    )
}

internal fun TransitLegDetails.times(now: Instant): RideTimes = timetable().inWords(now)

/** The same where it stands beside its stops: there an [example][TransitLegDetails.isExample] has its times too. */
internal fun TransitLegDetails.timesAtStops(now: Instant): RideTimes =
    if (!isExample) times(now)
    else Timetable(scheduledDepartureTime, departureTimeZone, scheduledArrivalTime, arrivalTimeZone).inWords(now)

internal fun TourPlan.times(now: Instant): RideTimes = timetable().inWords(now)

/**
 * When this part of the trip begins and ends: its rides with the walks and taxis before and after
 * them, and without a timetable about when if it [begins] then.
 */
internal fun TransitJourneySection.times(now: Instant, begins: ZonedDateTime? = null): RideTimes {
    if (begins != null) {
        return RideTimes(roughly(begins, now, usual = null), estimatedEnd(begins)?.let { roughly(it, now, usual = begins) })
    }
    val first = legs.indexOfFirst(TourLeg::isRide)
    val last = legs.indexOfLast(TourLeg::isRide)
    val leaves = legs.getOrNull(first)?.transit
    val arrives = legs.getOrNull(last)?.transit
    return Timetable(
        leaves?.departureTime?.shiftedBy(-legs.take(first.coerceAtLeast(0)).sumOf(TourLeg::durationSeconds)), leaves?.departureTimeZone,
        arrives?.arrivalTime?.shiftedBy(legs.drop(last + 1).sumOf(TourLeg::durationSeconds)), arrives?.arrivalTimeZone,
    ).inWords(now)
}

/** Null where the text is no moment, because then nobody can say what is before or after it. */
private fun String.shiftedBy(seconds: Double): String? =
    runCatching { OffsetDateTime.parse(this).plusSeconds(seconds.roundToLong()).toString() }.getOrNull()

/** Stands over [times] and says whose time it is, where the phone shows another. */
internal fun TourPlan.timesTitle(phoneZone: ZoneId = ZoneId.systemDefault()): String =
    if (timetable().isElsewhere(phoneZone)) TransitCopy.TITLE_THERE else TransitCopy.TITLE
