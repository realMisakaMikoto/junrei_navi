package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.discovery.namesakesAmong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Invented works and places only. */
class RowLinesTest {
    private val subjects = listOf(DiscoverySubject(Anime(1, "Harbour")), DiscoverySubject(Anime(2, "Lighthouse"))).associateBy { it.id }

    @Test fun aPlaceIsCalledAfterItsSceneWhateverTheEpisodeIsCalled() {
        fun lines(episode: String?, time: Double? = 492.0) = place(1, "a", episode, time).let { spotTiming(it) to sceneBadge(it) }
        assertEquals("第 3 话 · 08:12" to "EP03 08:12", lines("3"))
        assertEquals("第 0 话" to "EP00", lines("0", time = null))
        assertEquals("08:12" to "08:12", lines(" "))
        assertEquals(null to null, lines(null, time = null))
        // A recap between two episodes, and what is part of no episode at all.
        assertEquals("第 9.5 话 · 08:12" to "第 9.5 话 · 08:12", lines("9.5"))
        assertEquals("9.5话" to "9.5话", lines("9.5话", time = null))
        assertEquals("OP1 · 08:12" to "OP1 · 08:12", lines(" OP1 "))
        assertEquals("-1" to "-1", lines("-1", time = null))
    }

    @Test fun placesWithOneNameAreToldApartWhereverSeveralWorksAreListed() {
        val twins = listOf(place(1, "a", "3", 492.0), place(1, "b", "4", null), place(1, "c", null, null).copy(groupName = "Opening"))
        // Another work has a pier as well, and the bench has no namesake.
        val others = listOf(place(2, "a", "1", null), place(1, "d", "3", null).copy(name = "Bench"))
        val listed = twins + others
        val namesakes = namesakesAmong(listed)
        assertEquals(twins.map { it.id }.toSet(), namesakes)
        assertEquals(
            listOf("第 3 话 · 08:12 · Harbour", "第 4 话 · Harbour", "Opening · Harbour", "Lighthouse", "Harbour"),
            listed.map { placeLine(it, namesakes, subjects) },
        )
        assertNull("nothing is known about it", placeLine(place(5, "a", null, null), namesakes, subjects))
    }

    private fun place(subject: Long, id: String, episode: String?, time: Double?) =
        DiscoveryPoint(subject, id, GeoPoint(1.0, 2.0), name = "Pier", episode = episode, timecodeSeconds = time)
}
