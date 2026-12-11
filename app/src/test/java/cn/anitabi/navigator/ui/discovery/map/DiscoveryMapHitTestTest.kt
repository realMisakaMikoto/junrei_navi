package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic fixtures only. */
class DiscoveryMapHitTestTest {
    private val tap = ScreenPoint(100f, 100f)

    private fun candidate(id: String, x: Float, y: Float, rank: Int, at: GeoPoint = GeoPoint(y / 10.0, x / 10.0)) =
        DiscoveryTapCandidate(id, ScreenPoint(x, y), rank, at)

    private fun resolve(vararg candidates: DiscoveryTapCandidate, overlapPx: Float = 0f) =
        resolveDiscoveryTap(tap, candidates.toList(), dotRadiusPx = 8f, touchRadiusPx = 48f, overlapPx = overlapPx)

    @Test fun theDotUnderTheFingerWinsByDrawOrderNotDistance() {
        val result = resolve(candidate("closer-below", 100f, 101f, rank = 1), candidate("on-top", 105f, 104f, rank = 9))
        assertEquals(DiscoveryTapResult.Point("on-top"), result)
    }

    @Test fun aNearMissPicksTheNearestDotWithinReach() {
        val result = resolve(candidate("far", 140f, 100f, rank = 9), candidate("near", 120f, 100f, rank = 1))
        assertEquals(DiscoveryTapResult.Point("near"), result)
    }

    @Test fun nothingWithinReachIsNoTap() {
        assertEquals(DiscoveryTapResult.None, resolve(candidate("away", 160f, 100f, rank = 1)))
        assertEquals(DiscoveryTapResult.None, resolve())
    }

    @Test fun dotsOnTheSameSpotComeBackTogetherTopFirst() {
        val spot = GeoPoint(35.0, 139.0)
        val result = resolve(candidate("a", 101f, 100f, 2, spot), candidate("b", 101f, 100f, 5, spot), candidate("other", 110f, 100f, 1))
        assertEquals(DiscoveryTapResult.Overlap(listOf("b", "a")), result)
    }

    @Test fun atTheClosestZoomNearlyTouchingDotsAreListedTogether() {
        val near = arrayOf(candidate("a", 100f, 100f, 1), candidate("b", 101.5f, 100f, 2))
        assertEquals(DiscoveryTapResult.Point("b"), resolve(*near))
        assertEquals(DiscoveryTapResult.Overlap(listOf("b", "a")), resolve(*near, overlapPx = 2f))
    }

    @Test fun candidatesAreNearestFirstAndCapped() {
        val inputs = List(100) { DiscoveryDotInput("p$it", 1, GeoPoint(35.0, 139.0 + it * .00001), it) }
        val snapshot = DiscoveryDotSnapshot.build(inputs)
        val worldPixels = 256.0 * 2.0 * Math.pow(2.0, 16.0)
        val found = discoveryTapCandidates(snapshot, GeoPoint(35.0, 139.0).toWorld(), 48f, worldPixels)
        assertEquals(DISCOVERY_TAP_CANDIDATE_LIMIT, found.size)
        assertEquals("p0", snapshot.ids[found.first()])
        assertTrue(discoveryTapCandidates(snapshot, GeoPoint(0.0, 0.0).toWorld(), 48f, worldPixels).isEmpty())
        assertTrue(discoveryTapCandidates(snapshot, GeoPoint(35.0, 139.0).toWorld(), 48f, 0.0).isEmpty())
    }

    @Test fun candidatesWrapAcrossTheAntimeridian() {
        val snapshot = DiscoveryDotSnapshot.build(listOf(DiscoveryDotInput("east", 1, GeoPoint(0.0, 179.9999), 1)))
        val found = discoveryTapCandidates(snapshot, GeoPoint(0.0, -179.9999).toWorld(), 48f, 256.0 * Math.pow(2.0, 14.0))
        assertEquals(listOf("east"), found.map { snapshot.ids[it] })
    }
}
