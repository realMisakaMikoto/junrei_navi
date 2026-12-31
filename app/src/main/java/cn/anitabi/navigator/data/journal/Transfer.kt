package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.data.images.AnitabiImageReference
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.Serializable

internal enum class Attachment(val text: String) {
    TIP("现场提醒"), NOTE("个人笔记"), PHOTO("实拍照片"), PAIR("对比图"),
}

internal data class Item(val visitId: String, val kind: Attachment)

@Serializable
internal enum class FileKind { BACKUP, COMPANION }

@Serializable
internal data class RouteCopy(val trip: StoredTourV2, val savedAt: Long)

/** There is no slot for a backend, a credential, a map tile, a raw route response or a leg. */
@Serializable
internal data class Transfer(
    val kind: FileKind,
    val journal: Journal,
    val routes: List<RouteCopy> = emptyList(),
    val draft: PlannerDraft? = null,
    val format: Int = if (kind == FileKind.COMPANION) 1 else 2,
) {
    val files get() = (journal.visits.flatMap { it.files } + journal.notes.mapNotNull { it.photo }).distinctBy { it.name }
    val size get() = files.sumOf { it.bytes }
    val tips get() = journal.visits.count { it.tip.isNotBlank() }
    val notes get() = journal.visits.count { it.note.isNotBlank() } + journal.notes.count { it.note.isNotBlank() }
    val photos get() = journal.visits.count { it.photo != null } + journal.notes.count { it.photo != null }
    val comparisons get() = journal.visits.count { it.comparison != null }

    fun validate() {
        require(format == 1 || format == 2)
        if (format == 1 || kind == FileKind.COMPANION) {
            require(journal.notes.isEmpty())
            require(journal.visits.none { it.wasShot || it.retakeOverride != null || it.retakeChangedAt != null || it.visitGroup != null })
        }
        require(journal.journeys.map { it.id }.distinct().size == journal.journeys.size)
        val days = journal.journeys.flatMap { it.days }
        require(days.map { it.id }.distinct().size == days.size)
        require(journal.journeys.all { it.days.isNotEmpty() && it.title.length <= 500 })
        journal.validateRecords()
        require(routes.map { it.trip.id }.distinct().size == routes.size)
        val media = files.associateBy { it.name }
        require(media.values.all { it.name.matches(Regex("[a-f0-9-]{36}[.](jpg|png|webp|heic|img)")) && it.bytes in 1..PHOTO_LIMIT })
        require(journal.visits.all { visit ->
            visit.files.distinctBy { it.name }.size == visit.files.size && visit.files.all { media[it.name] == it }
        })
        journal.notes.forEach { note -> note.photo?.let { require(media[it.name] == it) } }
        val stopIds = hashSetOf<String>()
        for (day in days) {
            LocalDate.parse(day.date)
            LocalTime.parse(day.startsAt)
            ZoneId.of(day.zone)
            day.returnBy?.let { LocalTime.parse(it) }
            require(day.allSites.map { it.id }.distinct().size == day.allSites.size)
            require(day.stops.all { it.id.isNotBlank() && stopIds.add(it.id) })
            require(day.returnBy == null || day.station != null)
        }
        require(journal.journeys.all { trip -> trip.pending.distinctBy { it.id }.size == trip.pending.size })
        require(journal.collected.distinctBy { it.id }.size == journal.collected.size)
        val scenes = days.flatMap { it.allSites } + journal.journeys.flatMap { it.pending } + journal.collected +
            journal.favorites.map { it.scene } + journal.visits.map { it.scene }
        require(scenes.all { it.id.isNotBlank() && it.id.length <= 500 && it.name.length <= 2048 &&
            (it.timecodeSeconds == null || it.timecodeSeconds.isFinite() && it.timecodeSeconds >= 0) })
        val drafts = journal.recoveredDrafts + listOfNotNull(draft)
        val points = scenes.map { it.point } + drafts.flatMap { it.selectedPoints } + routes.flatMap { it.trip.selectedPoints }
        val works = scenes.mapNotNull { it.work } + drafts.flatMap { it.selectedAnimes + it.displayAnime } +
            routes.flatMap { it.trip.selectedAnimes + it.trip.displayAnime }
        require(points.all { safeReference(it.imageUrl) && safeReference(it.originUrl) })
        require(works.all { safeReference(it.imageUrl) })
        if (kind == FileKind.BACKUP) {
            drafts.forEach { it.validate() }
            for ((stored) in routes) {
                require(stored.selectedPoints.isNotEmpty() && stored.dwellMinutes in 0..999)
                val ids = stored.selectedPoints.mapTo(hashSetOf()) { it.id }
                require(ids.size == stored.selectedPoints.size && ids.none(String::isBlank))
                require(stored.manualOrderPointIds.distinct().size == stored.manualOrderPointIds.size)
                require(stored.manualOrderPointIds.all { id -> id in ids } && stored.completedPointIds.all { it in ids })
                require(stored.fixedEndPointId == null || stored.fixedEndPointId in ids)
                stored.schedule?.let { it.start; it.deadline }
                stored.toUnresolvedPlan()
                stored.toNavigationProgress()
            }
        } else {
            require(routes.isEmpty() && draft == null && journal.recoveredDrafts.isEmpty() && journal.favorites.isEmpty())
            require(journal.journeys.single().pending.isEmpty() && journal.collected.isEmpty())
            require(journal.journeys.size == 1 && days.all { it.start == null && it.stops.none(DayStop::hidden) })
            val allowed = days.flatMap { it.stops }.associateBy { it.scene.id }
            require(journal.visits.all { visit ->
                visit.shared && visit.scene.id in allowed && visit.dayId == null && visit.stopId == null
            })
        }
    }
}

