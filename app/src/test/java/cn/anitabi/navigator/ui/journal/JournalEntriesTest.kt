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

    @Test fun arrivalAndMultiplePhotosShareOneHistoryRowWhileAllFilesAndNotesStayReachable() {
        val arrival = Visit(station, Shooting.VISITED, time, "UTC", note = "北门", dayId = "day", stopId = "stop")
        val shot = arrival.copy(id = "shot", status = Shooting.SHOT, dateMillis = time + 60_000, photo = photo, note = "蓝天")
        val more = shot.copy(id = "more", dateMillis = time + 120_000, photo = FrameFile("more.jpg", 234), note = "")
        val later = arrival.copy(id = "note", dateMillis = time + 180_000, note = "傍晚")
        val journal = Journal(visits = listOf(arrival, shot, more, later))
        for (query in listOf("", "蓝天", "北门", "已到访", "已拍", "傍晚", "15:31")) {
            val row = journal.entries().historyGroups(false, query).single().entries.single()
            assertEquals(more.id, row.id)
            assertEquals(2, row.photoCount)
            assertEquals(listOf(later, more, shot, arrival), row.members)
        }
        assertEquals(2, journal.entries().photoAlbums().getValue(42L).size)
        assertEquals(1, journal.entries().historyGroups(true, "").single().entries.size)
    }

    @Test fun aReturnCanStartAnotherVisitAtTheSameStopEvenOnTheSameDay() {
        val first = Visit(station, Shooting.VISITED, time, "UTC", dayId = "day", stopId = "stop")
        val shot = first.copy(id = "a", status = Shooting.SHOT, photo = photo, dateMillis = time + 1)
        val book = Journal().record(first).recordAtStop(shot, false)
            .recordAtStop(shot.copy(id = "b", dateMillis = time + 2), true)
            .recordAtStop(shot.copy(id = "c", dateMillis = time + 3), false)
        assertEquals(listOf(listOf("c", "b"), listOf("a", first.id)),
            book.visits.visitRows().map { row -> row.members.map { it.id } })
        val restored = Transfer(FileKind.BACKUP, book).rekeyed().journal
        assertEquals(listOf(2, 2), restored.visits.visitRows().map { it.members.size })
        assertNotEquals(book.visits.first().visitGroup, restored.visits.first().visitGroup)
    }

    @Test fun neverGuessVisitsByNameCoordinateOrTimeAndAllowAnExplicitReversibleLink() {
        val stop = Visit(station, Shooting.VISITED, time, "UTC", stopId = "tour/42::60")
        val loose = stop.copy(id = "photo", stopId = null, photo = photo, status = Shooting.SHOT)
        val guest = loose.copy(id = "guest", shared = true)
        val otherTrip = stop.copy(id = "other", stopId = "trip2/42::60")
        val otherDate = stop.copy(id = "tomorrow", dateMillis = time + 86_400_000)
        val otherShot = stop.copy(id = "angle", scene = next)
        val otherWork = stop.copy(id = "other-work", scene = station.copy(work = Anime(43, "另一部")))
        val all = Journal(visits = listOf(stop, loose, guest, otherTrip, otherDate, otherShot, otherWork))
        assertEquals(7, all.visits.visitRows().size)
        for (different in listOf(guest, otherTrip, otherDate, otherShot, otherWork)) {
            assertEquals(all, all.regroup(stop, different))
        }
        val linked = all.regroup(loose, stop)
        assertEquals(6, linked.visits.visitRows().size)
        val split = linked.regroup(linked.visits.single { it.id == loose.id }, null)
        assertEquals(7, split.visits.visitRows().size)
        assertEquals(all.visits, split.visits.map { it.copy(visitGroup = null) })
    }

    @Test fun cameraUsesMapOrderEvenWhenNearbyFramesAreDifferentOrNotInTheRoute() {
        val frames = NavigationFrames("tour", listOf(next, station))
        val nearby = station.copy(point = station.point.copy(id = "extra"))
        assertEquals("第 2 站 · 东京站", frames.title(station))
        assertEquals("第 1 站 · 东京站", frames.title(next))
        assertEquals("tour/42::60", frames.fallbackStop(station))
        assertEquals("行程外 · 东京站", frames.title(nearby))
        assertNull(frames.fallbackStop(nearby))
    }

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
