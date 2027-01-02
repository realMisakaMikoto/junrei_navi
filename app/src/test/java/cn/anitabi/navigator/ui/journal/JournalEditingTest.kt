package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.journal.Scene
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class JournalEditingTest {
    private val frame = Scene(PilgrimagePoint("1::x", "River", GeoPoint(35.0, 139.0)), Anime(1, "Story"), episode = "2")

    @Test fun familiarEpisodeNumbersMatchOnlyTheRequestedEpisode() {
        for (query in listOf("ep02", " EP02 ", "02", "2", "第 2 话")) {
            assertTrue(query, frame.matchesFavorite(query, null))
            assertTrue(query, frame.copy(episode = "EP02").matchesFavorite(query, null))
            assertFalse(query, frame.copy(episode = "12", timecodeSeconds = 2.0).matchesFavorite(query, null))
        }
        assertTrue(frame.copy(episode = null, work = Anime(1, "86")).matchesFavorite("86", null))
        assertTrue(frame.copy(episode = "1", point = frame.point.copy(name = "Gate 02")).matchesFavorite("02", null))
        assertTrue(frame.matchesFavorite("shiN", "Shinjuku"))
        assertTrue(frame.copy(episode = "SP").matchesFavorite("sp", null))
    }

    @Test fun estimatesShowTheDateWhenAnOutingSpillsPastTheNextDay() {
        fun end(minutes: Int) = outingEnd("2027-12-31", java.time.LocalTime.of(23, 55), "Asia/Tokyo", minutes)
        assertEquals("23:59", end(4))
        assertEquals("次日 00:00", end(5))
        assertEquals("次日 23:59", end(1444))
        assertEquals("2028-01-02 00:00", end(1445))
        assertEquals("03:30", outingEnd("2027-03-14", java.time.LocalTime.of(1, 30), "America/New_York", 60))
    }

    @Test fun aFirstShotNeverSaysZero() {
        assertEquals("0%", progressPercent(0, 114))
        assertEquals("不足 1%", progressPercent(1, 114))
        assertEquals("1%", progressPercent(1, 100))
        assertEquals("29%", progressPercent(29, 100))
        assertEquals("100%", progressPercent(114, 114))
    }

    @Test fun leaveOnlyInterruptsChangedEntries() {
        for (editor in listOf(Page.Note(), Page.Write(frame, null))) {
            assertFalse(editor.intercept(EditorExit.BACK))
            editor.changed = true
            assertTrue(editor.intercept(EditorExit.CLOSE))
            assertEquals(EditorExit.CLOSE, editor.exit)
            editor.exit = null
            editor.changed = false
            assertFalse(editor.intercept(EditorExit.CLOSE))
            editor.attachment.replace(File("pending-test-photo"))
            assertTrue(editor.intercept(EditorExit.BACK))
            assertEquals(EditorExit.BACK, editor.exit)
            assertNotNull(editor.attachment.file)
        }
        val note = Page.Note()
        note.site = frame
        assertTrue(note.intercept(EditorExit.BACK))
    }
}
