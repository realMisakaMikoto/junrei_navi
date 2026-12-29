package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.DaySchedule
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.StopRule
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.joinedPlaceName
import cn.anitabi.navigator.core.model.jointWorkOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable

internal fun newId(): String = UUID.randomUUID().toString()

@Serializable
internal enum class Shooting(val label: String) {
    VISITED("已到访"), SHOT("已拍"), RETAKE("待补拍"), BLOCKED("无法进入"),
}

@Serializable
internal data class FrameFile(val name: String, val bytes: Long, val mime: String = "image/jpeg")

@Serializable
internal data class Visit(
    val scene: Scene,
    val status: Shooting,
    val dateMillis: Long = System.currentTimeMillis(),
    val zone: String = ZoneId.systemDefault().id,
    val note: String = "",
    val tip: String = "",
    val source: String = "",
    val photo: FrameFile? = null,
    val comparison: FrameFile? = null,
    val dayId: String? = null,
    val stopId: String? = null,
    val id: String = newId(),
    val shared: Boolean = false,
) {
    val files get() = listOfNotNull(photo, comparison)
    val date get() = Instant.ofEpochMilli(dateMillis).atZone(ZoneId.of(zone)).toLocalDate()
}

@Serializable
internal data class Favorite(val scene: Scene, val wish: Boolean = true, val saved: Long = System.currentTimeMillis())

@Serializable
internal enum class StopStatus { PLANNED, REACHED, SKIPPED }

@Serializable
internal data class DayStop(
    val scene: Scene,
    val minutes: Int = if (scene.personal) 0 else 15,
    val required: Boolean = true,
    val hidden: Boolean = scene.personal,
    val status: StopStatus = StopStatus.PLANNED,
    val id: String = newId(),
) {
    init { require(minutes in 0..999) }
    fun rule(individualMinutes: Int? = null) = StopRule(minutes, required, scene.personal, hidden, id, individualMinutes)
}

/** A stop is an occurrence, not a unique place in the world. Re-visiting it on another day is independent. */
@Serializable
internal data class JournalDay(
    val date: String,
    val stops: List<DayStop> = emptyList(),
    val startsAt: String = "09:00",
    val zone: String = ZoneId.systemDefault().id,
    val start: Scene? = null,
    val station: Scene? = null,
    val returnBy: String? = null,
    val mode: TravelMode = TravelMode.WALK,
    val id: String = newId(),
    val shareVenueTime: Boolean = false,
) {
    fun isPast(now: Instant): Boolean = LocalDate.parse(date) < now.atZone(ZoneId.of(zone)).toLocalDate()

    val next get() = stops.filter { it.status == StopStatus.PLANNED }
    val sites get() = listOfNotNull(start) + next.map { it.scene } + listOfNotNull(station)
    val allSites get() = listOfNotNull(start) + stops.map { it.scene } + listOfNotNull(station)
    val finished get() = stops.count { it.status == StopStatus.REACHED }
    val dwell get() = timedStops().sumOf { it.minutes }

    fun add(scenes: List<Scene>): JournalDay {
        val existing = stops.mapTo(hashSetOf()) { it.scene.id }
        val added = scenes.distinctBy { it.id }.filterNot { it.id in existing }.map { DayStop(it) }
        return copy(stops = stops + added)
    }

    fun timedRules(): Map<String, StopRule> {
        val originals = if (shareVenueTime) next.associate { it.id to it.minutes } else emptyMap()
        return timedStops().associate { it.scene.id to it.rule(originals[it.id]) }
    }

    fun draft(title: String, now: Instant = Instant.now()): PlannerDraft {
        val items = sites
        require(next.isNotEmpty() || station != null)
        val works = items.mapNotNull { it.work }.distinctBy { it.subjectId }
        val custom = Anime(-1, "自选地点")
        val all = (works + if (items.any { it.personal }) listOf(custom) else emptyList()).ifEmpty { listOf(custom) }
        val shown = when (works.size) {
            0 -> custom
            1 -> works.single()
            else -> jointWorkOf(works)
        }
        val points = items.map { scene ->
            val point = scene.point
            if (works.size > 1 && scene.work != null) point.copy(name = joinedPlaceName(scene.work, point.name)) else point
        }
        val rules = buildMap {
            putAll(timedRules())
            start?.let { put(it.id, StopRule(0, personal = true, hideOnShare = true)) }
            station?.let { put(it.id, StopRule(0, personal = true)) }
        }
        val schedule = DaySchedule(id, title, date, startsAt, zone, rules, station?.id, returnBy.takeIf { station != null })
        return PlannerDraft(
            draftId = newId(), selectedAnimes = all, displayAnime = shown, selectedPoints = points,
            manualOrderRequested = true, mode = mode, endPolicy = if (station == null) EndPolicy.OPEN else EndPolicy.FIXED,
            startPointId = start?.id, useCurrentLocation = start == null, fixedEndPointId = station?.id,
            transitTimeMode = if (schedule.start > now) TransitTimeMode.DEPART_AT else TransitTimeMode.NOW,
            transitDate = date, transitTime = startsAt, transitZoneId = zone, schedule = schedule,
        ).also { it.validate() }
    }
}

