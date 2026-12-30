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
    // A legacy encoder can omit default values. Keep timestamps independent of the clock during IO.
    private val visit = Visit(site, Shooting.SHOT, dateMillis = 1_798_500_000_000L, note = "私人随笔", tip = "南侧施工", source = "现场",
        photo = original, comparison = pair, dayId = day.id, stopId = stop.id)
    private val journal = Journal(listOf(Favorite(site, saved = 1_798_400_000_000L)), listOf(trip), listOf(visit))

    @Test fun draggingMovesOnlyPendingStopsAndCarriesTheirTimeAndOrderIntoTheRoute() {
        val reached = DayStop(personalPlace("早饭", point), status = StopStatus.REACHED)
        val skipped = DayStop(personalPlace("午饭", point), status = StopStatus.SKIPPED)
        val late = DayStop(personalPlace("展望台", point), minutes = 40)
        val next = day.stops.last()
        val original = day.copy(stops = listOf(stop, reached, next, skipped, late))
        val result = original.movePending(2, 0)
        assertEquals(original.copy(stops = listOf(late, reached, stop, skipped, next)), result)
        assertEquals(original, result.movePending(0, 2))
        assertSame(original, original.movePending(-1, 1))
        assertSame(original, original.movePending(0, 3))
        val draft = result.draft(trip.title)
        assertTrue(draft.manualOrderRequested)
        assertEquals(listOf(day.start!!.id, late.scene.id, site.id, hotel.id, station.id), draft.selectedPoints.map { it.id })
        assertEquals(result.timedRules()[site.id], draft.schedule!!.rules[site.id])
    }

    @Test fun removingASelectionPersistsOnlyOnThatDayAndLeavesVisitsPhotosAndDraftsAlone() = runBlocking {
        val skipped = DayStop(personalPlace("咖啡店", point), status = StopStatus.SKIPPED)
        val first = day.copy(stops = listOf(stop.copy(status = StopStatus.REACHED), skipped, day.stops.last()))
        val tomorrow = trip.days.last().add(listOf(site))
        val initial = journal.save(trip.copy(days = listOf(first, tomorrow), pending = listOf(station)))
        val folder = Files.createTempDirectory("day-stop-removal").toFile()
        try {
            val store = JournalStore(folder)
            assertTrue(store.update { initial })
            assertTrue(store.update { it.removeStops(first, setOf(stop.id, skipped.id)) })
            val reopened = JournalStore(folder)
            assertTrue(reopened.update { it })
            val expected = initial.editDay(first.id) { it.copy(stops = listOf(day.stops.last())) }
            assertEquals(expected, reopened.state.value)
            val remaining = requireNotNull(expected.day(first.id))
            assertEquals(listOf(day.start!!.id, hotel.id, station.id), remaining.draft(trip.title).selectedPoints.map { it.id })
            val empty = expected.removeStops(remaining, setOf(remaining.stops.single().id))
            assertEquals(remaining.copy(stops = emptyList()), empty.day(first.id))
            assertEquals(tomorrow, empty.day(tomorrow.id))
            assertEquals(listOf(visit), empty.visits)
            assertEquals(journal.favorites, empty.favorites)
        } finally { folder.deleteRecursively() }
        Unit
    }

    @Test fun aStaleDeletionNeverDropsPartOfTheBatchOrAReplacementAtTheSamePlace() {
        val ids = day.stops.mapTo(linkedSetOf()) { it.id }
        assertSame(journal, journal.removeStops(day, emptySet()))
        assertSame(journal, journal.removeStops(day, ids + "missing"))
        val changed = listOf(
            journal.record(visit),
            journal.editDay(day.id) { it.copy(date = "2040-06-01") },
            journal.editDay(day.id) { it.movePending(0, 1) },
            journal.editDay(day.id) { it.copy(stops = listOf(stop.copy(id = newId()), it.stops.last())) },
            journal.save(trip.moveStop(stop.id, trip.days.last().id)),
        )
        for (current in changed) assertSame(current, current.removeStops(day, ids))
    }

    @Test fun v1IndexAndArchiveKeepTheirHistoryWhenWritingTheFirstUnlinkedNote() = runBlocking {
        val older = journal.copy(
            favorites = listOf(Favorite(site, saved = 42)),
            visits = listOf(
                Visit(site, Shooting.VISITED, dateMillis = 300),
                Visit(site, Shooting.RETAKE, dateMillis = 200),
                visit.copy(dateMillis = 100),
            ),
            recoveredDrafts = listOf(day.draft("旧草稿")),
        )
        // v1 had neither standalone notes nor collection/retake overrides.
        val legacy = Json.encodeToString(older)
        assertFalse(listOf("\"notes\"", "wasShot", "retakeOverride", "retakeChangedAt").any { it in legacy })
        val directory = Files.createTempDirectory("journal-upgrade").toFile()
        try {
            val index = File(directory, "journal-v1.json").apply { writeText(legacy) }
            val store = JournalStore(directory)
            assertTrue(store.update { it })
            assertEquals(older, store.state.value)
            val text = JournalNote("雨停了", dateMillis = Instant.parse("2026-12-28T16:30:00Z").toEpochMilli(), zone = "Asia/Tokyo")
            assertEquals("2026-12-29", text.date.toString())
            store.saveNote(text)
            val reopened = JournalStore(directory)
            assertTrue(reopened.update { it })
            assertEquals(older.copy(notes = listOf(text)), reopened.state.value)
            assertEquals(legacy, index.readText())
            assertEquals(setOf(site.id), reopened.state.value.visits.collectedIds())
            assertEquals(setOf(site.id), reopened.state.value.visits.pendingRetakeIds())
            val archive = ByteArrayOutputStream()
            ZipOutputStream(archive).use { zip ->
                zip.putNextEntry(ZipEntry("journal.json"))
                zip.write("""{"kind":"BACKUP","journal":$legacy,"format":1}""".encodeToByteArray())
                for (file in listOf(original, pair)) {
                    zip.putNextEntry(ZipEntry("photos/" + file.name))
                    zip.write(ByteArray(file.bytes.toInt()) { 1 })
                }
            }
            val stage = File(directory, "restore").apply { mkdir() }
            val imported = readArchive(archive.toByteArray().inputStream(), stage, FileKind.BACKUP) {}
            assertEquals(older, imported.journal)
            assertEquals(listOf(original, pair), imported.files)
            assertEquals(listOf(text), reopened.state.value.plusCopy(imported.rekeyed()).notes)
        } finally { directory.deleteRecursively() }
        Unit
    }

    @Test fun failedNewIndexReadNeverOverwritesEitherGeneration() = runBlocking {
        val directory = Files.createTempDirectory("journal-retain").toFile()
        try {
            val legacy = Json.encodeToString(journal)
            val old = File(directory, "journal-v1.json").apply { writeText(legacy) }
            val recent = File(directory, "journal-v2.json").apply { writeText("{") }
            val store = JournalStore(directory)
            assertFalse(store.update { it.record(JournalNote("不能覆盖旧手帳")) })
            assertFalse(store.ready.value)
            assertEquals("{", recent.readText())
            assertEquals(legacy, old.readText())
            assertEquals(journal, Json.decodeFromString<Journal>(old.readText()))
        } finally { directory.deleteRecursively() }
        Unit
    }

    @Test fun shotAndRetakeSurviveEditsAndNewArrivalsUntilTheNextShot() {
        val angle = site.copy(point = site.point.copy(id = "811::hall-2"))
        val third = site.copy(point = site.point.copy(id = "811::hall-3"))
        val manual = Visit(site, Shooting.SHOT, dateMillis = 100)
        var book = Journal().record(manual).record(Visit(angle, Shooting.SHOT, 120))
            .record(Visit(hotel, Shooting.SHOT, 130, photo = original))
            .record(Visit(third, Shooting.SHOT, 140, photo = original, shared = true))
            .record(JournalNote(photo = pair))
        val done = setOf(site.id, angle.id)
        assertEquals(done, book.visits.collectedIds())
        book = book.record(manual.copy(status = Shooting.RETAKE))
            .record(manual.copy(status = Shooting.VISITED, note = "后来修改"))
            .record(Visit(site, Shooting.VISITED, 200))
            .record(Visit(site, Shooting.VISITED, 300, note = "只写文字"))
            .record(Visit(site, Shooting.SHOT, 400, shared = true))
        assertEquals(done, book.visits.collectedIds())
        assertEquals(setOf(site.id), book.visits.pendingRetakeIds())
        val count = book.recordCount
        book = book.markRetake(site, false)
        assertTrue(book.visits.pendingRetakeIds().isEmpty())
        book = book.markRetake(site, true)
        assertEquals(count, book.recordCount)
        assertEquals(setOf(site.id), book.visits.pendingRetakeIds())
        assertEquals(done, book.visits.collectedIds())
        val restored = Json.decodeFromString<Transfer>(Transfer(FileKind.BACKUP, book).manifest().decodeToString())
            .rekeyed().journal
        assertEquals(done, restored.visits.collectedIds())
        assertEquals(setOf(site.id), restored.visits.pendingRetakeIds())
        book = restored.record(Visit(site, Shooting.SHOT, 500, photo = original))
        assertTrue(book.visits.pendingRetakeIds().isEmpty())
        assertEquals(done, book.visits.collectedIds())
        assertEquals(done + third.id, book.record(Visit(third, Shooting.SHOT, 600)).visits.collectedIds())
    }

    @Test fun shootingTodayClearsRetakesEvenForFutureVisitsAndRestoredV1Records() {
        val today = Instant.parse("2026-12-29T03:00:00Z").toEpochMilli()
        val future = Visit(site, Shooting.RETAKE, today + 86_400_000L)
        val legacy = Journal(visits = listOf(future))
        val marked = Journal(visits = listOf(future.copy(status = Shooting.VISITED))).markRetake(site, true)
        for (book in listOf(legacy, marked)) {
            assertEquals(setOf(site.id), book.visits.pendingRetakeIds())
            val completed = book.record(Visit(site, Shooting.SHOT, today, photo = original))
            assertTrue(completed.visits.pendingRetakeIds().isEmpty())
            assertEquals(setOf(site.id), completed.visits.collectedIds())
            val restored = Json.decodeFromString<Transfer>(Transfer(FileKind.BACKUP, completed).manifest().decodeToString())
            assertTrue(Journal().plusCopy(restored.rekeyed()).visits.pendingRetakeIds().isEmpty())
        }
    }

    @Test fun movingTheVisitDateCannotReinstateACancelledRetakeOrAffectAnotherWork() {
        val later = Visit(site, Shooting.VISITED, 300)
        val old = Visit(site, Shooting.RETAKE, 200)
        val other = site.copy(work = Anime(999, "另一部作品"))
        val sameKey = Visit(other, Shooting.RETAKE, 400)
        val cancelled = Journal(visits = listOf(sameKey, later, old)).markRetake(site, false)
        val edited = cancelled.record(later.copy(dateMillis = 100, note = "更正日期"))
        assertTrue(edited.visits.filter { it.scene == site }.pendingRetakeIds().isEmpty())
        assertEquals(setOf(other.id), edited.visits.filter { it.scene == other }.pendingRetakeIds())
        val legacyShot = later.copy(status = Shooting.SHOT)
        val legacy = Journal(visits = listOf(legacyShot, old))
        assertTrue(legacy.record(legacyShot.copy(dateMillis = 100)).visits.pendingRetakeIds().isEmpty())
    }

    @Test fun standalonePhotosAndNotesArePrivateAndHaveDistinctValidatedIds() {
        val photo = FrameFile(newId() + ".jpg", 3)
        val note = JournalNote("不分享的手记", photo)
        val text = JournalNote("无照片")
        val book = journal.record(note).record(text)
        assertEquals(journal.journeys, book.journeys)
        assertEquals(journal.footprints(), book.footprints())
        val backup = Transfer(FileKind.BACKUP, book)
        backup.validate()
        assertEquals(2, backup.format)
        assertEquals(3, backup.notes)
        assertEquals(2, backup.photos)
        assertEquals(listOf(original, pair, photo), backup.files)
        val incoming = backup.rekeyed()
        val imported = incoming.journal.notes.single { it.note == note.note }
        assertNotEquals(note.id, imported.id)
        assertNotEquals(photo.name, imported.photo?.name)
        assertEquals(photo.bytes, imported.photo?.bytes)
        assertEquals(4, book.plusCopy(incoming).notes.size)
        val share = companion(trip, book, setOf(Item(note.id, Attachment.NOTE), Item(note.id, Attachment.PHOTO)))
        assertTrue(share.files.isEmpty() && share.journal.notes.isEmpty())
        assertFalse(note.note in share.manifest().decodeToString())
        assertTrue(runCatching { share.copy(journal = share.journal.copy(notes = listOf(note))).validate() }.isFailure)
        assertTrue(runCatching { backup.copy(format = 1).validate() }.isFailure)
        assertTrue(runCatching { backup.copy(format = 3).validate() }.isFailure)
        for (invalid in listOf(JournalNote(), text.copy(zone = "bad zone"), note.copy(id = visit.id),
                note.copy(photo = original.copy(bytes = 42)), note.copy(photo = photo.copy(name = "../bad.jpg")))) {
            assertTrue(runCatching { backup.copy(journal = book.copy(notes = listOf(invalid))).validate() }.isFailure)
        }
    }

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
        assertEquals(1, share.format)
        assertFalse(listOf("\"notes\"", "wasShot", "retakeOverride", "retakeChangedAt").any { it in text })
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
