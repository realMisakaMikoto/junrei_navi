package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** The clock time of [value] in [timeZone], the zone of the stop it belongs to. */
internal fun formatTransitTime(value: String, timeZone: String?): String = runCatching {
    val parsed = OffsetDateTime.parse(value)
    val localTime = timeZone?.let(ZoneId::of)?.let(parsed::atZoneSameInstant)?.toLocalTime() ?: parsed.toLocalTime()
    localTime.format(CLOCK)
}.getOrDefault(value)

/** When something leaves and arrives, as far as that is known; null when neither is. */
internal fun formatTimeSpan(departure: String?, arrival: String?): String? = when {
    departure != null && arrival != null -> "$departure → $arrival"
    departure != null -> TransitCopy.leaves(departure)
    arrival != null -> NavigationCopy.arrival(arrival)
    else -> null
}

/** Departure, arrival and length of a ride; without a timetable only its length. */
internal fun formatRideTime(transit: TransitLegDetails, durationSeconds: Double): String = listOfNotNull(
    formatTimeSpan(
        departure = transit.departureTime?.let { formatTransitTime(it, transit.departureTimeZone) },
        arrival = transit.arrivalTime?.let { formatTransitTime(it, transit.arrivalTimeZone) },
    ),
    CommonCopy.travelTime(durationSeconds),
).joinToString(" · ")
