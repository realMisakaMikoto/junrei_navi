package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/** Web Mercator world coordinates in [0, 1): x grows east from the antimeridian, y grows south. */
internal data class WorldPoint(val x: Double, val y: Double)

/** Web Mercator stops here; both map SDKs clamp the same way. */
private const val MAX_MERCATOR_LATITUDE = 85.05112878
internal const val EARTH_RADIUS_METERS = 6_371_008.8
private const val EARTH_GIRTH_METERS = 2 * PI * EARTH_RADIUS_METERS

internal fun GeoPoint.toWorld(): WorldPoint {
    val latitude = Math.toRadians(latitude.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE))
    return WorldPoint(
        x = (longitude + 180.0) / 360.0,
        y = (1.0 - ln(tan(latitude) + 1.0 / cos(latitude)) / PI) / 2.0,
    )
}

internal fun WorldPoint.toGeo(): GeoPoint {
    val wrappedX = x - kotlin.math.floor(x)
    val latitude = Math.toDegrees(2.0 * atan(exp(PI * (1.0 - 2.0 * y))) - PI / 2.0)
    return GeoPoint(latitude.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE), wrappedX * 360.0 - 180.0)
}

/** The east-west offset from [this] to [other] along the shorter way round the world. */
internal fun WorldPoint.wrappedDx(other: WorldPoint): Double {
    val dx = other.x - x
    return when {
        dx > .5 -> dx - 1.0
        dx < -.5 -> dx + 1.0
        else -> dx
    }
}

/** [meters] on the ground here, as a length on the Mercator plane. */
internal fun WorldPoint.worldLength(meters: Double): Double = meters / (EARTH_GIRTH_METERS * cos(Math.toRadians(toGeo().latitude)))

internal fun worldDistance(from: GeoPoint, to: GeoPoint): Double {
    val a = from.toWorld()
    val b = to.toWorld()
    return hypot(a.wrappedDx(b), b.y - a.y)
}

/** The midpoint on the shorter way round, so a flight across the antimeridian stays short. */
internal fun worldMidpoint(from: GeoPoint, to: GeoPoint): GeoPoint {
    val a = from.toWorld()
    val b = to.toWorld()
    return WorldPoint(a.x + a.wrappedDx(b) / 2.0, (a.y + b.y) / 2.0).toGeo()
}

internal fun worldPixels(worldPixelsAtZoomZero: Double, zoom: Float): Double = worldPixelsAtZoomZero * 2.0.pow(zoom.toDouble())

/**
 * Pixels per world width at zoom 0, measured through the SDK's own projection so the two map
 * providers need no assumptions about their tile size or density. `null` when unmeasurable.
 */
internal fun measuredWorldPixelsAtZoomZero(center: GeoPoint, zoom: Float, project: (GeoPoint) -> ScreenPoint): Double? {
    // About 128 px of longitude at this zoom: large enough for integer projections, still nearby.
    val spanDegrees = (180.0 / 2.0.pow(zoom.toDouble())).coerceAtMost(90.0)
    val east = GeoPoint(center.latitude, wrapLongitude(center.longitude + spanDegrees))
    val a = project(center)
    val b = project(east)
    val pixels = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
    if (!pixels.isFinite() || pixels < 1.0) return null
    return pixels / (spanDegrees / 360.0) / 2.0.pow(zoom.toDouble())
}

/**
 * Where places are on a map seen flat from above, worked out instead of asked for: the SDK answers
 * for one place at a time and on the main thread only, and a view of the whole world holds tens of
 * thousands of them. [middle] is where the centre of [camera] is on the screen. Any thread may ask.
 */
internal fun flatProjector(
    camera: DiscoveryCameraPosition,
    middle: ScreenPoint,
    worldPixelsAtZoomZero: Double,
): (GeoPoint) -> ScreenPoint {
    val origin = camera.center.toWorld()
    val bearing = Math.toRadians(camera.bearing.toDouble())
    val scale = worldPixels(worldPixelsAtZoomZero, camera.zoom)
    val across = cos(bearing) * scale
    val along = sin(bearing) * scale
    return { place ->
        val world = place.toWorld()
        val dx = origin.wrappedDx(world)
        val dy = world.y - origin.y
        ScreenPoint((middle.x + dx * across + dy * along).toFloat(), (middle.y - dx * along + dy * across).toFloat())
    }
}

/**
 * About what a phone shows around the middle of [camera], whichever way the map is turned. For
 * asking what is there while the map itself shows only some works.
 */
internal fun boundsAround(camera: DiscoveryCameraPosition): DiscoveryGeoBounds {
    val middle = camera.center.toWorld()
    val reach = AREA_REACH_DP / worldPixels(WORLD_DP, camera.zoom)
    return visibleGeoBounds(
        south = WorldPoint(middle.x, middle.y + reach).toGeo().latitude,
        west = camera.center.longitude - reach * 360.0,
        north = WorldPoint(middle.x, middle.y - reach).toGeo().latitude,
        east = camera.center.longitude + reach * 360.0,
    )
}

/** Half the width of a common phone. */
private const val AREA_REACH_DP = 200.0

/** The width of the world at zoom 0 in the zoom scale of [DiscoveryCameraPosition]. */
private const val WORLD_DP = 256.0

private fun wrapLongitude(longitude: Double): Double = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

/**
 * The camera centre that puts [target] at the centre of [content] rather than of the whole view,
 * for SDKs without camera padding. The screen offset is turned into world space through the
 * camera bearing; tilt is ignored and the caller corrects the small remainder by panning.
 */
internal fun contentCentredCenter(
    target: GeoPoint,
    zoom: Float,
    bearingDegrees: Float,
    content: ScreenRect,
    width: Int,
    height: Int,
    worldPixelsAtZoomZero: Double,
): GeoPoint {
    val offsetX = (content.center.x - width / 2f).toDouble()
    val offsetY = (content.center.y - height / 2f).toDouble()
    if (abs(offsetX) < .5 && abs(offsetY) < .5) return target
    val bearing = Math.toRadians(bearingDegrees.toDouble())
    val scale = worldPixels(worldPixelsAtZoomZero, zoom)
    val worldDx = (offsetX * cos(bearing) - offsetY * sin(bearing)) / scale
    val worldDy = (offsetX * sin(bearing) + offsetY * cos(bearing)) / scale
    val world = target.toWorld()
    return WorldPoint(world.x - worldDx, world.y - worldDy).toGeo()
}
