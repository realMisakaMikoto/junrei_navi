package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.map.RingVertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Places with no gap wider than this between them share one ring. */
internal const val OUTLINE_GAP_METERS = 15_000.0

/** The least room between a ring and its outermost places. */
internal const val OUTLINE_MARGIN_METERS = 1_000.0

/** Room for a wide area, as a share of its width, so the ring clears the dots when all of it is in view. */
private const val OUTLINE_MARGIN_SHARE = 0.06

/**
 * The same for small areas in a wide view: a share of the width of all areas together. It ends at
 * half the gap, so this room alone never joins two areas.
 */
private const val OUTLINE_VIEW_SHARE = 0.03
private const val OUTLINE_VIEW_MARGIN_METERS = OUTLINE_GAP_METERS / 2
private const val CORNER_VERTICES = 48
private const val EARTH_RADIUS_METERS = 6_371_008.8
private const val EARTH_GIRTH_METERS = 2 * PI * EARTH_RADIUS_METERS

/**
 * Rounded rings around the areas [points] lie in, one for each area and none touching another.
 * Each is closed and stays in one piece: its longitudes run past 180 where it crosses the date
 * line, and never below -180.
 */
internal fun discoveryOutline(points: Collection<GeoPoint>): List<List<RingVertex>> {
    if (points.isEmpty()) return emptyList()
    val viewMargin = points.toFlat().span() * OUTLINE_VIEW_SHARE
    val areas = ArrayList<OutlineArea>()
    for (cluster in clusters(points.distinct())) {
        var area = OutlineArea.around(cluster, viewMargin)
        // The margin can make neighbours meet, and the wider ring around both can meet a third.
        while (true) {
            val met = areas.indexOfFirst { it.meets(area) }
            if (met < 0) break
            area = OutlineArea.around(areas.removeAt(met).points + area.points, viewMargin)
        }
        areas += area
    }
    return areas.map { it.ring() }
}

/** A cell so small that all its places are within the gap of each other. */
private data class GroundCell(val x: Int, val y: Int, val z: Int)

/** A place in metres from the centre of the earth, where the date line and the poles are nothing special. */
private class GroundPoint(val source: GeoPoint) {
    private val latitude = Math.toRadians(source.latitude)
    private val longitude = Math.toRadians(source.longitude)
    val x = EARTH_RADIUS_METERS * cos(latitude) * cos(longitude)
    val y = EARTH_RADIUS_METERS * cos(latitude) * sin(longitude)
    val z = EARTH_RADIUS_METERS * sin(latitude)

    fun cell() = GroundCell(floor(x / CELL_METERS).toInt(), floor(y / CELL_METERS).toInt(), floor(z / CELL_METERS).toInt())

    fun isNear(other: GroundPoint): Boolean {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz <= OUTLINE_GAP_METERS * OUTLINE_GAP_METERS
    }

    private companion object {
        val CELL_METERS = OUTLINE_GAP_METERS / sqrt(3.0)
    }
}

/** Cells further apart than this hold no places within the gap. */
private const val CELL_REACH = 2

/** Groups [points] so that a gap wider than [OUTLINE_GAP_METERS] separates any two groups. */
private fun clusters(points: List<GeoPoint>): List<List<GeoPoint>> {
    val cells = points.map(::GroundPoint).groupBy { it.cell() }
    val unvisited = cells.keys.toCollection(LinkedHashSet())
    val groups = ArrayList<List<GeoPoint>>()
    while (unvisited.isNotEmpty()) {
        val reached = ArrayDeque(listOf(unvisited.first()))
        unvisited -= reached.first()
        val group = ArrayList<GeoPoint>()
        while (reached.isNotEmpty()) {
            val cell = reached.removeFirst()
            val members = cells.getValue(cell)
            members.mapTo(group) { it.source }
            val linked = cell.neighbours().filter { it in unvisited && cells.getValue(it).hasNear(members) }
            unvisited -= linked.toSet()
            reached += linked
        }
        groups += group
    }
    return groups
}

private fun GroundCell.neighbours(): List<GroundCell> {
    val reach = -CELL_REACH..CELL_REACH
    return reach.flatMap { dx -> reach.flatMap { dy -> reach.map { dz -> GroundCell(x + dx, y + dy, z + dz) } } }
}

