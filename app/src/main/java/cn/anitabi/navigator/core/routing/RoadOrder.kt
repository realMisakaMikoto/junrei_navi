package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint

/**
 * Puts the stops of a road trip in order: all of them by straight lines, and then one window after
 * another by [costs], which tells what the ways between some locations cost. Every window may end
 * at any of its stops except the last one, which ends as the trip does.
 *
 * A loop ends at [returnTo], and nobody asks what the ways back there cost. As long as the ways out
 * from there are known, the ways back are taken to cost the same. Otherwise the stop stays last
 * that the straight lines come home from.
 */
internal suspend fun TourOptimizer.orderByRoad(
    start: GeoPoint,
    stops: List<PilgrimagePoint>,
    endPolicy: EndPolicy,
    fixedEndPointId: String?,
    returnTo: GeoPoint,
    costs: suspend (List<GeoPoint>) -> List<List<Double?>>,
): List<PilgrimagePoint> {
    val windows = approximateGlobalOrder(start, stops, endPolicy, fixedEndPointId, returnTo)
        .chunked(TourRequestBatcher.MAX_MATRIX_LOCATIONS - 1)
    var from = start
    return windows.flatMapIndexed { index, window ->
        val end = when {
            index < windows.lastIndex -> EndPolicy.OPEN
            endPolicy == EndPolicy.RETURN_TO_START && from != returnTo -> EndPolicy.FIXED
            else -> endPolicy
        }
        val movable = if (end == EndPolicy.OPEN) window.size else window.size - 1
        // One stop that may move leaves nothing to choose, and a loop through two is as long either
        // way round, so nothing is asked about them.
        val sorted = if (movable <= 1) window else {
            val known = costs(listOf(from) + window.map(PilgrimagePoint::coordinate))
            optimizeRoad(
                matrix = if (end == EndPolicy.RETURN_TO_START) known.withWaysBack() else known,
                endPolicy = end,
                fixedEndStopIndex = window.lastIndex.takeIf { end == EndPolicy.FIXED },
            ).map(window::get)
        }
        from = sorted.last().coordinate
        sorted
    }
}

/** The way back from each stop costs what the way to it does. */
private fun List<List<Double?>>.withWaysBack(): List<List<Double?>> =
    mapIndexed { stop, ways -> listOf(first()[stop]) + ways.drop(1) }
