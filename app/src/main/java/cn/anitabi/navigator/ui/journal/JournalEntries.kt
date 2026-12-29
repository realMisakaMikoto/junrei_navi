package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.data.journal.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val TRAVEL_ALBUM = -1L
private val recordTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** A view of a saved row, never a second stored copy of the photo or note. */
internal class DiaryEntry private constructor(
    val id: String,
    val dateMillis: Long,
    val zone: String,
    val text: String,
    val photo: FrameFile?,
    val visit: Visit?,
) {
    constructor(note: JournalNote) : this(note.id, note.dateMillis, note.zone, note.note, note.photo, null)
    constructor(visit: Visit) : this(visit.id, visit.dateMillis, visit.zone, visit.note, visit.photo, visit)

    private val localTime = Instant.ofEpochMilli(dateMillis).atZone(ZoneId.of(zone))
    val date get() = localTime.toLocalDate()
    val stamp get() = localTime.format(recordTime)
    val scene get() = visit?.scene
    val workId get() = scene?.takeIf { it.isScene }?.work?.subjectId
    val shared get() = visit?.shared == true
    val title get() = scene?.name ?: text.lineSequence().firstOrNull { it.isNotBlank() } ?: "旅途随拍"

    fun open(book: Book) = book.open(if (visit == null) Page.ReadNote(id) else Page.Review(id))
}

internal fun Journal.entries(): List<DiaryEntry> =
    (notes.map(::DiaryEntry) + visits.map(::DiaryEntry)).sortedByDescending { it.dateMillis }

internal fun List<DiaryEntry>.photoAlbums(): Map<Long, List<DiaryEntry>> =
    filter { !it.shared && it.photo != null }.groupBy { it.workId ?: TRAVEL_ALBUM }

internal fun List<Visit>.retakeIds(): Set<String> = pendingRetakeIds()

internal data class HistoryGroup(val title: String, val entries: List<DiaryEntry>)

internal fun List<DiaryEntry>.historyGroups(
    byWork: Boolean,
    query: String,
    retakes: Set<String>? = null,
): List<HistoryGroup> {
    val term = query.trim()
    val matches = filter { row ->
        term.isEmpty() || listOfNotNull(row.title, row.text, row.stamp, row.scene?.workName, row.scene?.badge,
            row.visit?.tip, row.visit?.source, row.visit?.status?.label).any { it.contains(term, ignoreCase = true) }
    }
    // One current task per shot. Prefer its most recent matching original over a later text-only arrival.
    val rows = if (retakes == null) matches else matches.filter {
        !it.shared && it.workId != null && it.scene?.id in retakes
    }.groupBy { it.workId to it.scene?.id }.values.map { group ->
        group.firstOrNull { it.photo != null } ?: group.first()
    }.sortedByDescending { it.dateMillis }
    return if (byWork) {
        rows.groupBy { it.workId to (it.visit == null) }.values.map { group ->
            val row = group.first()
            HistoryGroup(row.scene?.workName ?: if (row.visit == null) "独立手记和随拍" else "自选地点", group)
        }
    } else {
        rows.groupBy { it.date }.toSortedMap(reverseOrder()).map { (date, group) ->
            HistoryGroup(date.toString(), group)
        }
    }
}
