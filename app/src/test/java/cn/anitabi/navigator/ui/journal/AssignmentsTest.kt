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
}
