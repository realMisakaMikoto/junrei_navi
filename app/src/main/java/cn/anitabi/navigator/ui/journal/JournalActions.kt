package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.JournalDay
import cn.anitabi.navigator.data.journal.Journey
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.ui.home.HOME_NEARBY_METERS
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

/** A day can be an assignment target without already containing the selected frame. */
internal fun Journal.recordingDay(scene: Scene, dayId: String?): JournalDay? =
    dayId?.let(::day)?.takeIf { day -> day.stops.any { it.scene.id == scene.id } }

internal enum class ShotSource(val label: String) { TODAY("今日行程"), NEARBY("附近"), FAVORITES("收藏") }

internal fun shotSource(days: List<ScheduledDay>, here: GeoPoint?): ShotSource = when {
    days.any { it.day.stops.isNotEmpty() } -> ShotSource.TODAY
    here != null -> ShotSource.NEARBY
    else -> ShotSource.FAVORITES
}

internal data class ShotChoice(
    val scene: Scene,
    val schedule: ScheduledDay? = null,
    val status: String? = null,
    val meters: Double? = null,
) {
    val dayId get() = schedule?.day?.id
}

/** Keep separate occurrences even when two trips have the very same frame today. */
internal fun scheduledShots(days: List<ScheduledDay>): List<ShotChoice> = buildList {
    val next = days.firstNotNullOfOrNull { it.day.next.firstOrNull() }
    days.forEach { schedule ->
        schedule.day.stops.forEach { stop ->
            if (stop === next) add(0, ShotChoice(stop.scene, schedule, "下一站"))
            else add(ShotChoice(stop.scene, schedule, stop.statusLabel))
        }
    }
}

/** Filter to the map's nearby radius before promoting favourites. Distance never implies a day. */
internal fun nearbyChoices(
    scenes: Sequence<Scene>, origin: GeoPoint, favorites: Set<String>,
    snapshot: DiscoverySnapshot? = null, check: () -> Unit = {},
): List<ShotChoice> {
    val nearby = mutableListOf<ShotChoice>()
    val local = hashSetOf<String>()
    scenes.forEach { scene ->
        if (!local.add(scene.id)) return@forEach
        val meters = TourOptimizer.haversineMeters(origin, scene.point.coordinate)
        if (meters <= HOME_NEARBY_METERS) nearby.add(ShotChoice(scene, meters = meters))
    }
    // Avoid materialising the entire discovery catalogue as journal scenes.
    val works = snapshot?.subjects.orEmpty().associateBy { it.id }
    snapshot?.points?.forEach { point ->
        check()
        val meters = TourOptimizer.haversineMeters(origin, point.coordinate)
        if (meters <= HOME_NEARBY_METERS && local.add(point.id)) {
            nearby.add(ShotChoice(point.asScene(works[point.subjectId]), meters = meters))
        }
    }
    nearby.sortWith(compareBy({ it.scene.id !in favorites }, { it.meters }, { it.scene.id }))
    return nearby
}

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
