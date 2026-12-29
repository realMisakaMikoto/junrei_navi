package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.ui.planner.stayLabel
import cn.anitabi.navigator.ui.planner.toUiState
import cn.anitabi.navigator.ui.search.withPlaces
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class JournalTest {
    private val point = GeoPoint(35.065, 136.691)
    private val work = Anime(811, "夏の庭")
    private val site = Scene(PilgrimagePoint("811::hall", "走廊", point), work, "桑名", episode = "03")
    private val hotel = personalPlace("秘密住宿", GeoPoint(34.51, 135.121212))
    private val station = personalPlace("桑名站", point)
    private val stop = DayStop(site, 25, required = false)
    private val day = JournalDay("2026-12-29", listOf(stop, DayStop(hotel)), station = station, returnBy = "18:30",
        zone = "Asia/Tokyo", start = personalPlace("私人起点", GeoPoint(34.52, 135.141414)))
    private val trip = Journey("两天", listOf(day)).addDay()
    private val original = FrameFile(newId() + ".jpg", 4)
    private val pair = FrameFile(newId() + ".jpg", 2)
    private val visit = Visit(site, Shooting.SHOT, note = "私人随笔", tip = "南侧施工", source = "现场",
        photo = original, comparison = pair, dayId = day.id, stopId = stop.id)
    private val journal = Journal(listOf(Favorite(site)), listOf(trip), listOf(visit))

    @Test fun pendingPicksSurviveCloseRestartAndBackupButNeverLeaveWithFriends() = runBlocking {
        val directory = Files.createTempDirectory("pending").toFile()
        try {
            val batch = trip.queue(listOf(site, hotel, site))
            val store = JournalStore(directory)
            assertTrue(store.update { it.save(batch) })
            assertTrue(store.update { it.save(batch.assign(trip.days.last().id, listOf(site))) })
            val reopened = JournalStore(directory)
            assertTrue(reopened.update { it })
            val saved = reopened.state.value.journey(day.id)!!
            assertEquals(listOf(hotel), saved.pending)
            assertEquals(1, saved.days.last().stops.size)
            assertTrue(companion(saved, reopened.state.value).journal.journeys.single().pending.isEmpty())
            val backup = Transfer(FileKind.BACKUP, reopened.state.value)
            val decoded = Json.decodeFromString<Transfer>(Json.encodeToString(backup))
            decoded.validate()
            assertEquals(listOf(hotel), decoded.rekeyed().journal.journeys.single().pending)
            val imported = companion(saved, reopened.state.value)
            val injected = imported.copy(journal = Journal(journeys = listOf(imported.journal.journeys.single().queue(listOf(site)))))
            assertTrue(runCatching { injected.validate() }.isFailure)
            assertTrue(Json.decodeFromString<Journey>("""{"title":"old","days":[]}""").pending.isEmpty())
        } finally { directory.deleteRecursively() }
        Unit
    }

    @Test fun plannerShowsTheScheduledStayAndNeverCarriesItsDeadlineIntoADifferentSelection() {
        val draft = day.draft("两天")
        val ui = draft.toUiState(null)
        assertEquals("逐点安排 · 共 25 分", ui.stayLabel())
        assertEquals("不停留", ui.copy(completedPointIds = setOf(site.id)).stayLabel())
        assertEquals(station.id, ui.fixedEndPointId)
        assertEquals("18:30", ui.schedule?.returnBy)
        val changed = draft.withPlaces(listOf(work), work, listOf(site.point))
        assertNull(changed.schedule)
        changed.validate()
    }

    @Test fun preciseSharingNeverIncludesCompanionInputsOrPrivatePlaces() {
        val empty = companion(trip, journal)
        val plain = empty.manifest().decodeToString()
        assertFalse("秘密住宿" in plain || "私人起点" in plain || "135.141414" in plain)
        assertFalse("私人随笔" in plain || "南侧施工" in plain)
        assertTrue(empty.files.isEmpty() && empty.journal.visits.isEmpty())
        assertTrue(empty.journal.favorites.isEmpty() && empty.routes.isEmpty())
        val share = companion(trip, journal, setOf(Item(visit.id, Attachment.PAIR), Item(visit.id, Attachment.TIP)))
        val text = share.manifest().decodeToString()
        assertEquals(listOf(pair), share.files)
        assertTrue("南侧施工" in text)
        assertFalse(original.name in text || "私人随笔" in text)
        assertEquals(0, companion(trip, journal).files.size)
    }

    @Test fun backupsRoundTripWithoutAnAlbumAndKeepTwoVisits() = runBlocking {
        val old = visit.copy(dateMillis = visit.dateMillis - 86_400_000, id = newId(), photo = pair, comparison = null)
        val two = journal.copy(visits = listOf(visit, old))
        val payload = Transfer(FileKind.BACKUP, two, draft = day.draft("巡礼"))
        val directory = Files.createTempDirectory("journal").toFile()
        try {
            val store = JournalStore(directory)
            listOf(original, pair).forEach { source ->
                val file = store.media(source)
                file.parentFile!!.mkdirs()
                file.writeBytes(ByteArray(source.bytes.toInt()) { (it + 1).toByte() })
            }
            val saved = ByteArrayOutputStream()
            payload.writeArchive(saved, store::media)
            val staged = File(directory, "received").also { it.mkdir() }
            val unpacked = readArchive(saved.toByteArray().inputStream(), staged, FileKind.BACKUP) {}
            assertEquals(payload, unpacked)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), File(staged, original.name).readBytes())
            val copy = unpacked.rekeyed()
            assertEquals(copy.journal.journeys.single().days.first().id, copy.journal.visits.first().dayId)
            assertEquals(copy.journal.journeys.single().days.first().stops.first().id, copy.journal.visits.first().stopId)
            assertEquals(copy.journal.visits.last().photo, copy.journal.visits.first().comparison)
            assertNotEquals(visit.photo, copy.journal.visits.first().photo)
            assertEquals(2, journal.plusCopy(copy).journeys.size)
            assertTrue(store.update { two })
            val reopened = JournalStore(directory)
            assertTrue(reopened.update { it })
            assertEquals(two, reopened.state.value)
        } finally { directory.deleteRecursively() }
        Unit
    }

    @Test fun aMissingFileOrUnlistedArchiveEntryCannotClaimSuccess() {
        fun archive(path: String?): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use {
                it.putNextEntry(ZipEntry("journal.json"))
                it.write(Transfer(FileKind.BACKUP, journal).manifest())
                if (path != null) {
                    it.putNextEntry(ZipEntry(path))
                    it.write(3)
                }
            }
            return out.toByteArray()
        }
        val folder = Files.createTempDirectory("reject").toFile()
        try {
            for (path in listOf(null, "../the-album", "photos/" + original.name)) {
                assertTrue(runCatching { readArchive(archive(path).inputStream(), folder, FileKind.BACKUP) {} }.isFailure)
            }
        } finally { folder.deleteRecursively() }
    }

    @Test fun movedAndSkippedStopsSurviveReopeningAndCannotEraseRealHistory() {
        val next = trip.days.last().id
        val moved = trip.moveStop(stop.id, next)
        assertEquals(stop.id, moved.days.last().stops.single().id)
        assertEquals(station, moved.days.first().station)
        val reached = journal.record(visit)
        assertEquals(1, reached.day(day.id)?.finished)
        assertEquals(reached.journeys.first(), reached.journeys.first().moveStop(stop.id, next))
        val changed = journal.editDay(day.id) { it.copy(stops = listOf(stop.copy(status = StopStatus.SKIPPED))) }
        val restored = Json.decodeFromString<Journal>(Json.encodeToString(changed))
        assertTrue(restored.day(day.id)!!.next.isEmpty())
        assertEquals("18:30", restored.day(day.id)!!.returnBy)
        assertEquals(visit, restored.visits.single())
        assertFalse("私人随笔" in restored.footprintGeoJson())
    }

    @Test fun deletingOneStopSurvivesReopeningWithoutErasingOtherDaysOrPersonalRecords() = runBlocking {
        val neighbor = DayStop(site.copy(point = site.point.copy(id = "811::second")), minutes = 10)
        val first = day.copy(stops = listOf(stop, neighbor), shareVenueTime = true)
        val other = trip.days.last().add(listOf(site))
        val originalTrip = trip.copy(days = listOf(first, other), pending = listOf(hotel))
        val folder = Files.createTempDirectory("journal-remove").toFile()
        try {
            val store = JournalStore(folder)
            assertTrue(store.update { journal.save(originalTrip) })
            assertTrue(store.update { it.removeStop(first.id, stop) })
            val reopened = JournalStore(folder)
            assertTrue(reopened.update { it })
            val saved = reopened.state.value
            val edited = requireNotNull(saved.day(first.id))
            assertEquals(first.copy(stops = listOf(neighbor)), edited)
            assertEquals(10, edited.dwell)
            assertEquals(other, saved.day(other.id))
            assertEquals(listOf(hotel), saved.journey(first.id)?.pending)
            assertEquals(journal.favorites, saved.favorites)
            assertEquals(journal.visits, saved.visits)
            val draft = edited.draft("两天")
            assertEquals(listOf(first.start!!.id, neighbor.scene.id, station.id), draft.selectedPoints.map { it.id })
            assertFalse(site.id in draft.schedule!!.rules)
            assertEquals(2, edited.add(listOf(site)).stops.size)
        } finally { folder.deleteRecursively() }
        Unit
    }

    @Test fun deletionOnlyAffectsTheOccurrenceThatWasConfirmed() {
        val other = trip.days.last()
        val moved = journal.save(trip.moveStop(stop.id, other.id))
        assertSame(moved, moved.removeStop(day.id, stop))
        val reached = journal.record(visit)
        assertSame(reached, reached.removeStop(day.id, stop))
        for (status in StopStatus.entries) {
            val only = stop.copy(status = status)
            val current = journal.editDay(day.id) { it.copy(stops = listOf(only)) }
            val empty = current.removeStop(day.id, only)
            assertEquals(day.copy(stops = emptyList()), empty.day(day.id))
            assertEquals(journal.visits, empty.visits)
            assertSame(empty, empty.removeStop(day.id, only))
            val readded = empty.editDay(day.id) { it.add(listOf(site)) }
            assertSame(readded, readded.removeStop(day.id, only))
        }
    }

    @Test fun twoFifteenMinuteStopsAndNineteenMinutesOnFootTakeFortyNineMinutes() {
        val other = site.copy(point = site.point.copy(id = "811::other", name = "第二站"))
        val base = day.copy(stops = listOf(DayStop(site), DayStop(other)), station = null, returnBy = null)
        val draft = base.draft("测试")
        val legs = listOf(site, other).map {
            TourLeg(point, it.point.coordinate, TravelMode.WALK, emptyList(), emptyList(), 650.0, 570.0, "TEST", destinationPointId = it.id)
        }
        val plan = TourPlan("route", work, draft.selectedPoints, draft.selectedPoints, legs, TravelMode.WALK,
            RouteObjective.FASTEST, EndPolicy.OPEN, 1140.0, emptyList(), schedule = draft.schedule, initialStart = base.start!!.point.coordinate)
        assertEquals(49 * 60L, plan.estimateDay(Instant.EPOCH).seconds)
        val schedule = requireNotNull(draft.schedule)
        assertEquals(schedule.start, plan.estimateDay(Instant.EPOCH).begins)
        val lateStart = schedule.time("09:50")
        val delayed = plan.copy(schedule = schedule.copy(returnBy = "10:30")).estimateDay(lateStart)
        assertEquals(schedule.time("10:39"), delayed.finish)
        assertEquals(-9 * 60L, delayed.marginSeconds)
        assertFalse(base.differsFrom(plan))
        val done = base.stops.first().copy(status = StopStatus.REACHED)
        val latest = base.copy(stops = listOf(done, base.stops.last()))
        assertTrue(latest.differsFrom(plan))
        val next = latest.continuation(Instant.parse("2026-12-29T02:01:00Z"))
        assertNull(next.start)
        assertEquals(listOf(other.id), next.draft("续走").selectedPoints.map { it.id })
        val reduced = next.draft("续走")
        val current = plan.copy(selectedPoints = reduced.selectedPoints, orderedPoints = reduced.selectedPoints,
            schedule = reduced.schedule, legs = listOf(legs.last()))
        assertFalse(latest.differsFrom(current))
        assertFalse(latest.differsFrom(plan, setOf(site.id)))
        val remaining = plan.copy(orderedPoints = listOf(other.point), legs = listOf(legs.last()), initialStart = point)
        val restoredPlan = remaining.forRepeat(linkedSetOf(base.start.id, site.id))
        assertEquals(draft.selectedPoints.map { it.id }, restoredPlan.orderedPoints.map { it.id })
        val fresh = restoredPlan.repeatDay(listOf(base.start, site, other), "2030-01-01", "09:00")
        assertEquals(base.start, fresh.start)
        assertEquals(listOf(site.id, other.id), fresh.next.map { it.scene.id })
        val repeat = plan.repeatDay(listOf(base.start, site, other), "2030-01-01", "09:00")
        assertNotEquals(latest.id, repeat.id)
        assertEquals(2, repeat.next.size)
        assertTrue(repeat.next.none { new -> new.id in latest.stops.map { it.id } })
        assertEquals(1, latest.finished)
    }

    @Test fun repeatingSavedVenueTimeCanBeSplitEvenIfTheFirstJournalHasGone() {
        val first = site.copy(point = site.point.copy(name = "Example Hall"), detailsLoaded = true)
        val other = first.copy(point = first.point.copy(id = "811::other"))
        val original = day.copy(stops = listOf(DayStop(first, 10), DayStop(other, 25)), shareVenueTime = true)
        val draft = original.draft("test")
        val schedule = Json.decodeFromString<DaySchedule>(Json.encodeToString(requireNotNull(draft.schedule)))
        val plan = TourPlan("saved", work, draft.selectedPoints, draft.selectedPoints, emptyList(), TravelMode.WALK,
            RouteObjective.FASTEST, EndPolicy.FIXED, 0.0, emptyList(), schedule = schedule, initialStart = original.start!!.point.coordinate)
        val repeat = plan.repeatDay(original.allSites, "2030-01-01", "09:00")
        assertEquals(listOf(25, 0), repeat.timedStops().map { it.minutes })
        assertEquals(listOf(10, 25), repeat.copy(shareVenueTime = false).timedStops().map { it.minutes })
        assertTrue(repeat.next.none { new -> original.next.any { it.id == new.id } })
        assertFalse(original.differsFrom(plan))
    }

    @Test fun resumingAfterTheDeadlineDoesNotQuietlyGainAnotherDay() {
        val latest = day.copy(stops = listOf(stop.copy(status = StopStatus.REACHED), DayStop(hotel)))
        val late = Instant.parse("2026-12-29T09:31:00Z")
        assertTrue(latest.returnElapsed(late))
        assertEquals(latest, latest.continuation(late))
        val overnight = latest.copy(startsAt = "23:10", returnBy = "00:30")
        val midnight = Instant.parse("2026-12-29T15:01:00Z")
        assertFalse(overnight.returnElapsed(midnight))
        val resumed = overnight.continuation(midnight)
        assertEquals("2026-12-30", resumed.date)
        assertEquals("00:01", resumed.startsAt)
        assertEquals(overnight.draft("a").schedule!!.deadline, resumed.draft("b").schedule!!.deadline)
        assertTrue(overnight.returnElapsed(midnight.plusSeconds(1800)))
    }

    @Test fun aManualOriginSurvivesDraftRoundTripWithoutReplacingTheFirstVisit() {
        val input = day.copy(start = null).draft("手动出发")
        val draft = input.copy(manualOrigin = site.point, useCurrentLocation = false)
        draft.validate()
        val restored = Json.decodeFromString<PlannerDraft>(Json.encodeToString(draft)).toUiState(null)
        assertFalse(restored.startsHere)
        assertNull(restored.startPoint)
        assertEquals(site.point.coordinate, restored.manualOrigin!!.coordinate)
        assertEquals(draft.selectedPoints.size, restored.transitSegmentCount())
        assertEquals(draft.selectedPoints, restored.selectedPoints)
    }

    @Test fun sixPhotoStopsCountExactlyOnce() {
        val stops = (1..6).map { i -> DayStop(site.copy(point = site.point.copy(id = "811::$i"))) }
        val draft = day.copy(stops = stops).draft("桑名")
        val rules = draft.schedule!!
        val points = draft.selectedPoints.drop(1)
        val legs = points.mapIndexed { index, p ->
            TourLeg(point, p.coordinate, TravelMode.WALK, emptyList(), emptyList(), 10.0,
                if (index < 6) 800.0 else 0.0, "TEST", destinationPointId = p.id)
        }
        val plan = TourPlan("one", work, points, points, legs, TravelMode.WALK, RouteObjective.FASTEST,
            EndPolicy.FIXED, 4800.0, emptyList(), schedule = rules)
        val estimate = plan.estimateDay(Instant.EPOCH)
        assertEquals(170 * 60L, estimate.seconds)
        assertEquals(90 * 60L, estimate.stays)
        assertEquals(0L, estimate.waits)
        assertEquals(400 * 60L, estimate.marginSeconds)
        assertEquals(rules, StoredTourV2.from(plan, null).toUnresolvedPlan().schedule)
        val old = StoredTourV2.from(plan.copy(schedule = null), null)
        assertNull(Json.decodeFromString<StoredTourV2>(Json.encodeToString(old)).schedule)
    }
}
