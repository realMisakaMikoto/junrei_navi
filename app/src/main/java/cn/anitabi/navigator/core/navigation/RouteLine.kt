package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** Where on a route the user is. */
data class RoutePosition(
    /** The nearest point of the route. */
    val point: GeoPoint,
    /** How far along the route that point is, from its start. */
    val alongMeters: Double,
    /** How long the route is. */
    val lengthMeters: Double,
    /** How far the user stands beside it. */
    val offsetMeters: Double,
    /** The index of the route's point this position comes after. */
    val segmentIndex: Int,
    /** Which way the route goes here, clockwise from north. */
    val bearingDegrees: Float,
) {
    val leftMeters: Double get() = (lengthMeters - alongMeters).coerceAtLeast(0.0)
}

/** The line of one leg, measured once, on which positions are found. */
internal class RouteLine(geometry: List<GeoPoint>) {
    /** Without points that repeat the one before: between those the route goes no way at all. */
    val points: List<GeoPoint> = geometry.filterIndexed { index, point -> index == 0 || point != geometry[index - 1] }

    private val alongs: List<Double> = points.zipWithNext()
        .runningFold(0.0) { sum, (from, to) -> sum + TourOptimizer.haversineMeters(from, to) }

    val lengthMeters: Double = alongs.lastOrNull() ?: 0.0

    /**
     * The place on the line nearest to [location]. A route may use a street twice; then the
     * passage nearest to [aroundMeters], where the user was before, wins unless it is clearly
     * further away. Where the route turns back on its street both are equally near, and the one
     * before [behindMeters] is over. Null for a line with no points.
     */
    fun locate(location: GeoPoint, aroundMeters: Double? = null, behindMeters: Double? = null): RoutePosition? {
        if (points.isEmpty()) return null
        if (points.size == 1) {
            return RoutePosition(points.single(), 0.0, 0.0, TourOptimizer.haversineMeters(location, points.single()), 0, 0f)
        }
        var best: RoutePosition? = null
        var bestCost = Double.POSITIVE_INFINITY
        for (index in 0 until points.lastIndex) {
            val found = onSegment(location, index)
            val jump = aroundMeters?.let { abs(found.alongMeters - it) * JUMP_COST }?.coerceAtMost(MAX_JUMP_COST_METERS) ?: 0.0
            val isBehind = behindMeters != null && found.alongMeters < behindMeters
            val cost = found.offsetMeters + jump + if (isBehind) BEHIND_COST_METERS else 0.0
            if (cost < bestCost) {
                best = found
                bestCost = cost
            }
        }
        return best
    }

    /** The line up to [position] and the line after it; both hold the place itself. */
    fun splitAt(position: RoutePosition): Pair<List<GeoPoint>, List<GeoPoint>> {
        val passed = points.take(position.segmentIndex + 1) + position.point
        val ahead = listOf(position.point) + points.drop(position.segmentIndex + 1)
        return passed to ahead
    }

    private fun onSegment(location: GeoPoint, index: Int): RoutePosition {
        val start = points[index]
        val end = points[index + 1]
        val startX = eastMeters(location, start)
        val startY = northMeters(location, start)
        val deltaX = eastMeters(location, end) - startX
        val deltaY = northMeters(location, end) - startY
        val lengthSquared = deltaX * deltaX + deltaY * deltaY
        val share = if (lengthSquared == 0.0) 0.0 else (-(startX * deltaX + startY * deltaY) / lengthSquared).coerceIn(0.0, 1.0)
        return RoutePosition(
            point = GeoPoint(
                start.latitude + (end.latitude - start.latitude) * share,
                start.longitude + (end.longitude - start.longitude) * share,
            ),
            alongMeters = alongs[index] + (alongs[index + 1] - alongs[index]) * share,
            lengthMeters = lengthMeters,
            offsetMeters = hypot(startX + share * deltaX, startY + share * deltaY),
            segmentIndex = index,
            bearingDegrees = bearingDegrees(deltaX, deltaY),
        )
    }

    private companion object {
        /** How much further away a passage may lie for every meter it saves in jumping along the route. */
        const val JUMP_COST = 0.1

        /** A user who really is somewhere else on the route is found there all the same. */
        const val MAX_JUMP_COST_METERS = 30.0

        /** Whoever goes back along the route is found there too, once no other part of it is this near. */
        const val BEHIND_COST_METERS = 30.0
    }
}

/** The way of this leg, or the straight line where only its ends are known. */
internal fun TourLeg.routeLine(): RouteLine = RouteLine(geometry.ifEmpty { listOf(from, to) })

/** Which way [to] lies from [from], clockwise from north. */
internal fun bearingBetween(from: GeoPoint, to: GeoPoint): Float = bearingDegrees(eastMeters(from, to), northMeters(from, to))

private fun bearingDegrees(east: Double, north: Double): Float = ((atan2(east, north) * 180.0 / PI + 360.0) % 360.0).toFloat()

/** Meters on the plane that touches the earth at [origin]; exact enough for the streets around a user. */
private fun eastMeters(origin: GeoPoint, point: GeoPoint): Double =
    Math.toRadians(point.longitude - origin.longitude) * cos(Math.toRadians(origin.latitude)) * EARTH_RADIUS_METERS

private fun northMeters(origin: GeoPoint, point: GeoPoint): Double =
    Math.toRadians(point.latitude - origin.latitude) * EARTH_RADIUS_METERS

private const val EARTH_RADIUS_METERS = 6_371_000.0
