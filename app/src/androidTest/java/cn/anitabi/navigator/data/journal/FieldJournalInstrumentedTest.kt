package cn.anitabi.navigator.data.journal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.data.local.AnitabiDatabase
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.offline.*
import cn.anitabi.navigator.data.repository.TourRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Independent stores and synthetic pixels. Only the export test creates and removes its own media. */
@RunWith(AndroidJUnit4::class)
class FieldJournalInstrumentedTest {
    private val app = ApplicationProvider.getApplicationContext<AnitabiApplication>()
    private val root = Files.createTempDirectory(app.cacheDir.toPath(), "field-test-").toFile()
    private val work = Anime(91, "TEST_ONLY")
    private val coord = GeoPoint(35.05, 136.51)
    private val scene = Scene(PilgrimagePoint("91::steps", "阶梯", coord, "/images/points/test.jpg"), work, "桑名")
    private val lodging = personalPlace("私人起点", GeoPoint(35.11, 136.52))
    private val day = JournalDay("2026-12-28", listOf(DayStop(scene)), zone = "Asia/Tokyo", start = lodging)
    private val trip = Journey("测试巡礼", listOf(day)).addDay()
    private val source = JournalStore(File(root, "source"))
    private val db = Room.inMemoryDatabaseBuilder(app, AnitabiDatabase::class.java).build()
    private val tours = TourRepository(db.tourPlanDao(), ApiHttpClient.defaultJson)

    @After fun remove() {
        db.close()
        root.deleteRecursively()
    }

