package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.journal.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class AssignmentsTest {
    private val at = Instant.parse("2030-01-01T10:00:00Z")
    private val a = Scene(PilgrimagePoint("42::a", "东京站", GeoPoint(35.0, 140.0)), Anime(42, "东京"))
    private val b = a.copy(point = a.point.copy(id = "42::b"))
    private val first = JournalDay("2030-01-01", zone = "Asia/Tokyo").add(listOf(a))
    private val second = JournalDay("2030-01-02", zone = "Asia/Tokyo").add(listOf(b))
    private val journal = Journal(journeys = listOf(Journey("行程", listOf(first, second), pending = listOf(a, b))),
        visits = listOf(Visit(a, Shooting.SHOT, dayId = first.id, stopId = first.stops.single().id)))

    @Test fun undoRestoresTheDraftAndOnlyRemovesThisDaysNewOccurrence() {
        val (updated, change) = journal.assignScenes(second.id, listOf(a, b, a), at)
        assertEquals(first, updated.day(first.id))
        assertEquals(listOf(b, a), updated.day(second.id)!!.stops.map { it.scene })
        assertEquals(listOf(b), updated.journeys.single().pending)
        assertEquals(1, change!!.added.size)
        assertEquals(updated to null, updated.assignScenes(second.id, listOf(a), at))
        assertEquals(journal, change.undo(updated, at))
        assertNull(change.undo(updated, at.plusSeconds(2 * 86400L)))
        assertEquals(journal to null, journal.assignScenes(first.id, listOf(b), at.plusSeconds(86400L)))
    }

    @Test fun undoCannotRemoveAnEditedOrVisitedStop() {
        val (updated, change) = journal.assignScenes(second.id, listOf(a), at)
        val stop = change!!.added.single()
        val visited = updated.record(Visit(a, Shooting.VISITED, dayId = second.id, stopId = stop.id))
        assertNull(change.undo(visited, at))
        val edited = updated.editDay(second.id) { day ->
            day.copy(stops = day.stops.map { if (it.id == stop.id) it.copy(minutes = 40) else it })
        }
        assertNull(change.undo(edited, at))
    }

    @Test fun draftOnlyConsumesFreshSitesAndUndoPreservesLaterCollections() {
        val c = a.copy(point = a.point.copy(id = "42::c"))
        val initial = journal.copy(collected = listOf(a, b))
        val (result, change) = initial.assignScenes(second.id, listOf(a, b), at, fromDraft = true)
        assertEquals(listOf(b), result.collected)
        val later = result.copy(collected = result.collected + c)
        val undone = change!!.undo(later, at)!!
        assertEquals(listOf(b, c, a), undone.collected)
        assertEquals(initial.journeys, undone.journeys)
        assertEquals(initial.visits, undone.visits)
    }

    @Test fun endpointsCannotBeAddedTwiceAndStayInTheDraftForAnotherDay() {
        val c = a.copy(point = a.point.copy(id = "42::c"))
        val day = first.copy(stops = emptyList(), start = a, station = b)
        val draft = listOf(a, b, c)
        val current = Journal(journeys = listOf(Journey("两天", listOf(day, second), pending = draft)))
        assertEquals(listOf(c), day.unassigned(draft))
        val (updated, change) = current.assignScenes(day.id, draft, at)
        assertEquals(listOf(a, c, b), updated.day(day.id)!!.allSites)
        assertEquals(listOf(a, b), updated.journeys.single().pending)
        assertEquals(current, change!!.undo(updated, at))
    }

    @Test fun movingSeveralStopsPreservesTheirOrderSettingsAndOtherDays() {
        val c = a.copy(point = a.point.copy(id = "42::c"))
        val p = DayStop(a, minutes = 33, required = false, hidden = true)
        val q = DayStop(c, minutes = 18)
        val skip = DayStop(b, status = StopStatus.SKIPPED)
        val source = first.copy(stops = listOf(p, skip, q))
        val third = second.copy(id = "third")
        val trip = Journey("周末", listOf(source, second, third), pending = listOf(c))
        val moved = trip.moveStops(source.id, linkedSetOf(q.id, p.id), second.id)
        assertEquals(listOf(skip), moved.days.first().stops)
        assertEquals(second.stops + listOf(p, q), moved.days[1].stops)
        assertEquals(third, moved.days.last())
        assertEquals(trip.pending, moved.pending)
    }

    @Test fun conflictingOrStaleSelectionNeverMovesJustPartOfABatch() {
        val source = first.add(listOf(b))
        val ids = source.stops.mapTo(hashSetOf()) { it.id }
        val trip = Journey("两天", listOf(source, second))
        assertSame(trip, trip.moveStops(source.id, ids, second.id))
        val free = trip.edit(second.id) { it.copy(stops = emptyList()) }
        assertSame(free, free.moveStops(source.id, ids + "missing", second.id))
        assertSame(free, free.moveStops(source.id, ids, source.id))
        assertSame(free, free.moveStops(source.id, ids, "missing"))
        val station = free.edit(second.id) { it.copy(station = a) }
        assertSame(station, station.moveStops(source.id, ids, second.id))
        for (status in listOf(StopStatus.REACHED, StopStatus.SKIPPED)) {
            val changed = free.edit(source.id) { it.copy(stops = listOf(it.stops.first().copy(status = status), it.stops.last())) }
            assertSame(changed, changed.moveStops(source.id, ids, second.id))
        }
    }

    @Test fun newerTextNeverClaimsAnEarlierPhotographOrSharedRecord() {
        val photo = Visit(a, Shooting.SHOT, dateMillis = 1, photo = FrameFile("a.jpg", 1))
        val shared = photo.copy(id = "copy", shared = true, dateMillis = 5, note = "同行")
        val note = JournalNote(note = "晴天", dateMillis = 3)
        val data = Journal(visits = listOf(shared, photo), notes = listOf(note))
        val (cover, text) = data.highlights()
        assertEquals(photo.id, cover?.id)
        assertEquals(note.id, text?.id)
        val paired = data.copy(notes = listOf(note.copy(photo = FrameFile("b.jpg", 2)))).highlights()
        assertEquals(paired.first, paired.second)
        assertEquals(null to null, Journal().highlights())
    }

    @Test fun collectedPlacesRemainPrivateAndSurviveABackupMerge() {
        val collected = journal.copy(collected = listOf(a, b))
        val backup = Transfer(FileKind.BACKUP, collected)
        backup.validate()
        val decoded = kotlinx.serialization.json.Json.decodeFromString<Transfer>(backup.manifest().decodeToString())
        val merged = Journal(collected = listOf(a)).plusCopy(decoded)
        assertEquals(listOf(a, b), merged.collected)
        val shared = companion(collected.journeys.single(), collected)
        assertTrue(shared.journal.collected.isEmpty())
        assertTrue(shared.journal.journeys.single().pending.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            shared.copy(journal = shared.journal.copy(collected = listOf(a))).validate()
        }
    }
}
