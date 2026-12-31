package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.*
import org.junit.Test

class WalkingEvidenceTest {
    private val a = GeoPoint(31.22, 121.45)
    private val b = GeoPoint(31.22, 121.45021)
    private val c = GeoPoint(31.22009, 121.45021)
    private val d = GeoPoint(31.22009, 121.45042)

    @Test fun disjointWaysStaySeparateNoOppositeNodeAndNoBacktrackRemoval() {
        val first = WalkingEvidence(listOf(a, b), a, c, 22)
        val second = WalkingEvidence(listOf(c, d), b, d, 22)
        assertEquals(listOf(a, b, c), first.processed)
        assertEquals(listOf(b, c, d), second.processed)
        val strokes = listOf(first, second).mapNotNull { it.stroke() }
        assertEquals(listOf(WalkingStroke(listOf(a,b), false), WalkingStroke(listOf(c,d), false)), strokes)
        assertEquals(listOf(a,b,a), first.copy(waypoints = listOf(a,b,b,a)).stroke()?.points)
    }

    @Test fun sparseStepsAreNeverCertainCrossings() {
        val sparse = WalkingEvidence(listOf(b), b, c, 5)
        assertEquals(WalkingStroke(listOf(b,c), true), sparse.stroke())
        assertNull(sparse.copy(waypoints = emptyList()).stroke())
        assertNull(sparse.copy(exit = null).stroke())
    }
}
