package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.DaySchedule
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.startPlace
import cn.anitabi.navigator.core.model.placesInOrder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Re-evaluate the original deadline before moving a departure. 18:30 must not silently become tomorrow. */
internal fun JournalDay.returnElapsed(now: Instant): Boolean {
    if (station == null || returnBy == null) return false
    return DaySchedule(id, "", date, startsAt, zone, emptyMap(), station.id, returnBy).deadline?.let { it <= now } == true
}

/** Only move a departure within its original local day and before its original return limit. */
internal fun JournalDay.startingNoEarlierThan(now: Instant): JournalDay {
    val local = now.atZone(ZoneId.of(zone))
    if (date != local.toLocalDate().toString() || returnElapsed(now)) return this
    val minute = local.toLocalTime().withSecond(0).withNano(0).toString()
    return if (minute > startsAt) copy(startsAt = minute) else this
}

/** A route is a snapshot. A later journal entry can complete an occurrence without changing that snapshot. */
internal fun JournalDay.continuation(now: Instant): JournalDay {
    if (finished == 0 || returnElapsed(now)) return this
    val local = now.atZone(ZoneId.of(zone))
    return copy(
        start = null,
        date = maxOf(local.toLocalDate(), LocalDate.parse(date)).toString(),
        startsAt = if (date <= local.toLocalDate().toString()) local.toLocalTime().withSecond(0).withNano(0).toString()
            else startsAt,
    )
}

internal fun JournalDay.differsFrom(plan: TourPlan, completed: Set<String> = emptySet()): Boolean {
    val saved = plan.schedule ?: return false
    if (saved.dayId != id) return false
    val pending = next.map { it.id }
    val old = plan.orderedPoints.filterNot { it.id in completed }.mapNotNull {
        saved.rules[it.id]?.visitId?.takeIf(String::isNotEmpty)
    }
    // A fresh route for just the remaining stops has already dropped the old start and time.
    val continued = finished > 0 && plan.startPlace == null
    val changedStart = !continued && (saved.date != date || saved.startsAt != startsAt || start?.id != plan.startPlace?.id)
    return pending != old || changedStart || saved.zone != zone || saved.returnPointId != station?.id ||
        saved.returnBy != returnBy || mode != plan.mode || timedRules().any { (id, rule) -> saved.rules[id] != rule }
}

/** After a route refresh the in-memory itinerary can contain only its unvisited tail. */
internal fun TourPlan.forRepeat(reached: Set<String>) = copy(orderedPoints = placesInOrder(reached))

/** A repeat gets fresh occurrence IDs and the saved order, never the diary entries of the first walk. */
internal fun TourPlan.repeatDay(sites: List<Scene>, date: String, startsAt: String): JournalDay {
    val policy = requireNotNull(schedule)
    val origin = sites.firstOrNull()?.takeIf { first ->
        val rule = policy.rules[first.id]
        first.id != policy.returnPointId && rule?.personal == true && (first.id == startPlace?.id || rule.visitId.isEmpty())
    }
    val end = sites.find { it.id == policy.returnPointId }
    val stops = sites.filterNot { it.id == origin?.id || it.id == end?.id }.map { site ->
        val rule = policy.rules[site.id]
        DayStop(site, rule?.individualMinutes ?: rule?.minutes ?: dwellMinutes,
            rule?.required ?: true, rule?.hideOnShare ?: site.personal)
    }
    return JournalDay(date, stops, startsAt, policy.zone, origin, end, policy.returnBy.takeIf { end != null }, mode,
        shareVenueTime = policy.rules.values.any { it.individualMinutes != null })
}