internal fun personalPlace(name: String, coordinate: GeoPoint) =
    Scene(PilgrimagePoint("-1::${newId()}", name, coordinate), personal = true)

@Serializable
internal data class Journey(
    val title: String,
    val days: List<JournalDay>,
    val id: String = newId(),
    // A private, unfinished batch belongs to this journey even when no sheet is open.
    val pending: List<Scene> = emptyList(),
) {
    fun queue(scenes: List<Scene>) = copy(pending = (pending + scenes).distinctBy { it.id })

    fun assign(dayId: String, scenes: List<Scene>): Journey {
        require(days.any { it.id == dayId })
        val ids = scenes.mapTo(hashSetOf()) { it.id }
        return edit(dayId) { it.add(scenes) }.copy(pending = pending.filterNot { it.id in ids })
    }

    fun edit(dayId: String, change: (JournalDay) -> JournalDay) =
        copy(days = days.map { if (it.id == dayId) change(it) else it })

    fun addDay(now: Instant? = null): Journey {
        val last = days.maxBy { it.date }
        val next = LocalDate.parse(last.date).plusDays(1)
        val date = now?.let { maxOf(next, it.atZone(ZoneId.of(last.zone)).toLocalDate()) } ?: next
        return copy(days = days + JournalDay(date.toString(), zone = last.zone, mode = last.mode))
    }

    fun moveStop(stopId: String, targetId: String): Journey {
        val origin = days.firstOrNull { day -> day.next.any { it.id == stopId } } ?: return this
        val target = days.firstOrNull { it.id == targetId } ?: return this
        val stop = origin.next.first { it.id == stopId }
        if (target.stops.any { it.scene.id == stop.scene.id }) return this
        return edit(origin.id) { it.copy(stops = it.stops - stop) }.edit(targetId) { it.copy(stops = it.stops + stop) }
    }
}

@Serializable
internal data class Journal(
    val favorites: List<Favorite> = emptyList(),
    val journeys: List<Journey> = emptyList(),
    val visits: List<Visit> = emptyList(),
    val recoveredDrafts: List<PlannerDraft> = emptyList(),
) {
    fun journey(dayId: String) = journeys.find { journey -> journey.days.any { it.id == dayId } }
    fun day(id: String) = journey(id)?.days?.find { it.id == id }
    fun save(journey: Journey) = copy(journeys = listOf(journey) + journeys.filterNot { it.id == journey.id })
    fun editDay(id: String, change: (JournalDay) -> JournalDay) = journey(id)?.let { save(it.edit(id, change)) } ?: this

    /** A confirmation belongs to one occurrence. Do not remove a replacement or a stop
     * that has changed since the question opened. Visits and photos live separately. */
    fun removeStop(dayId: String, stop: DayStop): Journal {
        val day = day(dayId) ?: return this
        if (stop !in day.stops) return this
        return editDay(dayId) { it.copy(stops = it.stops - stop) }
    }

    fun favorite(scene: Scene, wish: Boolean? = null): Journal {
        val rest = favorites.filterNot { it.scene.id == scene.id }
        return copy(favorites = if (wish == null) rest else listOf(Favorite(scene, wish)) + rest)
    }

    fun record(visit: Visit): Journal {
        val result = copy(visits = listOf(visit) + visits.filterNot { it.id == visit.id })
        val day = visit.dayId ?: return result
        if (visit.shared) return result
        return result.editDay(day) { old ->
            old.copy(stops = old.stops.map {
                if (it.id == visit.stopId && it.status == StopStatus.PLANNED) it.copy(status = StopStatus.REACHED) else it
            })
        }
    }
}
