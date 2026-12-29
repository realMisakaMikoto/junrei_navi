package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.*
import cn.anitabi.navigator.data.journal.*
import org.junit.Assert.*
import org.junit.Test

class FootprintsTest {
    private val location = GeoPoint(35.68, 139.76)
    private val points = (60..69).map { DiscoveryPoint(42, "$it", location, name = "东京站",
        timecodeSeconds = it.toDouble(), detailsVersion = "v1") }
    private val subject = DiscoverySubject(Anime(42, "作品"), pointIds = points.map { it.id })
    private val index = DiscoverySnapshot("v1", 100L, 20, listOf(subject), points,
        loadedPages = setOf(0), endVersionVerified = true)
    private val first = points.first().asScene(subject)
    private val second = points[1].asScene(subject)
    private val third = points[4].asScene(subject)
    private val photo = FrameFile("sample.jpg", 100)

    private fun Journal.work(snapshot: DiscoverySnapshot? = index) =
        visits.footprints(snapshot) { null }.works.single()

    @Test fun pendingAndLaterArrivalsKeepCollectionUntilANewFrameIsPhotographed() {
        val old = Journal().record(Visit(first, Shooting.SHOT, 1))
            .record(Visit(second, Shooting.SHOT, 2, photo = photo))
            .record(Visit(third, Shooting.VISITED, 3))
            .record(Visit(third, Shooting.SHOT, 4, photo = photo, shared = true))
            .record(Visit(personalPlace("旅馆", location), Shooting.SHOT, 5, photo = photo))
            .record(JournalNote(photo = photo))
        val marked = old.markRetake(first, true).record(Visit(first, Shooting.VISITED, 6, note = "晚霞"))
        val result = marked.work()
        assertEquals(2, result.collected)
        assertEquals(10, result.total)
        assertEquals(3, result.reached)
        assertEquals(1, result.pending)
        val retaken = marked.record(Visit(first, Shooting.SHOT, 7, photo = photo))
        assertEquals(2, retaken.work().collected)
        assertEquals(0, retaken.work().pending)
        assertEquals(3, retaken.record(Visit(third, Shooting.SHOT, 8, photo = photo)).work().collected)
    }

    @Test fun incompleteOrNeighbourhoodDataNeverReportsAWholeWorkTotal() {
        val book = Journal(visits = listOf(Visit(first, Shooting.SHOT)))
        val partial = index.copy(points = points.drop(1))
        val empty = index.copy(points = emptyList(), subjects = listOf(subject.copy(pointIds = emptyList())))
        val currentApiOnly = index.copy(currentSubjectIds = setOf(42L),
            points = points.map { it.copy(detailsVersion = "api:v1") })
        val bundle = index.copy(version = "offline-1", points = points.map { it.copy(detailsVersion = "offline-1") })
        for (snapshot in listOf(null, partial, empty, bundle, currentApiOnly, index.copy(endVersionVerified = false),
            index.copy(loadedPages = emptySet()))) {
            assertNull(book.work(snapshot).total)
            assertEquals(1, book.work(snapshot).collected)
        }
    }

    @Test fun verifiedFoldersAreRemovedAndOldRecordsOutsideTheIndexRemainReadable() {
        val duplicate = subject.copy(pointIds = subject.pointIds + first.id)
        val detail = DiscoverySubjectDetails(42, listOf(DiscoveryPointDetail("60", isFolder = true)), fromStaticPage = true)
        val filtered = DiscoveryParser.merge(index.copy(subjects = listOf(duplicate)), listOf(detail))
        val latest = Visit(first, Shooting.VISITED, 3, note = "改名了")
        val book = Journal(visits = listOf(Visit(first, Shooting.SHOT, 1, photo = photo),
            Visit(second, Shooting.SHOT, 2), latest))
        assertEquals(10, book.work(index.copy(subjects = listOf(duplicate))).total)
        val progress = book.work(filtered)
        assertEquals(9, progress.total)
        assertEquals(1, progress.collected)
        assertEquals(latest.id, progress.archived.single().id)
        assertEquals(photo, book.entries().photoAlbums().getValue(42L).single().photo)
    }

    @Test fun regionsUseCoordinatesOnlyAndVenueGroupingNeverMergesWorkProgress() {
        val legacy = first.copy(city = "旧的作品归档城市")
        val secondWork = second.copy(work = Anime(87, "同地作品"), point = second.point.copy(id = "87::61"))
        val records = listOf(Visit(legacy, Shooting.SHOT), Visit(second, Shooting.SHOT), Visit(secondWork, Shooting.SHOT),
            Visit(third, Shooting.BLOCKED))
        val unknown = records.footprints(index) { null }
        assertEquals(3, unknown.regions.getValue(null).size)
        assertEquals(3, unknown.venues.single().size)
        assertEquals(2, unknown.works.first { it.work == 42L }.collected)
        assertEquals(1, unknown.works.first { it.work == 87L }.collected)
        val known = records.footprints(index) { if (it == location) "千代田区" else null }
        assertEquals(setOf("千代田区"), known.regions.keys)
    }
}
