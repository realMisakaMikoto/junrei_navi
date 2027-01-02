package cn.anitabi.navigator.ui.discovery.map

import org.junit.Assert.*
import org.junit.Test

class DiscoveryClustersTest {
    @Test fun countsStayOnScreenAndClearTheCreditStripAndPhoto() {
        val free = ScreenRect(0f, 30f, 320f, 460f)
        val controls = listOf(ScreenRect(8f, 400f, 188f, 430f), ScreenRect(200f, 200f, 260f, 240f))
        fun at(x: Float, y: Float) = badgeCenter(ScreenPoint(x, y), 12f, free, controls)
        assertEquals(ScreenPoint(12f, 42f), at(0f, 30f))
        assertEquals(ScreenPoint(308f, 448f), at(318f, 459f))
        assertEquals(ScreenPoint(150f, 388f), at(150f, 399f))
        assertEquals(ScreenPoint(230f, 252f), at(230f, 248f))
        assertNull(at(80f, 410f))
        assertNull(at(120f, 461f))
    }

    @Test fun isolatedOutlierDoesNotPullAWholeCityOutToSea() {
        val dots = listOf(DiscoveryVisibleDot("island", 2, ScreenPoint(95f, 145f))) +
            List(400) { DiscoveryVisibleDot("$it", 1, ScreenPoint(100f, 100f)) }
        val group = groupDiscoveryDots(dots, 1f, 5f, null, emptySet()).single()
        assertEquals(100f, group.anchor.screen.y, 0f)
        assertEquals(401, group.ids.distinct().size)
        assertTrue(groupDiscoveryDots(dots, 1f, 15f, null, emptySet()).all { it.street })
        assertTrue(groupDiscoveryDots(dots, 1f, 18f, null, emptySet()).isEmpty())
    }

    @Test fun screenGroupingRetainsEveryIdAndGivesTheFocusedShotPriority() {
        val dots = List(5400) {
            DiscoveryVisibleDot("$it", 1, ScreenPoint((it % 60 * 16).toFloat(), (it / 60 * 16).toFloat()))
        }
        val groups = groupDiscoveryDots(dots, 2f, 10f, "15", setOf("14"))
        assertTrue(groups.size < 300)
        assertEquals("15", groups.first().anchor.id)
        val all = groups.flatMap { it.ids }
        assertEquals(dots.size, all.size)
        assertEquals(dots.size, all.toSet().size)
        for ((i, group) in groups.withIndex()) {
            assertTrue(groups.drop(i + 1).all { it.distance(group.anchor.screen) >= 88f })
        }
    }
}
