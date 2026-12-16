package cn.anitabi.navigator.ui.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.core.model.TransitLegDetails
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun formatDuration(seconds: Double): String {
    val totalMinutes = (seconds / 60).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}

internal fun formatTransitTime(value: String?, timeZone: String?): String = value?.let {
    runCatching {
        val parsed = OffsetDateTime.parse(it)
        val localTime = timeZone?.let(ZoneId::of)?.let(parsed::atZoneSameInstant)?.toLocalTime()
            ?: parsed.toLocalTime()
        localTime.format(DateTimeFormatter.ofPattern("HH:mm"))
    }.getOrDefault(it)
} ?: "时间未知"

/** Departure, arrival and length of a ride; without a timetable only its length. */
internal fun formatRideTime(transit: TransitLegDetails, durationSeconds: Double): String {
    val duration = formatDuration(durationSeconds)
    if (transit.departureTime == null && transit.arrivalTime == null) return duration
    val departure = formatTransitTime(transit.departureTime, transit.departureTimeZone)
    val arrival = formatTransitTime(transit.arrivalTime, transit.arrivalTimeZone)
    return "$departure → $arrival · $duration"
}

internal fun formatDistance(meters: Double): String =
    if (meters >= 1000.0) "%.1f km".format(meters / 1000.0) else "${meters.toInt()} m"
