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
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

internal fun newId(): String = UUID.randomUUID().toString()

@Serializable
internal enum class Shooting(val label: String) {
    VISITED("已到访"), SHOT("已拍"), RETAKE("待补拍"), BLOCKED("无法进入"),
}

@Serializable
internal data class FrameFile(val name: String, val bytes: Long, val mime: String = "image/jpeg")

/** A note or a travel photo without a location. Never implies arrival at a stop. */
@Serializable
internal data class JournalNote(
    val note: String = "",
    val photo: FrameFile? = null,
    val dateMillis: Long = System.currentTimeMillis(),
    val zone: String = ZoneId.systemDefault().id,
    val id: String = newId(),
) {
    val date get() = Instant.ofEpochMilli(dateMillis).atZone(ZoneId.of(zone)).toLocalDate()

    fun validate() {
        require(id.isNotBlank() && (note.isNotBlank() || photo != null))
        ZoneId.of(zone)
    }
}

@OptIn(ExperimentalSerializationApi::class)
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
    // Preserve a manual SHOT even if the same entry is later edited and has no photo.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val wasShot: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val retakeOverride: Boolean? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val retakeChangedAt: Long? = null,
    // Explicit return to a stop, or a manual link for older photographs without a stop.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val visitGroup: String? = null,
) {
    val files get() = listOfNotNull(photo, comparison)
    val date get() = Instant.ofEpochMilli(dateMillis).atZone(ZoneId.of(zone)).toLocalDate()
    val collected get() = wasShot || status == Shooting.SHOT || photo != null

    // Older records carry these two decisions only in the status field.
    val retakeDecision get() = retakeOverride ?: when (status) {
        Shooting.RETAKE -> true
        Shooting.SHOT -> false
        else -> null
    }
}

private fun Visit.belongsTo(site: Scene): Boolean = !shared && scene.isScene &&
    scene.work?.subjectId == site.work?.subjectId && scene.id == site.id

// v1 only recorded a visit date. An explicit decision always supersedes that fallback,
// even if a visit was entered with a future date or its date was edited afterwards.
private val decisionOrder = compareByDescending<Visit> { it.retakeChangedAt != null }
    .thenByDescending { it.retakeChangedAt ?: it.dateMillis }

internal fun List<Visit>.collectedIds(): Set<String> = asSequence()
    .filter { !it.shared && it.scene.isScene && it.collected }.map { it.scene.id }.toSet()

