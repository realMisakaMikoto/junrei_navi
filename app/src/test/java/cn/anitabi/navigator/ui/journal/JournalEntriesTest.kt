package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.journal.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class JournalEntriesTest {
    private val station = Scene(PilgrimagePoint("42::60", "东京站", GeoPoint(35.68, 139.76)),
        Anime(42, "作品"), timecodeSeconds = 60.0)
    private val next = station.copy(point = station.point.copy(id = "42::61"), timecodeSeconds = 61.0)
    private val photo = FrameFile("shot.jpg", 123)
    private val time = Instant.parse("2026-12-31T15:30:00Z").toEpochMilli()

    @Test fun dateAndWorkReorderTheSameRecordsAndKeepEachLocalDate() {
        val loose = JournalNote("Street lights", photo, time, "Asia/Tokyo")
        val entry = Visit(station, Shooting.VISITED, time + 1, zone = "UTC")
        val journal = Journal(visits = listOf(entry), notes = listOf(loose))
        val rows = journal.entries()
        val dates = rows.historyGroups(byWork = false, query = "")
        val works = rows.historyGroups(byWork = true, query = "")
        assertEquals(listOf("2027-01-01", "2026-12-31"), dates.map { it.title })
        assertEquals(listOf("作品", "独立手记和随拍"), works.map { it.title })
        assertEquals(setOf(entry.id, loose.id), works.flatMap { it.entries }.map { it.id }.toSet())
        assertEquals(loose.id, rows.historyGroups(false, "LIGHTS").single().entries.single().id)
        assertEquals(entry.id, rows.historyGroups(true, "东京").single().entries.single().id)
    }

    @Test fun prefersTheLatestOriginalForRetakeButDoesNotLoseRepeatPhotosOrNarrative() {
        val original = Visit(station, Shooting.SHOT, time, photo = photo, comparison = FrameFile("pair.jpg", 222))
        val second = original.copy(id = "second", photo = FrameFile("later.jpg", 200), dateMillis = time + 1)
        val later = Visit(station, Shooting.VISITED, time + 2, note = "多云")
        val guest = Visit(station, Shooting.SHOT, time + 3, photo = photo, shared = true)
        val loose = JournalNote(photo = photo, dateMillis = time + 4)
        val journal = Journal(visits = listOf(guest, later, original, second), notes = listOf(loose)).markRetake(station, true)
        val rows = journal.entries()
        val pending = journal.visits.retakeIds()
        assertEquals(second.id, rows.historyGroups(false, "", pending).single().entries.single().id)
        assertEquals(later.id, rows.historyGroups(true, "多云", pending).single().entries.single().id)
        assertEquals(listOf(second.id, original.id), rows.photoAlbums().getValue(42L).map { it.id })
        assertEquals(loose.id, rows.photoAlbums().getValue(TRAVEL_ALBUM).single().id)
        assertEquals(5, rows.historyGroups(true, "").sumOf { it.entries.size })
        assertTrue(journal.markRetake(station, false).visits.retakeIds().isEmpty())
    }

    @Test fun selectingADayBindsOnlyItsMatchingShotAndKeepsThePhotoAndRecordId() {
        val day1 = JournalDay("2026-12-31").add(listOf(station, next))
        val day2 = JournalDay("2027-01-01").add(listOf(station, next))
        val loose = JournalNote("夜景", photo, time, "Asia/Tokyo")
        val book = Journal(journeys = listOf(Journey("东京", listOf(day1, day2)))).record(loose)
        assertEquals(0, book.day(day2.id)?.finished)
        val linked = book.record(loose.atScene(next, day2))
        val visit = linked.visits.single()
        assertEquals(loose.id, visit.id)
        assertEquals(photo, visit.photo)
        assertEquals(day2.stops.last().id, visit.stopId)
        assertEquals(0, linked.day(day1.id)?.finished)
        assertEquals(1, linked.day(day2.id)?.finished)
        assertEquals(StopStatus.PLANNED, linked.day(day2.id)?.stops?.first()?.status)
        assertTrue(linked.notes.isEmpty())
        assertEquals(setOf(42L), linked.entries().photoAlbums().keys)
        assertNull(loose.atScene(next, JournalDay("2027-01-01").add(listOf(station))).dayId)
    }
}
