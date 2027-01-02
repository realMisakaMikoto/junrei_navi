package cn.anitabi.navigator.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

/** Immutable copy of the plans for the day a route belongs to. It survives route refresh and process death. */
@Serializable
data class DaySchedule(
    val dayId: String,
    val title: String,
    val date: String,
    val startsAt: String,
    val zone: String,
    val rules: Map<String, StopRule>,
    val returnPointId: String? = null,
    val returnBy: String? = null,
    val movedCount: Int = 0,
    val skippedCount: Int = 0,
) {
    fun time(clock: String): Instant =
        LocalDate.parse(date).atTime(LocalTime.parse(clock)).atZone(ZoneId.of(zone)).toInstant()

    val start get() = time(startsAt)
    val deadline get() = returnBy?.let(::time)?.let { if (it < start) it.atZone(ZoneId.of(zone)).plusDays(1).toInstant() else it }
    fun stay(id: String?, fallback: Int): Int = id?.let { rules[it]?.minutes } ?: fallback
}

/** Start and return pins belong to the route, but do not consume a visit number.
 * Journal stops (including personal visits and shared zero-minute frames) always have a visit ID.
 */
internal data class RouteEndpoints(val origin: String? = null, val station: String? = null) {
    fun label(id: String): String? = when (id) {
        origin -> "起点"
        station -> "返程"
        else -> null
    }

    fun numbers(points: List<PilgrimagePoint>, first: Int = 1): List<Int?> {
        var next = first
        return points.map { if (label(it.id) == null) next++ else null }
    }
}

internal fun DaySchedule?.endpoints(): RouteEndpoints {
    val origin = this?.rules?.entries?.firstOrNull { (id, rule) ->
        id != returnPointId && rule.personal && rule.hideOnShare && rule.minutes == 0 && rule.visitId.isEmpty()
    }?.key
    return RouteEndpoints(origin, this?.returnPointId)
}

@Serializable
data class StopRule(
    val minutes: Int,
    val required: Boolean = true,
    val personal: Boolean = false,
    val hideOnShare: Boolean = false,
    val visitId: String = "",
    // The scheduled time can be zero when another shot at the venue covers this stop.
    val individualMinutes: Int? = null,
) {
    init {
        require(minutes in 0..999)
        require(individualMinutes == null || individualMinutes in 0..999)
    }
}

data class DayEstimate(
    val moves: Long,
    val waits: Long,
    val stays: Long,
    val begins: Instant,
    val deadline: Instant?,
    val reliable: Boolean,
) {
    val seconds get() = moves + waits + stays
    val finish get() = begins.plusSeconds(seconds)
    val marginSeconds get() = if (reliable) deadline?.epochSecond?.minus(finish.epochSecond) else null
}

/** Timed transit already contains waits and intermediate stays. Only the final stay is outside its arrival. */
fun TourPlan.estimateDay(now: Instant): DayEstimate {
    val starts = departureTime?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
    val ends = arrivalTime?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
    val duration = legs.sumOf { it.durationSeconds }.roundToLong().coerceAtLeast(0)
    val stays = legs.mapNotNull { it.destinationPointId }.sumOf { stayAt(it) * 60L }
    val lastStay = legs.lastOrNull()?.destinationPointId?.let { stayAt(it) * 60L } ?: 0L
    val timed = mode == TravelMode.TRANSIT && starts != null && ends != null
    // Fixed timetables keep their published times. A walk planned for this morning can only start now.
    val begins = if (timed) starts else maxOf(schedule?.start ?: now, now)
    val onRoute = if (timed) (ends.epochSecond - begins.epochSecond).coerceAtLeast(0) else duration
    val waits = if (timed) (onRoute - duration - stays + lastStay).coerceAtLeast(0) else 0L
    val known = externalMap == null && legs.isNotEmpty() && legs.none { leg ->
        leg.mode == TravelMode.TRANSIT && (leg.transit?.departureTime == null || leg.transit.cancelled)
    }
    return DayEstimate(duration, waits, stays, begins, schedule?.deadline, known)
}
