package cn.anitabi.navigator.ui.settings

import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesValueTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val checkedAt = LocalDateTime.of(2026, 12, 22, 14, 5).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun currentPlacesSayWhenTheyWereLastChecked() {
        val state = DiscoveryState(snapshot(checkedAtMillis = checkedAt), initialized = true)

        assertEquals("已是最新 · 今天 14:05", value(state, LocalDateTime.of(2026, 12, 22, 23, 59)))
        assertEquals("已是最新 · 昨天 14:05", value(state, LocalDateTime.of(2026, 12, 23, 0, 1)))
        assertEquals("已是最新 · 12月22日 14:05", value(state, LocalDateTime.of(2026, 12, 25, 9, 0)))
        assertEquals("已是最新 · 2026年12月22日 14:05", value(state, LocalDateTime.of(2027, 1, 3, 9, 0)))
    }

    @Test
    fun everyFailureSaysWhatHappenedEvenWithPlacesToShow() {
        val places = snapshot(checkedAtMillis = checkedAt)
        val words = DiscoveryError.entries.associateWith { value(DiscoveryState(places, initialized = true, error = it)) }

        assertEquals("没连上，点按重试", words[DiscoveryError.NETWORK])
        assertEquals("没能存下来，请清理存储空间", words[DiscoveryError.CACHE])
        assertEquals("没能更新，点按重试", words[DiscoveryError.SERVICE])
        assertEquals("没更新完，点按继续", words[DiscoveryError.INCOMPLETE])
        assertTrue(words.values.none { it == null || "已是最新" in it })
    }

    @Test
    fun aFirstDownloadThatFailedSaysSo() {
        assertEquals("没连上，点按重试", value(DiscoveryState(initialized = true, error = DiscoveryError.NETWORK)))
    }

    @Test
    fun placesThatAreNotAllThereAreNotCalledCurrent() {
        val unfinished = snapshot(checkedAtMillis = checkedAt).copy(endVersionVerified = false)

        assertEquals("没更新完，点按继续", value(DiscoveryState(unfinished, initialized = true)))
    }

    @Test
    fun nothingIsClaimedBeforeTheStoredPlacesAreRead() {
        assertNull(value(DiscoveryState()))
    }

    private fun value(state: DiscoveryState, now: LocalDateTime = LocalDateTime.of(2026, 12, 22, 15, 0)): String? =
        placesValue(state, now.atZone(zone).toInstant().toEpochMilli(), zone)

    private fun snapshot(checkedAtMillis: Long) = DiscoverySnapshot(
        version = "1",
        modified = 1,
        pageSize = 1,
        subjects = emptyList(),
        points = emptyList(),
        checkedAtMillis = checkedAtMillis,
        endVersionVerified = true,
    )
}