private fun safeReference(value: String?): Boolean {
    if (value.isNullOrBlank()) return true
    if (AnitabiImageReference.normalize(value) != null) return true
    val url = runCatching { URI(value) }.getOrNull() ?: return false
    return url.scheme in setOf("https", "http") && url.host != null && url.rawUserInfo == null
}

internal fun Journey.shareableVisits(journal: Journal): List<Visit> {
    val available = days.flatMap { it.stops }.filterNot { it.hidden }.map { it.scene.id }.toSet()
    return journal.visits.filter { !it.shared && it.scene.id in available &&
        (it.tip.isNotBlank() || it.note.isNotBlank() || it.files.isNotEmpty()) }
}

internal fun Visit.options() = buildList {
    if (tip.isNotBlank()) add(Attachment.TIP)
    if (note.isNotBlank()) add(Attachment.NOTE)
    if (photo != null) add(Attachment.PHOTO)
    if (comparison != null) add(Attachment.PAIR)
}

private fun Scene.publicCopy(): Scene {
    // Keep public references only, without query strings, signed parameters or a visited flag.
    fun source(link: String?) = link?.let {
        runCatching { URI(it) }.getOrNull()?.takeIf { u ->
            u.scheme == "https" && u.host != null && u.userInfo == null && u.query == null && u.fragment == null
        }?.toString()
    }
    return copy(
        point = point.copy(
            visited = false, originUrl = source(point.originUrl),
            imageUrl = AnitabiImageReference.normalize(point.imageUrl)?.substringBefore('?'),
        ),
        work = work?.copy(imageUrl = null),
    )
}

