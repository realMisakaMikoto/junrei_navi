package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.hypot

/** A dot near a tap, projected through the SDK so tilt and rotation are already accounted for. */
internal data class DiscoveryTapCandidate(
    val id: String,
    val screen: ScreenPoint,
    /** Draw order: higher is drawn later, so on top. */
    val rank: Int,
    val displayCoordinate: GeoPoint,
)

internal sealed interface DiscoveryTapResult {
    data class Point(val id: String) : DiscoveryTapResult
    /** Dots that cannot be told apart by zooming in any further. */
    data class Overlap(val ids: List<String>) : DiscoveryTapResult
    data object None : DiscoveryTapResult
}

/** A fingertip's reach: generous enough for a 5 dp dot, small enough to miss a neighbour. */
internal const val DISCOVERY_TAP_RADIUS_DP = 24f
/** At the closest zoom, dots this close are listed together instead of guessed between. */
internal const val DISCOVERY_TAP_OVERLAP_DP = 2f
internal const val DISCOVERY_TAP_CANDIDATE_LIMIT = 32
/** Tilt stretches the far side of the screen; search wider in world space, then measure on screen. */
private const val TILT_SEARCH_FACTOR = 2.0

/**
 * Snapshot indices within [radiusPx] of [tap] in world space, nearest first, at most [limit].
 * [worldPixels] is the current world width in screen pixels.
 */
internal fun discoveryTapCandidates(
    snapshot: DiscoveryDotSnapshot,
    tap: WorldPoint,
    radiusPx: Float,
    worldPixels: Double,
    limit: Int = DISCOVERY_TAP_CANDIDATE_LIMIT,
): List<Int> {
    if (worldPixels <= 0.0 || !worldPixels.isFinite()) return emptyList()
    val radius = radiusPx * TILT_SEARCH_FACTOR / worldPixels
    val found = ArrayList<Int>()
    val fromY = tap.y - radius
    val toY = tap.y + radius
    snapshot.query(maxOf(tap.x - radius, 0.0), minOf(tap.x + radius, 1.0), fromY, toY, found)
    if (tap.x - radius < 0.0) snapshot.query(tap.x - radius + 1.0, 1.0, fromY, toY, found)
    if (tap.x + radius > 1.0) snapshot.query(0.0, tap.x + radius - 1.0, fromY, toY, found)
    return found.distinct().sortedWith(compareBy<Int>(
        { snapshot.worldAt(it).wrappedDistanceSquared(tap) },
        { -snapshot.rankAt(it) },
    )).take(limit)
}

private fun WorldPoint.wrappedDistanceSquared(other: WorldPoint): Double {
    val dx = (x - other.x).let { if (it > .5) it - 1.0 else if (it < -.5) it + 1.0 else it }
    val dy = y - other.y
    return dx * dx + dy * dy
}

/**
 * The dot a tap at [tap] means. A dot under the finger wins by draw order, as the eye sees it;
 * otherwise the nearest dot within reach. Dots on the same spot, or within [overlapPx] of the
 * chosen one, come back together so none of them is out of reach.
 */
internal fun resolveDiscoveryTap(
    tap: ScreenPoint,
    candidates: List<DiscoveryTapCandidate>,
    dotRadiusPx: Float,
    touchRadiusPx: Float,
    overlapPx: Float,
): DiscoveryTapResult {
    fun distance(candidate: DiscoveryTapCandidate) =
        hypot(candidate.screen.x - tap.x, candidate.screen.y - tap.y)
    val reachable = candidates.filter { distance(it) <= touchRadiusPx }
    if (reachable.isEmpty()) return DiscoveryTapResult.None
    val chosen = reachable.filter { distance(it) <= dotRadiusPx }.maxByOrNull { it.rank }
        ?: reachable.minWith(compareBy<DiscoveryTapCandidate>({ distance(it) }, { -it.rank }))
    return placesAt(chosen, reachable, overlapPx)
}

/** What opening [chosen] means: the place itself, or a list when others among [near] lie on its spot. */
internal fun placesAt(chosen: DiscoveryTapCandidate, near: List<DiscoveryTapCandidate>, overlapPx: Float): DiscoveryTapResult {
    val others = near.filter {
        it.id != chosen.id && (it.displayCoordinate == chosen.displayCoordinate ||
            hypot(it.screen.x - chosen.screen.x, it.screen.y - chosen.screen.y) <= overlapPx)
    }
    if (others.isEmpty()) return DiscoveryTapResult.Point(chosen.id)
    return DiscoveryTapResult.Overlap((others + chosen).sortedByDescending { it.rank }.map { it.id })
}
