package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.RouteStep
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
    val points: List<GeoPoint> = geometry.filterIndexed { index, point ->
        index == 0 || point.latitude != geometry[index - 1].latitude || point.longitudeTo(geometry[index - 1]) != 0.0
    }

    private val alongs: List<Double> = points.zipWithNext()
        .runningFold(0.0) { sum, (from, to) -> sum + TourOptimizer.haversineMeters(from, to) }

    val lengthMeters: Double = alongs.lastOrNull() ?: 0.0

    /** A point on this exact passage, measured along the line, also across the date line. */
    fun pointAt(meters: Double): GeoPoint? {
        if (!meters.isFinite() || meters !in 0.0..lengthMeters || points.isEmpty()) return null
        val index = alongs.binarySearch(meters)
        if (index >= 0) return points[index]
        val next = -index - 1
        val from = points[next - 1]
        val to = points[next]
        val k = (meters - alongs[next - 1]) / (alongs[next] - alongs[next - 1])
        return GeoPoint(from.latitude + (to.latitude - from.latitude) * k,
            (from.longitude + from.longitudeTo(to) * k).wrappedLongitude())
    }

    /**
     * The place on the line nearest to [location]. A route may use a street twice; then the
     * passage nearest to [aroundMeters], where the user was before, wins unless it is clearly
     * further away. Where the route turns back on its street both are equally near: whoever seems
     * to have gone back from [furthestMeters], as far along as they have been, may be on the way
     * back. Null for a line with no points.
     */
    fun locate(location: GeoPoint, aroundMeters: Double? = null, furthestMeters: Double? = null): RoutePosition? {
        if (points.isEmpty()) return null
        if (points.size == 1) {
            return RoutePosition(points.single(), 0.0, 0.0, TourOptimizer.haversineMeters(location, points.single()), 0, 0f)
        }
        val passages = (0 until points.lastIndex).map { onSegment(location, it) }
        val nearest = passages.minBy { it.costFrom(aroundMeters) }
        if (furthestMeters == null || nearest.alongMeters >= furthestMeters - STRAY_METERS) return nearest
        return passages.filter { it.isWayBackFrom(nearest, furthestMeters) }.minByOrNull { it.costFrom(aroundMeters) } ?: nearest
    }

    /** A line may cross the same stop twice. Only matches beyond the previous call count. */
    fun firstPassage(location: GeoPoint, minimumMeters: Double): RoutePosition? {
        var match: RoutePosition? = null
        for (index in 0 until points.lastIndex) {
            if (alongs[index + 1] < minimumMeters) continue
            val here = onSegment(location, index)
            if (here.alongMeters < minimumMeters) continue
            if (match == null || here.offsetMeters < match.offsetMeters - 1.0) match = here
        }
        return match
    }

    private fun RoutePosition.costFrom(aroundMeters: Double?): Double {
        val jump = aroundMeters?.let { abs(alongMeters - it) * JUMP_COST } ?: 0.0
        return offsetMeters + jump.coerceAtMost(MAX_JUMP_COST_METERS)
    }

    /**
     * Whether the route comes down the street here that it goes up at [there], and the user, who has
     * been [furthestMeters] along it, came near the place where it turns back. A route that comes by
     * the same way once more, as after a turn round the block, does not lead back.
     */
    private fun RoutePosition.isWayBackFrom(there: RoutePosition, furthestMeters: Double): Boolean {
        val turnsBackAt = (there.alongMeters + alongMeters) / 2
        return alongMeters > furthestMeters - STRAY_METERS && turnsBackAt <= furthestMeters + STRAY_METERS &&
            offsetMeters <= there.offsetMeters + SAME_STREET_METERS &&
            degreesBetween(bearingDegrees, there.bearingDegrees) >= OPPOSITE_DEGREES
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
        // Keep the ends together even when the user is on the other side of the world.
        val span = start.longitudeTo(end)
        val east = eastMetersPerDegree(location)
        val startX = location.longitudeTo(start) * east
        val startY = northMeters(location, start)
        val deltaX = span * east
        val deltaY = northMeters(location, end) - startY
        val lengthSquared = deltaX * deltaX + deltaY * deltaY
        val share = if (lengthSquared == 0.0) 0.0 else (-(startX * deltaX + startY * deltaY) / lengthSquared).coerceIn(0.0, 1.0)
        return RoutePosition(
            point = when {
                share == 0.0 -> start
                share == 1.0 -> end
                else -> GeoPoint(
                    start.latitude + (end.latitude - start.latitude) * share,
                    (start.longitude + span * share).wrappedLongitude(),
                )
            },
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

        /** Positions stray so far along a street, and so far before its end many turn back. */
        const val STRAY_METERS = 30.0

        /** Up and down a street is often drawn as one line, or as two this close together. */
        const val SAME_STREET_METERS = 5.0
        const val OPPOSITE_DEGREES = 135f
    }
}

/** The way of this leg, or the straight line where only its ends are known. */
internal fun TourLeg.routeLine(): RouteLine = RouteLine(geometry.ifEmpty { listOf(from, to) })

/** Which way [to] lies from [from], clockwise from north. */
internal fun bearingBetween(from: GeoPoint, to: GeoPoint): Float =
    bearingDegrees(from.longitudeTo(to) * eastMetersPerDegree(from), northMeters(from, to))

/** How far apart two directions are, half a turn at the most. */
private fun degreesBetween(one: Float, other: Float): Float = abs(one - other).let { minOf(it, 360f - it) }

private fun bearingDegrees(east: Double, north: Double): Float = ((atan2(east, north) * 180.0 / PI + 360.0) % 360.0).toFloat()

/** Meters on the plane that touches the earth at [origin]; exact enough for the streets around a user. */
private fun eastMetersPerDegree(origin: GeoPoint): Double = Math.toRadians(1.0) * cos(Math.toRadians(origin.latitude)) * EARTH_RADIUS_METERS

private fun northMeters(origin: GeoPoint, point: GeoPoint): Double =
    Math.toRadians(point.latitude - origin.latitude) * EARTH_RADIUS_METERS

private const val EARTH_RADIUS_METERS = 6_371_000.0

/** How far along the line each step begins, looked for around the length of the steps before it. */
internal fun RouteLine.startsOfSteps(steps: List<RouteStep>): List<Double> {
    val whole = steps.sumOf(RouteStep::distanceMeters)
    val before = steps.runningFold(0.0) { sum, step -> sum + step.distanceMeters }
    return steps.mapIndexed { index, step ->
        val expected = if (whole > 0.0) lengthMeters * (before[index] / whole) else 0.0
        if (step.coordinate == null) lengthMeters else locate(step.coordinate, expected)?.alongMeters ?: expected
    }
}
