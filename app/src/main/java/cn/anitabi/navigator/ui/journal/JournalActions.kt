package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.JournalDay
import cn.anitabi.navigator.data.journal.Journey
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.navigation.NavigationRuntime
import java.time.Instant
import java.time.ZoneId

internal fun dayIsGuided(id: String): Boolean {
    val active = NavigationRuntime.state.value
    return active.isInHand && active.plan?.schedule?.dayId == id
}

internal data class ScheduledDay(val trip: Journey, val day: JournalDay, val number: Int)

/** Opening a picker must not move the main map. Start near this day's stops, or a nearby day if empty. */
internal fun Journey.pickCenter(day: JournalDay): GeoPoint? {
    fun anchor(d: JournalDay) = (d.stops.firstOrNull()?.scene ?: d.start ?: d.station)?.point?.coordinate
    anchor(day)?.let { return it }
    val index = days.indexOfFirst { it.id == day.id }
    for (distance in 1..days.lastIndex) {
        days.getOrNull(index - distance)?.let { anchor(it) }?.let { return it }
        days.getOrNull(index + distance)?.let { anchor(it) }?.let { return it }
    }
    return null
}

internal fun Journal.today(now: Instant): List<ScheduledDay> =
    journeys.flatMap { trip ->
        trip.days.mapIndexedNotNull { index, day ->
            if (now.atZone(ZoneId.of(day.zone)).toLocalDate().toString() == day.date) {
                ScheduledDay(trip, day, index + 1)
            } else null
        }
    }.sortedBy { it.day.startsAt }

internal val JournalDay.progress: String
    get() = listOfNotNull(
        "已到访 $finished 个",
        "待访 ${next.size} 个",
        (stops.size - finished - next.size).takeIf { it > 0 }?.let { "已跳过 $it 个" },
    ).joinToString(" · ")

/** An assignment belongs to this open day sheet. Neither map selection nor favorites are consumed. */
internal fun Page.Day.assigned(sites: List<Scene>) {
    val added = sites.mapTo(hashSetOf()) { it.id }
    remaining = remaining.filterNot { it.id in added }
    chosenIds = emptySet()
    distributing = false
}

internal fun JournalDay.unassigned(sites: List<Scene>): List<Scene> {
    val placed = stops.mapTo(hashSetOf()) { it.scene.id }
    return sites.filter { placed.add(it.id) }
}