/** The very same object that the preview counts is passed to the writer. Never traverse the visit's other media. */
internal fun companion(trip: Journey, journal: Journal, choices: Set<Item> = emptySet()): Transfer {
    val copy = trip.copy(pending = emptyList(), days = trip.days.map { day ->
        day.copy(start = null, station = day.station?.publicCopy(), stops = day.stops.filterNot { it.hidden }.map {
            it.copy(scene = it.scene.publicCopy(), status = StopStatus.PLANNED)
        })
    })
    val selected = trip.shareableVisits(journal).mapNotNull { visit ->
        fun chosen(kind: Attachment) = Item(visit.id, kind) in choices
        if (visit.options().none(::chosen)) return@mapNotNull null
        Visit(
            scene = visit.scene.publicCopy(), status = Shooting.VISITED, dateMillis = visit.dateMillis, zone = visit.zone,
            note = if (chosen(Attachment.NOTE)) visit.note else "",
            tip = if (chosen(Attachment.TIP)) visit.tip else "",
            source = if (chosen(Attachment.TIP)) visit.source else "",
            photo = visit.photo?.takeIf { chosen(Attachment.PHOTO) },
            comparison = visit.comparison?.takeIf { chosen(Attachment.PAIR) },
            id = visit.id, shared = true,
        )
    }
    return Transfer(FileKind.COMPANION, Journal(journeys = listOf(copy), visits = selected))
}

internal fun Journal.footprints() = visits.filter { !it.shared && it.scene.isScene }.sortedBy { it.dateMillis }

internal fun Transfer.mediaCopies() = files.associate { it.name to it.copy(name = "${newId()}.${it.name.substringAfterLast('.')}") }

/** Make routes, days, progress links and media independent even when receiving our own file twice. */
internal fun Transfer.rekeyed(media: Map<String, FrameFile> = mediaCopies()): Transfer {
    val ids = mutableMapOf<String, String>()
    fun key(id: String) = ids.getOrPut(id, ::newId)
    fun FrameFile.remap() = media.getValue(name)
    fun schedule(s: cn.anitabi.navigator.core.model.DaySchedule) = s.copy(
        dayId = key(s.dayId), rules = s.rules.mapValues { (_, r) -> if (r.visitId.isBlank()) r else r.copy(visitId = key(r.visitId)) },
    )
    fun restoreDraft(d: PlannerDraft) = d.copy(draftId = key(d.draftId), sourceTourId = d.sourceTourId?.let(::key),
        generatedTourId = d.generatedTourId?.let(::key), schedule = d.schedule?.let(::schedule))
    return copy(
        journal = journal.copy(
            journeys = journal.journeys.map { trip ->
                trip.copy(id = key(trip.id), days = trip.days.map { day ->
                    day.copy(id = key(day.id), stops = day.stops.map { it.copy(id = key(it.id)) })
                })
            },
            visits = journal.visits.map { it.copy(id = key(it.id), dayId = it.dayId?.let(::key),
                stopId = it.stopId?.let(::key), visitGroup = it.visitGroup?.let(::key),
                photo = it.photo?.remap(), comparison = it.comparison?.remap()) },
            notes = journal.notes.map { it.copy(id = key(it.id), photo = it.photo?.remap()) },
            recoveredDrafts = journal.recoveredDrafts.map(::restoreDraft),
        ),
        routes = routes.map { saved ->
            val trip = saved.trip
            val paused = trip.navigationState !in setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED)
            saved.copy(trip = trip.copy(id = key(trip.id), schedule = trip.schedule?.let(::schedule),
                isPaused = paused || trip.isPaused,
                pausedAtEpochMillis = if (paused) trip.pausedAtEpochMillis ?: saved.savedAt else trip.pausedAtEpochMillis))
        },
        draft = draft?.let(::restoreDraft),
    )
}

internal fun Journal.plusCopy(copy: Transfer) = Journal(
    collected = (collected + copy.journal.collected).distinctBy { it.id },
    favorites = (favorites + copy.journal.favorites).distinctBy { it.scene.id },
    journeys = journeys + copy.journal.journeys,
    visits = (visits + copy.journal.visits).sortedByDescending { it.dateMillis },
    notes = (notes + copy.journal.notes).sortedByDescending { it.dateMillis },
    recoveredDrafts = recoveredDrafts + copy.journal.recoveredDrafts + listOfNotNull(copy.draft),
)
