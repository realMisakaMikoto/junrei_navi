package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.journal.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class JournalActionsTest {
    private val scene = Scene(PilgrimagePoint("52::1", "车站", GeoPoint(35.0, 140.0)), Anime(52, "駅", "车站"))
    private val other = Scene(scene.point.copy(id = "53::1"), Anime(53, "另一部作品"))
    private val first = JournalDay("2027-01-01", zone = "Asia/Tokyo")
    private val second = JournalDay("2027-01-02", zone = "Asia/Tokyo")

    @Test fun separatesOccurrencesAtTheSameCoordinateAndPreservesUnassignedPicks() {
        val page = Page.Day(first.id, listOf(scene, other, scene))
        assertEquals(listOf(scene, other), page.remaining)
        assertEquals(listOf(other), first.add(listOf(scene)).unassigned(page.remaining))
        page.chosenIds = setOf(scene.id)
        page.id = second.id
        assertEquals(setOf(scene.id), page.chosenIds)
        page.assigned(listOf(scene))
        assertTrue(page.chosenIds.isEmpty())
        assertEquals(listOf(other), page.remaining)
        assertEquals(listOf(scene, other), second.unassigned(listOf(scene, other, scene)))
        page.assigned(listOf(other))
        assertTrue(page.remaining.isEmpty())
        assertFalse(page.distributing)
    }

    @Test fun findsAllPlansByLocalDateNotLastModifiedOrPhoneDate() {
        val otherZone = first.copy(id = newId(), zone = "America/New_York")
        val third = first.copy(id = newId(), startsAt = "07:00")
        val book = Journal(journeys = listOf(Journey("A", listOf(first, second)), Journey("B", listOf(otherZone, third))))
        val moment = Instant.parse("2026-12-31T15:30:00Z")
        assertEquals(listOf(third.id, first.id), book.today(moment).map { it.day.id })
        assertEquals(listOf(2, 1), book.today(moment).map { it.number })
        assertEquals("车站", scene.workName)
    }

    @Test fun switchingToAnAdjacentFrameNeverBorrowsAVisitFromAnotherDay() {
        val alternate = scene.copy(point = scene.point.copy(id = "52::2"), timecodeSeconds = 61.0)
        val day = first.add(listOf(scene))
        val later = second.add(listOf(scene, alternate))
        val journal = Journal(journeys = listOf(Journey("同一地点", listOf(day, later))))
        assertEquals(day, journal.recordingDay(scene, day.id))
        assertEquals(later, journal.recordingDay(scene, later.id))
        assertNull(journal.recordingDay(scene, null))
        assertNull(journal.recordingDay(alternate, day.id))
        assertNull(journal.recordingDay(scene, "removed"))
        assertEquals(later, journal.recordingDay(alternate, later.id))
    }

    @Test fun onlyLastPersonalVisitDecidesWhetherAShotNeedsRetaking() {
        val retake = Visit(scene, Shooting.RETAKE, dateMillis = 100)
        val done = retake.copy(status = Shooting.SHOT, dateMillis = 200)
        assertEquals(setOf(scene.id), listOf(done.copy(shared = true), retake).retakeIds())
        assertTrue(listOf(retake, done).retakeIds().isEmpty())
    }

    @Test fun opensMapAtThisDayOrTheNearestScheduledDayWithoutBorrowingItsStops() {
        val last = first.copy(id = newId(), date = "2027-01-03").add(listOf(scene))
        val trip = Journey("Three days", listOf(first, second, last))
        assertEquals(scene.point.coordinate, trip.pickCenter(second))
        assertEquals(scene.point.coordinate, trip.pickCenter(last))
        assertTrue(second.stops.isEmpty())
        assertNull(Journey("Empty", listOf(first)).pickCenter(first))
    }

    @Test fun latePictureEnrichesOnlyTheSameShotAndKeepsTheSavedPosition() {
        val point = DiscoveryPoint(52, "1", GeoPoint(36.0, 141.0), nameCn = "车站南口",
            imageUrl = "https://example.org/scene.jpg", episode = "2", timecodeSeconds = 61.0, detailsVersion = "v2")
        val subject = DiscoverySubject(Anime(52, "駅", ""))
        val shown = scene.withDetails(point, subject)
        assertEquals("駅", shown.workName)
        assertEquals(scene.point.coordinate, shown.point.coordinate)
        assertEquals(point.imageUrl, shown.point.imageUrl)
        assertEquals(point.nameCn, shown.name)
        assertEquals("第 2 话  01:01", shown.badge)
        assertSame(other, other.withDetails(point, subject))
        assertSame(scene, scene.withDetails(point.copy(detailsVersion = null), subject))
    }
}