private fun List<GroundPoint>.hasNear(others: List<GroundPoint>): Boolean = any { one -> others.any(one::isNear) }

/** One area on the Mercator plane: its [points] and the rounded [corners] around them, starting in [0, 1). */
private class OutlineArea(val points: List<GeoPoint>, private val corners: List<WorldPoint>) {
    private val minX = corners.minOf { it.x }
    private val maxX = corners.maxOf { it.x }
    private val minY = corners.minOf { it.y }
    private val maxY = corners.maxOf { it.y }

    /** Whether the two overlap, also when one of them reaches over the date line to the other. */
    fun meets(other: OutlineArea): Boolean = WORLD_COPIES.any { shift -> meets(other, shift) }

    private fun meets(other: OutlineArea, shift: Double): Boolean {
        if (minX > other.maxX + shift || maxX < other.minX + shift || minY > other.maxY || maxY < other.minY) return false
        val shifted = other.corners.map { WorldPoint(it.x + shift, it.y) }
        return !separates(corners, shifted) && !separates(shifted, corners)
    }

    fun ring(): List<RingVertex> = (corners + corners.first()).map { corner ->
        RingVertex(corner.toGeo().latitude, corner.x * 360.0 - 180.0)
    }

    companion object {
        private val WORLD_COPIES = listOf(0.0, -1.0, 1.0)

        fun around(points: List<GeoPoint>, viewMargin: Double): OutlineArea {
            val flat = points.toFlat()
            val wideMargin = flat.span() * OUTLINE_MARGIN_SHARE
            val rounded = convexHull(convexHull(flat).flatMap { corner ->
                val inView = minOf(viewMargin, corner.worldLength(OUTLINE_VIEW_MARGIN_METERS))
                corner.circle(maxOf(corner.worldLength(OUTLINE_MARGIN_METERS), wideMargin, inView))
            })
            val turns = floor(rounded.minOf { it.x })
            return OutlineArea(points, rounded.map { WorldPoint(it.x - turns, it.y) })
        }
    }
}

/** Places on one Mercator plane around the first of them, so that the date line does not tear them apart. */
private fun Collection<GeoPoint>.toFlat(): List<WorldPoint> {
    val first = first().toWorld()
    return map { point -> point.toWorld().let { WorldPoint(first.x + first.wrappedDx(it), it.y) } }
}

private fun List<WorldPoint>.span(): Double = hypot(maxOf { it.x } - minOf { it.x }, maxOf { it.y } - minOf { it.y })

/** [meters] on the ground here, as a length on the Mercator plane. */
private fun WorldPoint.worldLength(meters: Double): Double = meters / (EARTH_GIRTH_METERS * cos(Math.toRadians(toGeo().latitude)))

private fun WorldPoint.circle(radius: Double): List<WorldPoint> = List(CORNER_VERTICES) { index ->
    val angle = 2 * PI * index / CORNER_VERTICES
    WorldPoint(x + radius * cos(angle), y + radius * sin(angle))
}

/** Whether a line along one side of [polygon] keeps all of [other] outside. Both are convex. */
private fun separates(polygon: List<WorldPoint>, other: List<WorldPoint>): Boolean = polygon.indices.any { index ->
    val from = polygon[index]
    val to = polygon[(index + 1) % polygon.size]
    other.all { turn(from, to, it) < 0 }
}

/** Positive when [c] lies to the side of the line from [a] to [b] on which [convexHull] keeps its inside. */
private fun turn(a: WorldPoint, b: WorldPoint, c: WorldPoint): Double = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

/** The corners of the tightest convex shape around [points], each once, all turning the same way. */
private fun convexHull(points: List<WorldPoint>): List<WorldPoint> {
    val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
    if (sorted.size < 3) return sorted
    return halfHull(sorted) + halfHull(sorted.asReversed())
}

/** One side of the hull without its last corner, which starts the other side. */
private fun halfHull(sorted: List<WorldPoint>): List<WorldPoint> {
    val side = ArrayList<WorldPoint>()
    for (point in sorted) {
        while (side.size >= 2 && turn(side[side.size - 2], side.last(), point) <= 0) side.removeAt(side.lastIndex)
        side += point
    }
    return side.dropLast(1)
}
