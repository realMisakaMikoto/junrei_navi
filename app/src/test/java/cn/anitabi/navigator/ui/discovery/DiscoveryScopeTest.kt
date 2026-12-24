package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.data.series.SeriesGroup
import cn.anitabi.navigator.data.series.SeriesResult
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Overlap
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Overview
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Point
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.RemoteWork
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Search
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Shown
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Subject
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryScopeTest {
    private val series = DiscoverySeries(1, SeriesResult.Found(SeriesGroup(listOf(1, 2), related = listOf(3))))

    private fun scope(
        vararg stack: DiscoveryPanel,
        pinned: List<Long> = emptyList(),
        series: DiscoverySeries? = null,
        known: Set<Long> = (1L..9L).toSet(),
        overlap: List<String> = emptyList(),
    ) = discoveryScope(listOf(Overview) + stack, pinned, series, known, overlap) { it.substringBefore("::").toLong() }

    @Test fun theWorkStaysOpenUnderWhatLiesOnTopOfIt() {
        assertEquals(1L, openWork(listOf(Overview, Subject(1))))
        assertEquals(1L, openWork(listOf(Overview, Subject(1), Point("1::a"))))
        assertEquals(1L, openWork(listOf(Overview, Subject(1), Overlap, Point("2::b"))))
        assertEquals(1L, openWork(listOf(Overview, Subject(1), Shown)))
        assertEquals(2L, openWork(listOf(Overview, Subject(1), Subject(2))))
    }

    @Test fun anyOtherCardClosesIt() {
        assertNull(openWork(listOf(Overview)))
        assertNull(openWork(listOf(Overview, Subject(1), Search)))
        assertNull(openWork(listOf(Overview, Subject(1), Trip, Point("1::a"))))
        assertNull(openWork(listOf(Overview, RemoteWork(1))))
    }

    @Test fun everyWorkIsShownUntilOneIsOpenOrPinned() {
        assertEquals(DiscoveryScope(), scope())
        // A place opened on the whole map leaves the whole map there.
        assertFalse(scope(Point("1::a")).isLimited)
        assertTrue(scope(Point("1::a")).shows(9))
    }

    @Test fun anOpenWorkBringsItsSeriesButNotTheRelatedWorks() {
        assertEquals(DiscoveryScope(openId = 1, shownIds = setOf(1)), scope(Subject(1)))
        assertEquals(setOf(1L, 2L), scope(Subject(1), series = series).shownIds)
        assertFalse(scope(Subject(1), series = series).shows(3))
    }

    @Test fun theSeriesOfAnotherWorkIsNotUsed() {
        assertEquals(setOf(4L), scope(Subject(4), series = series).shownIds)
        assertEquals(DiscoveryScope(), scope(series = series))
    }

    @Test fun pinnedWorksStayBesideTheOpenOne() {
        assertEquals(DiscoveryScope(null, setOf(5, 6), setOf(5, 6)), scope(pinned = listOf(5, 6)))
        assertEquals(DiscoveryScope(1, setOf(5, 1, 2), setOf(5)), scope(Subject(1), pinned = listOf(5), series = series))
    }

    @Test fun aPlaceOfAnotherWorkComesAlongWhileItIsOpen() {
        assertEquals(setOf(5L, 7L), scope(Trip, Point("7::a"), pinned = listOf(5)).shownIds)
        assertEquals(setOf(1L, 7L), scope(Subject(1), Point("7::a")).shownIds)
        assertEquals(setOf(5L), scope(Trip, pinned = listOf(5)).shownIds)
    }

    @Test fun thePlacesAtOneSpotStayOnTheMapWhileTheirListIsOpen() {
        val spot = listOf("7::a", "8::b")
        assertEquals(setOf(5L, 7L, 8L), scope(Trip, Overlap, pinned = listOf(5), overlap = spot).shownIds)
        assertEquals(setOf(1L, 7L, 8L), scope(Subject(1), Overlap, overlap = spot).shownIds)
        assertEquals("the spot was left", setOf(5L), scope(Trip, pinned = listOf(5), overlap = spot).shownIds)
        assertEquals("one of them is open", setOf(5L, 8L), scope(Overlap, Point("8::b"), pinned = listOf(5), overlap = spot).shownIds)
        assertFalse("nothing limits the map", scope(Overlap, overlap = spot).isLimited)
    }

    @Test fun worksWithoutPlacesNeverBlankTheMap() {
        assertFalse(scope(Subject(42)).isLimited)
        assertNull(scope(Subject(42)).openId)
        assertFalse(scope(pinned = listOf(42)).isLimited)
        assertEquals(setOf(1L), scope(Subject(1), pinned = listOf(42), series = series, known = setOf(1, 3)).shownIds)
    }

    @Test fun aSeriesIsHandedOnOnlyToItsMembers() {
        assertEquals(series.copy(subjectId = 2), series.handedTo(2))
        assertEquals(DiscoverySeries(3), series.handedTo(3))
        assertEquals(DiscoverySeries(3), null.handedTo(3))
        assertTrue(DiscoverySeries(1, SeriesResult.Failed).failed)
    }
}
