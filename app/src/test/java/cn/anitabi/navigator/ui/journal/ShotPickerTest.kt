package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.discovery.DiscoverySearchIndex
import java.io.File
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class ShotPickerTest {
    private val here = GeoPoint(35.0, 140.0)
    private val work = Anime(7, "東京", "东京")
    private fun frame(id: Int, at: GeoPoint = here) = Scene(
        PilgrimagePoint("7::$id", "东京站", at), work, episode = "1", timecodeSeconds = 60.0 + id,
    )
    private val day = JournalDay("2027-01-01", zone = "Asia/Tokyo")
    private val now = Instant.parse("2026-12-31T15:30:00Z")

    @Test fun respectsDestinationDateAndPrioritisesNextStopWithoutMergingRepeatVisits() {
        val first = day.copy(stops = listOf(DayStop(frame(0), status = StopStatus.REACHED),
            DayStop(frame(1), status = StopStatus.SKIPPED), DayStop(frame(4))))
        val second = day.copy(id = newId(), startsAt = "11:00").add(listOf(frame(4)))
        val later = day.copy(id = newId(), zone = "America/New_York").add(listOf(frame(3)))
        val journal = Journal(journeys = listOf(Journey("早", listOf(first)), Journey("午", listOf(second)), Journey("晚", listOf(later))))
        val days = journal.today(now)
        val rows = scheduledShots(days)
        assertEquals(ShotSource.TODAY, shotSource(days, null))
        assertEquals("下一站", rows.first().status)
        assertEquals(frame(4), rows.first().scene)
        assertEquals(listOf(first.id, second.id), rows.filter { it.scene.id == "7::4" }.map { it.dayId })
        assertEquals(4, rows.size)
        assertEquals(listOf(first.id, second.id), searchShots("01:04", rows, listOf(frame(4)), null, null).map { it.dayId })
    }

    @Test fun emptyDaysFallBackToNearbyOrToFavoritesWithoutAFreshFix() {
        val empty = Journal(journeys = listOf(Journey("无机位", listOf(day)))).today(now)
        assertEquals(ShotSource.NEARBY, shotSource(empty, here))
        assertEquals(ShotSource.FAVORITES, shotSource(empty, null))
        assertEquals(ShotSource.FAVORITES, shotSource(emptyList(), null))
    }

    @Test fun nearbyPromotesOnlyLocalFavoritesThenOrdersByDistanceAndKeepsDistinctShotIds() {
        val close = frame(0)
        val second = frame(1, GeoPoint(35.01, 140.0))
        val saved = frame(4, GeoPoint(35.02, 140.0))
        val far = frame(2, GeoPoint(37.0, 140.0))
        val rows = nearbyChoices(sequenceOf(far, second, close, saved, close), here, setOf(saved.id, far.id))
        assertEquals(listOf(saved, close, second), rows.map { it.scene })
        assertTrue(rows.all { it.meters != null && it.dayId == null })
    }

    @Test fun searchWorksWithoutFavoritesOrLocationAndMatchesOfflineFramesByTime() {
        val point = DiscoveryPoint(work.subjectId, "1", here, name = "東京駅", detailsVersion = "1", timecodeSeconds = 61.0)
        val snapshot = DiscoverySnapshot("1", 0, 1, listOf(DiscoverySubject(work)), listOf(point))
        val index = DiscoverySearchIndex(snapshot)
        for (term in listOf("東京站", "东京", "01:01")) {
            assertEquals(point.id, searchShots(term, emptyList(), emptyList(), snapshot, index).single().scene.id)
        }
        val offline = listOf(frame(0), frame(1), frame(4))
        assertEquals(frame(4), searchShots("01:04", emptyList(), offline, null, null).single().scene)
        assertEquals(3, searchShots("东京站", emptyList(), offline, null, null).size)
    }

    @Test fun discardingTheCameraCleansPrivateCopiesIncludingLateCallbacks() {
        val draft = CaptureDraft()
        val original = File.createTempFile("original", ".jpg")
        val pair = File.createTempFile("pair", ".jpg")
        val late = File.createTempFile("late", ".jpg")
        try {
            draft.replace(original)
            draft.compare(pair)
            draft.discard()
            draft.replace(late)
            assertNull(draft.original)
            assertNull(draft.comparison)
            assertFalse(original.exists() || pair.exists() || late.exists())
        } finally {
            listOf(original, pair, late).forEach { it.delete() }
        }
    }
}