/** A later arrival or text note has no say in a pending retake. */
internal fun List<Visit>.pendingRetakeIds(): Set<String> = asSequence()
    .filter { !it.shared && it.scene.isScene && it.retakeDecision != null }
    .sortedWith(decisionOrder).distinctBy { it.scene.work?.subjectId to it.scene.id }
    .filter { it.retakeDecision == true }.map { it.scene.id }.toSet()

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

    // Start, stops and return share one set of point IDs in PlannerDraft.
    fun unassigned(sites: List<Scene>): List<Scene> {
        val used = allSites.mapTo(hashSetOf()) { it.id }
        return sites.filter { used.add(it.id) }
    }

    fun add(scenes: List<Scene>) = copy(stops = stops + unassigned(scenes).map { DayStop(it) })

    /** The drag indices count only pending stops. Past visits and skips keep their slots. */
    fun movePending(from: Int, to: Int): JournalDay {
        val pending = next.toMutableList()
        if (from == to || from !in pending.indices || to !in pending.indices) return this
        pending.add(to, pending.removeAt(from))
        val order = pending.iterator()
        return copy(stops = stops.map { if (it.status == StopStatus.PLANNED) order.next() else it })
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
        return moveStops(origin.id, setOf(stopId), targetId)
    }

    /** Move whole occurrences in itinerary order. A stale or conflicting batch leaves both days intact. */
    fun moveStops(sourceId: String, stopIds: Set<String>, targetId: String): Journey {
        if (sourceId == targetId || stopIds.isEmpty()) return this
        val origin = days.firstOrNull { it.id == sourceId } ?: return this
        val target = days.firstOrNull { it.id == targetId } ?: return this
        val moving = origin.next.filter { it.id in stopIds }
        val places = target.allSites.mapTo(hashSetOf()) { it.id }
        if (moving.size != stopIds.size || moving.any { !places.add(it.scene.id) }) return this
        return copy(days = days.map { day ->
            when (day.id) {
                sourceId -> day.copy(stops = day.stops.filterNot { it.id in stopIds })
                targetId -> day.copy(stops = day.stops + moving)
                else -> day
            }
        })
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class Journal(
    val favorites: List<Favorite> = emptyList(),
    val journeys: List<Journey> = emptyList(),
    val visits: List<Visit> = emptyList(),
    val recoveredDrafts: List<PlannerDraft> = emptyList(),
    // Existing companion readers reject unknown keys, including empty arrays.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val notes: List<JournalNote> = emptyList(),
    // Private picks that cannot enter the route draft, e.g. when a saved route is open.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val collected: List<Scene> = emptyList(),
) {
    fun withoutCollected(sites: List<Scene>): Journal {
        if (collected.isEmpty()) return this
        val ids = sites.mapTo(hashSetOf()) { it.id }
        return copy(collected = collected.filterNot { it.id in ids })
    }

    val recordCount get() = visits.size + notes.size

    fun validateRecords() {
        val ids = hashSetOf<String>()
        for (visit in visits) {
            require(visit.id.isNotBlank() && ids.add(visit.id))
            require(visit.visitGroup == null || !visit.shared && visit.visitGroup.isNotBlank())
            ZoneId.of(visit.zone)
        }
        for (note in notes) {
            require(ids.add(note.id))
            note.validate()
        }
    }

    fun journey(dayId: String) = journeys.find { journey -> journey.days.any { it.id == dayId } }
    fun day(id: String) = journey(id)?.days?.find { it.id == id }
    fun save(journey: Journey) = copy(journeys = listOf(journey) + journeys.filterNot { it.id == journey.id })
    fun editDay(id: String, change: (JournalDay) -> JournalDay) = journey(id)?.let { save(it.edit(id, change)) } ?: this

    /** Only the confirmed occurrences on this exact day. A concurrent edit cancels the entire batch. */
    fun removeStops(expected: JournalDay, ids: Set<String>): Journal {
        if (ids.isEmpty() || day(expected.id) != expected) return this
        val remaining = expected.stops.filterNot { it.id in ids }
        if (expected.stops.size - remaining.size != ids.size) return this
        return editDay(expected.id) { it.copy(stops = remaining) }
    }

    fun favorite(scene: Scene, wish: Boolean? = null): Journal {
        val rest = favorites.filterNot { it.scene.id == scene.id }
        return copy(favorites = if (wish == null) rest else listOf(Favorite(scene, wish)) + rest)
    }

    fun record(note: JournalNote): Journal {
        note.validate()
        require(visits.none { it.id == note.id })
        return copy(notes = listOf(note) + notes.filterNot { it.id == note.id })
    }

    private fun decideRetake(visit: Visit, enabled: Boolean): Visit {
        val last = visits.asSequence().filter { it.belongsTo(visit.scene) }.mapNotNull { it.retakeChangedAt }.maxOrNull()
        val now = System.currentTimeMillis()
        // Two decisions can occur in the same millisecond, or the system clock may have moved back.
        val changedAt = if (last == null || last < now) now else Math.addExact(last, 1L)
        return visit.copy(retakeOverride = enabled, retakeChangedAt = changedAt)
    }

    fun markRetake(scene: Scene, enabled: Boolean): Journal {
        val target = visits.firstOrNull { it.belongsTo(scene) } ?: return this
        val updated = decideRetake(target, enabled)
        return copy(visits = visits.map { if (it.id == target.id) updated else it })
    }

    fun record(visit: Visit): Journal {
        val previous = visits.find { it.id == visit.id }
        require(previous == null || previous.scene.id == visit.scene.id)
        val edited = if (previous == null) visit else visit.copy(
            wasShot = previous.wasShot || (previous.collected && !visit.collected),
            retakeOverride = previous.retakeOverride,
            retakeChangedAt = previous.retakeChangedAt,
        )
        val entry = when {
            visit.shared || !visit.scene.isScene -> edited
            visit.status == Shooting.RETAKE && previous?.status != visit.status -> decideRetake(edited, true)
            visit.status == Shooting.SHOT && (previous == null || previous.status != visit.status ||
                previous.photo == null && visit.photo != null) -> decideRetake(edited, false)
            // Freeze the effective legacy choice before an edit changes its original ordering.
            previous != null && previous.retakeChangedAt == null && previous.retakeDecision != null &&
                (previous.dateMillis != visit.dateMillis || previous.status != visit.status) -> {
                val latest = visits.asSequence().filter { it.belongsTo(visit.scene) && it.retakeDecision != null }
                    .minWithOrNull(decisionOrder)
                if (latest?.retakeChangedAt == null) decideRetake(edited, latest?.retakeDecision == true) else edited
            }
            else -> edited
        }
        val result = copy(visits = listOf(entry) + visits.filterNot { it.id == visit.id },
            notes = notes.filterNot { it.id == visit.id })
        val day = visit.dayId ?: return result
        if (visit.shared) return result
        return result.editDay(day) { old ->
            old.copy(stops = old.stops.map {
                if (it.id == visit.stopId && it.scene.id == visit.scene.id && it.status == StopStatus.PLANNED) {
                    it.copy(status = StopStatus.REACHED)
                } else it
            })
        }
    }
}
