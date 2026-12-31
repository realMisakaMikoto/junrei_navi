package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.Immutable
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.requiresBaiduTiles
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.ui.design.WorkColors

/** The part of the route a line shows. Without guidance every leg is a plain one. */
internal enum class RoutePart(val key: String, val width: Float, val dotWidth: Float, val opacity: Float, val isQuiet: Boolean = false) {
    PLAIN("plain", 5f, 4.5f, 1f),
    PASSED("passed", 4f, 3.5f, 0.55f, isQuiet = true),

    /** Under way, from the user on. */
    AHEAD("ahead", 7f, 5.5f, 1f),

    /** Behind the leg under way, and still on the way to the next place. */
    NEXT("next", 5f, 4.5f, 1f),

    /** Behind the next place. */
    LATER("later", 2.5f, 2.5f, 0.55f, isQuiet = true),
}

/** Colors for one theme, as ARGB ints the map takes. [way] is where the user goes, and [quiet] what is behind or comes later. */
@Immutable
internal data class RouteColors(val way: Int, val quiet: Int, val stopFill: Int, val stopText: Int, val isDark: Boolean)

/** Shared by the vector layers and the street overlay. No projection or native resources here.
 * A location tick changes only the current leg and the user, never all the other paths.
 */
internal data class RouteStroke(
    val points: List<GeoPoint>, val part: RoutePart, val dotted: Boolean, val color: Int,
    val requiresBaiduTiles: Boolean,
)
internal data class RoutePin(val id: String, val point: GeoPoint, val number: Int?, val level: Int)
internal data class RouteDrawing(val quiet: List<RouteStroke>, val lines: List<RouteStroke>, val pins: List<RoutePin>)
internal data class RouteProgress(val passed: RouteStroke? = null, val ahead: RouteStroke? = null)
internal data class RouteUser(
    val point: GeoPoint?,
    val heading: Float?,
    val approximate: Boolean,
    val accuracyMeters: Float,
    val haloColor: Int,
)

/** Default to no Baidu geometry, including synthetic dashes for a missing shape. The switching
 * view also checks the live native frame at draw time in case composition trails a handoff. */
internal fun RouteMapContent.drawing(colors: RouteColors, legUnderWay: Int?, baiduTiles: Boolean = false): RouteDrawing {
    val (quiet, lines) = parts(legUnderWay).mapIndexedNotNull { index, part ->
        val leg = legs[index]
        if (part == RoutePart.AHEAD || !baiduTiles && leg.requiresBaiduTiles) null
        else stroke(leg, leg.drawnPoints(), part, colors)
    }.partition { it.part.isQuiet }
    val levels = stopLevels()
    val pins = stops.mapIndexed { index, stop ->
        RoutePin(stop.id, stop.coordinate, (firstNumber + index).takeIf { numbered }, levels[index])
    }
    return RouteDrawing(quiet, lines, pins)
}

internal fun RouteMapContent.progress(
    colors: RouteColors, legIndex: Int, position: RoutePosition?, baiduTiles: Boolean = false,
): RouteProgress {
    val leg = legs.getOrNull(legIndex) ?: return RouteProgress()
    if (!baiduTiles && leg.requiresBaiduTiles) return RouteProgress()
    val (passed, ahead) = leg.drawnParts(position)
    return RouteProgress(stroke(leg, passed, RoutePart.PASSED, colors), stroke(leg, ahead, RoutePart.AHEAD, colors))
}

private fun RouteMapContent.stroke(leg: TourLeg, points: List<GeoPoint>, part: RoutePart, colors: RouteColors): RouteStroke? {
    val distinct = points.withoutConsecutiveDuplicates()
    if (distinct.size < 2) return null
    return RouteStroke(distinct, part, isDotted(leg), colorOf(leg, part, colors), leg.requiresBaiduTiles)
}

/**
 * The part each leg is. While [legUnderWay] is null nobody is on the way and all are alike. Otherwise
 * the legs up to the next place are what counts, and those behind it are only there to be found.
 */
internal fun RouteMapContent.parts(legUnderWay: Int?): List<RoutePart> {
    if (legUnderWay == null) return legs.map { RoutePart.PLAIN }
    val nextPlace = legs.withIndex().firstOrNull { (index, leg) -> index >= legUnderWay && leg.destinationPointId != null }?.index
        ?: legs.lastIndex
    return legs.indices.map { index ->
        when {
            index < legUnderWay -> RoutePart.PASSED
            index == legUnderWay -> RoutePart.AHEAD
            index <= nextPlace -> RoutePart.NEXT
            else -> RoutePart.LATER
        }
    }
}

/** What a leg is drawn in: a ride as its line, everything else as the way. What is quiet has no colour. */
internal fun RouteMapContent.colorOf(leg: TourLeg, part: RoutePart, colors: RouteColors): Int = when {
    part.isQuiet -> colors.quiet
    else -> leg.transit?.let(paints::of)?.let { WorkColors.legible(it.ground, colors.isDark) } ?: colors.way
}

/**
 * How high each stop lies where several overlap: the next one on top, the later ones under it in the
 * order they come, and the ones already reached at the bottom.
 */
internal fun RouteMapContent.stopLevels(): List<Int> =
    stops.mapIndexed { index, stop -> if (stop.id in reachedIds) index - stops.size else stops.size - index }

/** Dots also where only the order is known, so that a straight line never passes for a route. */
internal fun RouteMapContent.isDotted(leg: TourLeg): Boolean = leg.geometry.isEmpty() || transit && leg.mode == TravelMode.WALK

internal fun TourLeg.drawnPoints(): List<GeoPoint> = geometry.ifEmpty { listOf(from, to) }

internal fun TourLeg.drawnParts(position: RoutePosition?): Pair<List<GeoPoint>, List<GeoPoint>> =
    if (position == null) emptyList<GeoPoint>() to drawnPoints() else RouteLine(drawnPoints()).splitAt(position)

internal fun <T> List<T>.withoutConsecutiveDuplicates(): List<T> =
    fold(ArrayList<T>(size)) { out, item -> if (out.lastOrNull() != item) out += item; out }
