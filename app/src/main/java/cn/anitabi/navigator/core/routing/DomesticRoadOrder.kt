package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.data.network.ApiException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal data class OrderedRoad(
    val stops: List<PilgrimagePoint>,
    val coordinates: List<GeoPoint>,
    val route: RoadRoute,
)

/**
 * Compare at most two adjacent exchanges. A swap changes only the incoming, reverse and
 * outgoing directions, including the homeward direction on a loop. This cache is local to a
 * single plan and travel mode. The first complete route is outside the optional time budget.
 */
internal suspend fun OrderedRoad.improveDomesticOrder(
    objective: RouteObjective,
    fixedEnd: Boolean,
    directions: suspend (List<GeoPoint>) -> RoadRoute,
): OrderedRoad {
    val movable = stops.size - if (fixedEnd) 1 else 0
    if (movable < 2) return this
    val base = this
    val legs = coordinates.zipWithNext().zip(route.segments).toMap().toMutableMap()
    fun RoadRouteSegment.cost() = when (objective) {
        RouteObjective.FASTEST -> durationSeconds
        RouteObjective.SHORTEST -> distanceMeters
    }
    // Try the largest detours first. Break ties in itinerary order.
    val candidates = (0 until movable - 1).sortedByDescending { index ->
        (index..minOf(index + 2, route.segments.lastIndex)).sumOf { leg ->
            val direct = TourOptimizer.haversineMeters(coordinates[leg], coordinates[leg + 1])
            val actual = route.segments[leg]
            actual.cost() * (1.0 - direct / actual.distanceMeters.coerceAtLeast(1.0)).coerceAtLeast(0.0)
        }
    }.take(2)
    return try {
        withTimeoutOrNull(3_000L) {
            var best = base
            for (i in candidates) {
                val path = best.coordinates.toMutableList()
                java.util.Collections.swap(path, i + 1, i + 2)
                val changed = i..minOf(i + 2, best.route.segments.lastIndex)
                val segments = best.route.segments.toMutableList()
                for (leg in changed) {
                    currentCoroutineContext().ensureActive()
                    val key = path[leg] to path[leg + 1]
                    segments[leg] = legs.getOrPut(key) {
                        directions(listOf(key.first, key.second)).segments.single()
                    }
                }
                if (changed.sumOf { segments[it].cost() } < changed.sumOf { best.route.segments[it].cost() }) {
                    val order = best.stops.toMutableList()
                    java.util.Collections.swap(order, i, i + 1)
                    best = OrderedRoad(order, path, RoadRoute(segments))
                }
            }
            best
        } ?: base
    } catch (_: ApiException) {
        currentCoroutineContext().ensureActive()
        base
    } catch (_: NoRouteException) {
        base
    }
}