    private fun real(name: String, color: Int): File {
        val file = File(root, name)
        val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { savePixels(bitmap, it) }
        bitmap.recycle()
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "35/1,1/1,1/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "136/1,1/1,1/1")
            setAttribute(ExifInterface.TAG_MODEL, "TEST_ONLY_CAMERA")
            saveAttributes()
        }
        return file
    }

    private fun receive(bytes: ByteArray, kind: FileKind): Incoming {
        val folder = Files.createTempDirectory(root.toPath(), "in-").toFile()
        val decoded = readArchive(bytes.inputStream(), folder, kind) { inspectPhoto(it) }
        return Incoming(folder, decoded)
    }

    @Test fun chosenDocumentReceivesTheUnmodifiedPhotoWithoutGalleryAccess() = runBlocking {
        val directory = app.cacheDir.resolve("shared-journeys").also { it.mkdirs() }
        val document = File.createTempFile("export-test-", ".jpg", directory)
        val original = real("camera.jpg", Color.YELLOW)
        val visit = source.savePhoto(scene, null, original, null, "")
        try {
            val target = FileProvider.getUriForFile(app, "${app.packageName}.companion", document)
            assertEquals(target, source.exportPhoto(app, requireNotNull(visit.photo), target))
            assertArrayEquals(original.readBytes(), document.readBytes())
        } finally {
            document.delete()
        }
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun exportedOriginalAndComparisonAreCompleteVisibleAndIndependentOfTheJournal() = runBlocking {
        val visit = source.savePhoto(scene, null, real("camera.jpg", Color.GREEN), real("pair.jpg", Color.BLUE), "")
        val resolver = app.contentResolver
        for (file in visit.files) {
            val saved = source.media(file).readBytes()
            val uri = source.exportPhoto(app, file)
            try {
                resolver.query(uri, arrayOf(MediaStore.Images.Media.IS_PENDING, MediaStore.Images.Media.RELATIVE_PATH,
                    MediaStore.Images.Media.MIME_TYPE), null, null, null)!!.use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                    assertEquals("Pictures/巡礼手帳/", it.getString(1))
                    assertEquals(file.mime, it.getString(2))
                }
                assertArrayEquals(saved, resolver.openInputStream(uri)!!.use { it.readBytes() })
            } finally {
                resolver.delete(uri, null, null)
            }
            assertArrayEquals(saved, source.media(file).readBytes())
        }
        assertTrue(runCatching { source.exportPhoto(app, requireNotNull(visit.photo).copy(bytes = 1)) }.isFailure)
        assertEquals(visit, source.state.value.visits.single())
    }

    @Test fun directNavigationWithoutADayLinksTheArrivalAndRealPhotosButKeepsReturnVisits() = runBlocking {
        val plan = TourPlan("walk", work, listOf(scene.point), listOf(scene.point), emptyList(), TravelMode.WALK,
            RouteObjective.FASTEST, EndPolicy.OPEN, 0.0, emptyList())
        val before = NavigationProgress(plan.id)
        val after = before.copy(completedPointIds = setOf(scene.id))
        source.arrived(plan, before, after)
        val arrival = withTimeout(5000) { source.state.first { it.visits.isNotEmpty() }.visits.single() }
        val file = real("photo.jpg", Color.GREEN)
        val first = source.savePhoto(scene, null, file, null, "第一次", routeStop = "walk/${scene.id}")
        val next = source.savePhoto(scene, null, file, null, "折返", routeStop = "walk/${scene.id}", separate = true)
        val again = source.savePhoto(scene, null, file, null, "连拍", routeStop = "walk/${scene.id}")
        assertEquals(arrival.visitKey, first.visitKey)
        assertNotEquals(first.visitKey, next.visitKey)
        assertEquals(next.visitKey, again.visitKey)
        val reopened = JournalStore(File(root, "source"))
        withTimeout(5000) { reopened.ready.first { it } }
        assertEquals(listOf(2, 2), reopened.state.value.visits.groupBy { it.visitKey }.values.map { it.size })
    }

    @Test fun choicesProduceAnIndependentCompanionWithoutThePhotoOrItsLocation() = runBlocking {
        assertTrue(source.update { it.save(trip) })
        val original = real("camera.jpg", Color.GREEN)
        val paired = real("source-pair.jpg", Color.BLUE)
        val visit = source.savePhoto(scene, day.id, original, paired, "私人笔记")
        val updated = visit.copy(tip = "南侧入口施工", source = "现场")
        assertTrue(source.update { it.record(updated) })
        val journal = source.state.value
        val none = companion(journal.journeys.single(), journal)
        val data = ByteArrayOutputStream()
        writeCompanion(app, source, none, data)
        val clean = receive(data.toByteArray(), FileKind.COMPANION)
        assertTrue(clean.payload.files.isEmpty() && clean.payload.journal.visits.isEmpty())
        assertNull(clean.payload.journal.day(day.id)?.start)
        clean.discard()
        val copy = companion(journal.journeys.single(), journal,
            setOf(Item(visit.id, Attachment.PAIR), Item(visit.id, Attachment.TIP)))
        val out = ByteArrayOutputStream()
        writeCompanion(app, source, copy, out)
        val incoming = receive(out.toByteArray(), FileKind.COMPANION)
        assertEquals(0, incoming.payload.photos)
        assertEquals(1, incoming.payload.comparisons)
        assertEquals(1, incoming.payload.tips)
        assertEquals(0, incoming.payload.notes)
        val recipient = JournalStore(File(root, "recipient"))
        assertTrue(recipient.update { it.save(trip) })
        incoming.applyTo(recipient, tours)
        val got = recipient.state.value
        val shared = got.visits.single()
        assertTrue(shared.shared)
        assertEquals("南侧入口施工", shared.tip)
        assertEquals("现场", shared.source)
        assertTrue(shared.note.isEmpty())
        assertNull(shared.photo)
        val picture = recipient.media(requireNotNull(shared.comparison))
        assertNotNull(BitmapFactory.decodeFile(picture.path))
        val exif = ExifInterface(picture)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_MODEL))
        assertNotNull(ExifInterface(paired).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals(2, got.journeys.size)
        assertEquals(trip, got.journeys.first())
        assertNotEquals(trip.id, got.journeys.last().id)
        assertEquals(StopStatus.PLANNED, got.journeys.last().days.first().stops.single().status)
        assertTrue(got.footprints().isEmpty())
        assertTrue(companion(trip, journal).files.isEmpty())
    }

    @Test fun fullBackupRestoresBothOriginalsComparisonsAndRouteWithoutOldMedia() = runBlocking {
        assertTrue(source.update { it.save(trip).favorite(scene, true) })
        val one = real("first.jpg", Color.RED)
        val two = real("second.jpg", Color.YELLOW)
        val pixels = BitmapFactory.decodeFile(one.path)
        val contrast = BitmapFactory.decodeFile(two.path)
        val pair = File(root, "panel.jpg")
        comparison(pixels, contrast, "阶梯 · 03", pair)
        pixels.recycle()
        contrast.recycle()
        val first = source.savePhoto(scene, day.id, one, pair, "第一天")
        val second = source.savePhoto(scene, day.id, two, pair, "第二天")
        assertTrue(source.update { it.record(second.copy(dateMillis = first.dateMillis + 86_400_000L, status = Shooting.RETAKE)) })
        val snapshot = real("travel.jpg", Color.MAGENTA)
        val travelBytes = snapshot.readBytes()
        val travel = source.saveNote(JournalNote("旅途随拍"), snapshot)
        source.saveNote(JournalNote("独立文字"))
        snapshot.delete()
        val input = source.state.value
        val plan = day.draft(trip.title)
        val record = StoredTourV2(
            id = "existing", displayAnime = work, selectedAnimes = plan.selectedAnimes,
            selectedPoints = plan.selectedPoints, manualOrderPointIds = plan.manualOrderPointIds,
            startPointId = lodging.id, start = lodging.point.coordinate, mode = TravelMode.WALK,
            objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN, schedule = plan.schedule,
            navigationState = NavigationState.NAVIGATING,
        )
        val sourceBackup = Transfer(FileKind.BACKUP, input, listOf(RouteCopy(record, first.dateMillis)), plan)
        val output = ByteArrayOutputStream()
        sourceBackup.writeArchive(output, source::media)
        val expected = input.visits.associate { it.note to source.media(requireNotNull(it.photo)).readBytes() }
        val pairBytes = pair.readBytes()
        listOf(one, two, pair).forEach { it.delete() }
        File(root, "source").deleteRecursively()
        val remote = File(root, "restored")
        val recipient = JournalStore(remote)
        tours.save(record.toUnresolvedPlan(), record.toNavigationProgress())
        val incoming = receive(output.toByteArray(), FileKind.BACKUP)
        incoming.applyTo(recipient, tours)
        val fresh = JournalStore(remote)
        withTimeout(5_000) { fresh.ready.first { it } }
        val received = fresh.state.value
        assertEquals(2, received.notes.size)
        val restored = received.notes.single { it.photo != null }
        assertEquals(travel.note, restored.note)
        assertNotEquals(travel.id, restored.id)
        assertNotEquals(travel.photo, restored.photo)
        assertArrayEquals(travelBytes, fresh.media(requireNotNull(restored.photo)).readBytes())
        assertEquals("独立文字", received.notes.single { it.photo == null }.note)
        assertEquals(setOf(scene.id), received.visits.collectedIds())
        assertEquals(setOf(scene.id), received.visits.pendingRetakeIds())
        assertEquals(2, received.visits.size)
        assertEquals(2, received.visits.map { it.date }.distinct().size)
        assertEquals(Shooting.RETAKE, received.visits.first().status)
        assertTrue(received.favorites.single().wish)
        val newDay = received.journeys.single().days.first()
        assertNotEquals(day.id, newDay.id)
        assertEquals(newDay.id, received.recoveredDrafts.single().schedule?.dayId)
        for (visit in received.visits) {
            assertEquals(newDay.id, visit.dayId)
            assertEquals(newDay.stops.single().id, visit.stopId)
            val image = fresh.media(requireNotNull(visit.photo))
            assertArrayEquals(expected.getValue(visit.note), image.readBytes())
            assertNotNull(ExifInterface(image).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
            val panel = fresh.media(requireNotNull(visit.comparison))
            assertArrayEquals(pairBytes, panel.readBytes())
            assertEquals(1440, BitmapFactory.decodeFile(panel.path).width)
        }
        assertNotNull(tours.get("existing"))
        val copy = tours.getSavedTrips().records.single { it.tour.plan.id != "existing" }.tour.storedTour
        assertTrue(copy.isPaused)
        assertEquals(newDay.id, copy.schedule?.dayId)
        assertEquals(newDay.stops.single().id, copy.schedule?.rules?.get(scene.id)?.visitId)
    }

    @Test fun attachingAnExistingTravelPhotoKeepsOneCopyAndDoesNotVisitUnchosenDays() = runBlocking {
        assertTrue(source.update { it.save(trip) })
        val file = real("travel.jpg", Color.WHITE)
        val bytes = file.readBytes()
        val entry = source.saveNote(JournalNote(), file)
        val original = requireNotNull(entry.photo)
        file.delete()
        source.saveNote(entry.copy(note = "补写手记"))
        assertEquals(0, source.state.value.day(day.id)?.finished)
        assertTrue(source.state.value.visits.isEmpty())
        val linked = source.saveVisit(Visit(scene, Shooting.VISITED, note = "补写手记", id = entry.id))
        assertEquals(Shooting.SHOT, linked.status)
        assertEquals(original, linked.photo)
        assertEquals(0, source.state.value.day(day.id)?.finished)
        assertTrue(source.state.value.notes.isEmpty())
        assertEquals(1, source.state.value.recordCount)
        assertEquals(1, source.media(original).parentFile!!.listFiles()!!.size)
        assertArrayEquals(bytes, source.media(original).readBytes())
        val photo = real("another.jpg", Color.BLACK)
        source.saveVisit(Visit(scene, Shooting.RETAKE), photo)
        assertEquals(setOf(scene.id), source.state.value.visits.collectedIds())
        assertEquals(setOf(scene.id), source.state.value.visits.pendingRetakeIds())
        source.savePhoto(scene, null, photo, null, "")
        assertTrue(source.state.value.visits.pendingRetakeIds().isEmpty())
        assertEquals(setOf(scene.id), source.state.value.visits.collectedIds())
    }

    @Test fun failedPhotoSavesLeaveNeitherEmptyEntriesNorOrphanedOriginals() = runBlocking {
        val file = real("keep.jpg", Color.RED)
        val saved = source.saveNote(JournalNote("这张要保留"), file)
        val original = source.media(requireNotNull(saved.photo))
        val broken = File(root, "unreadable.jpg").apply { writeText("not a picture") }
        assertTrue(runCatching { source.savePhoto(scene, null, file, broken, "") }.isFailure)
        assertTrue(runCatching { source.saveNote(JournalNote()) }.isFailure)
        assertTrue(runCatching { source.saveNote(saved, file) }.isFailure)
        assertEquals(listOf(original), original.parentFile!!.listFiles()!!.toList())
        assertArrayEquals(file.readBytes(), original.readBytes())
        assertEquals(listOf(saved), source.state.value.notes)
        assertTrue(source.state.value.visits.isEmpty())
    }

    @Test fun interruptedImportRemovesOnlyItsOwnFilesAndLeavesExistingNotesInPlace() = runBlocking {
        val old = source.saveNote(JournalNote("原有手记"), real("before.jpg", Color.GREEN))
        val existingFile = source.media(requireNotNull(old.photo))
        val before = existingFile.readBytes()
        val donor = JournalStore(File(root, "other"))
        donor.saveNote(JournalNote("旅途随拍"), real("travel.jpg", Color.BLUE))
        donor.savePhoto(scene, null, real("shot.jpg", Color.RED), null, "实拍")
        val payload = Transfer(FileKind.BACKUP, donor.state.value)
        val archive = ByteArrayOutputStream()
        payload.writeArchive(archive, donor::media)
        val staging = File(root, "staging").apply { mkdir() }
        val decoded = readArchive(archive.toByteArray().inputStream(), staging, FileKind.BACKUP) { inspectPhoto(it) }
        // Simulate the OS reclaiming a staged file after the preview but before the second move.
        assertTrue(File(staging, decoded.files.last().name).delete())
        assertTrue(runCatching { Incoming(staging, decoded).applyTo(source, tours) }.isFailure)
        assertFalse(staging.exists())
        assertEquals(listOf(existingFile), existingFile.parentFile!!.listFiles()!!.toList())
        assertArrayEquals(before, existingFile.readBytes())
        assertEquals(listOf(old), source.state.value.notes)
        assertTrue(source.state.value.visits.isEmpty())
    }

    @Test fun removingTwoOverlappingAreasCountsSharedFilesAndNeverDeletesAPersonalPhoto() = runBlocking {
        val file = real("outside.jpg", Color.BLUE)
        val saved = source.savePhoto(scene, null, file, null, "留在本机")
        val travel = source.saveNote(JournalNote(), file)
        val dir = File(root, "areas")
        val small = OfflineBundle("同一个街区", MapArea(coord, 200), listOf(scene))
        val wide = OfflineBundle("周边", MapArea(coord, 2300), listOf(scene))
        for (bundle in listOf(small, wide)) {
            File(dir, "trips/${bundle.id}.json").replaceBytes(Json.encodeToString(bundle).encodeToByteArray())
            for (path in bundle.resources) File(dir, "streets/$path").replaceBytes(byteArrayOf(1))
        }
        val reference = File(dir, "references/" + fileKey(small.images.first()))
        reference.replaceBytes(file.readBytes())
        val library = OfflineLibrary(app, app.container.discoveryRepository, dir)
        assertTrue(withTimeout(5_000) { library.checks.first { it.size == 2 } }.all { it.prepared })
        library.remove(wide.id)
        withTimeout(5_000) { library.revision.first { it >= 1 } }
        assertTrue(reference.isFile)
        assertTrue(small.resources.all { library.maps.file(it).isFile })
        assertTrue((wide.resources - small.resources.toSet()).none { library.maps.file(it).isFile })
        library.remove(small.id)
        withTimeout(5_000) { library.revision.first { it >= 2 } }
        assertFalse(reference.exists())
        assertTrue(small.resources.none { library.maps.file(it).isFile })
        assertArrayEquals(file.readBytes(), source.media(requireNotNull(saved.photo)).readBytes())
        assertArrayEquals(file.readBytes(), source.media(requireNotNull(travel.photo)).readBytes())
    }
}
