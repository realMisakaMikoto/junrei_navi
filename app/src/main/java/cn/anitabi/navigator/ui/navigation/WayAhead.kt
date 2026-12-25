package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.LEG_BEHIND_STATES
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.navigation.routeLine
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.navigation.NavigationRuntimeState

/** How many points of a way are looked at together. */
private const val PIECE_POINTS = 64

/**
 * The way a trip still has before it, to tell how far a place lies from it. A work can have a
 * thousand places and a way ten thousand corners, so the way is cut into pieces and only those that
 * can hold the nearest point are looked at closely.
 */
internal class WayAhead(ways: List<List<GeoPoint>>) {
    // Each piece begins with the point the one before it ends with, so nothing is missing in between.
    private val pieces = ways.flatMap { it.windowed(PIECE_POINTS + 1, PIECE_POINTS, partialWindows = true) }.map(::Piece)

    /** How far [place] lies from the way, or null when there is no way. */
    fun metersTo(place: GeoPoint): Double? {
        val atLeast = DoubleArray(pieces.size) { pieces[it].atLeastMetersTo(place) }
        // The likeliest piece comes first: what it holds rules out nearly all of the others.
        val likeliest = pieces.indices.minByOrNull(atLeast::get) ?: return null
        return pieces.indices.fold(pieces[likeliest].metersTo(place)) { nearest, index ->
            if (index == likeliest || atLeast[index] >= nearest) nearest else minOf(nearest, pieces[index].metersTo(place))
        }
    }

    private class Piece(points: List<GeoPoint>) {
        private val line = RouteLine(points)
        private val middle = points[points.size / 2]
        private val reach = points.maxOf { TourOptimizer.haversineMeters(middle, it) }

        /** No part of this piece can be nearer than that. */
        fun atLeastMetersTo(place: GeoPoint): Double = TourOptimizer.haversineMeters(middle, place) - reach

        fun metersTo(place: GeoPoint): Double = line.locate(place)?.offsetMeters ?: Double.POSITIVE_INFINITY
    }
}

/** What is left of the leg under way, and every leg after it. */
internal fun wayAhead(plan: TourPlan, state: NavigationRuntimeState): WayAhead {
    val progress = state.progress
    val index = progress?.legIndex ?: 0
    val rest = plan.legs.getOrNull(index)?.let { leg ->
        if (progress?.state in LEG_BEHIND_STATES) listOf(leg.to) else leg.wayFrom(state.routePosition)
    }
    return WayAhead(listOfNotNull(rest) + plan.legs.drop(index + 1).flatMap { it.ways() })
}

/**
 * Nobody can get off between two stations, and a map app keeps its way to itself: of such a leg
 * only the ends count.
 */
private val TourLeg.hasKnownWay: Boolean get() = geometry.isNotEmpty() && !isRide()

private fun TourLeg.ways(): List<List<GeoPoint>> = if (hasKnownWay) listOf(geometry) else listOf(listOf(from), listOf(to))

/** The way from [position] on, or all of it before the first exact position. */
private fun TourLeg.wayFrom(position: RoutePosition?): List<GeoPoint> = when {
    !hasKnownWay -> listOf(to)
    position == null -> geometry
    else -> routeLine().splitAt(position).second
}
