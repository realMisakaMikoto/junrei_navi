package cn.anitabi.navigator.data.journal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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

/** Independent stores, synthetic pixels and an in-memory database. No access to a user's album. */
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

    @Test fun removingTwoOverlappingAreasCountsSharedFilesAndNeverDeletesAPersonalPhoto() = runBlocking {
        val file = real("outside.jpg", Color.BLUE)
        val saved = source.savePhoto(scene, null, file, null, "留在本机")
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
    }
}
