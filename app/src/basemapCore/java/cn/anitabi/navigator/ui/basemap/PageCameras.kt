package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.WorldPoint
import cn.anitabi.navigator.ui.discovery.map.showsMapRotation
import cn.anitabi.navigator.ui.discovery.map.toGeo
import cn.anitabi.navigator.ui.discovery.map.toWorld
import cn.anitabi.navigator.ui.discovery.map.worldPixels
import cn.anitabi.navigator.ui.map.MAX_FRAME_ZOOM
import cn.anitabi.navigator.ui.map.MapInsetsPx
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.RoutePose
import cn.anitabi.navigator.ui.map.busiestLongitudeSpan
import kotlin.math.log2

/** The route scale is defined in dp. The business camera uses a 256 dp world at level zero.
 * A native street view must still measure its own metres/pixel curve before it can be used.
 */
private const val ROUTE_WORLD_DP = 512.0
private const val CAMERA_WORLD_DP = 256.0
internal const val PAGE_MIN_ZOOM = 3f
internal const val PAGE_MAX_ZOOM = 20f

/** Normalize only a restored discovery view that already looks north-up in the UI.
 * Never reinterpret a route bearing or pass even a small rotation to the street SDK. */
internal fun DiscoveryCameraPosition.restoredDiscoveryView() =
    if (bearing == 0f || showsMapRotation(bearing)) this else copy(bearing = 0f)

internal fun RoutePose.businessPosition(): DiscoveryCameraPosition {
    require(tilt == 0.0)
    val width = worldPixels(ROUTE_WORLD_DP, zoom.toFloat())
    return DiscoveryCameraPosition(center, log2(width / CAMERA_WORLD_DP).toFloat(), bearing.toFloat())
}

internal fun DiscoveryCameraPosition.routePose(): RoutePose =
    RoutePose(center, log2(worldPixels(CAMERA_WORLD_DP, zoom) / ROUTE_WORLD_DP), bearing.toDouble(), tilt.toDouble())

internal fun MapInsetsPx.padding() = DiscoveryMapPadding(left, top, right, bottom)

/** Camera backpressure only. A gliding user marker can publish a pose every display frame.
 * Keep the latest nearby centre until the in-flight view responds. A jump or a new zoom needs
 * its own immediate coverage check. No location or guidance input is ever altered here.
 */
internal class FollowUpdates {
    private var queued: DiscoveryCameraPosition? = null

    fun offer(camera: BusinessCamera, target: DiscoveryCameraPosition, pending: Boolean): DiscoveryCameraPosition? {
        queued = null
        val current = camera.position
        if (current == target) return null
        // A compass can publish continuously while a texture boots. Keep only the latest
        // nearby heading and check its rotated footprint when it actually gets dispatched.
        if (!pending || current.zoom != target.zoom ||
            current.tilt != target.tilt || !camera.layout.content.contains(camera.project(target.center))) return target
        queued = target
        return null
    }

    fun take(): DiscoveryCameraPosition? = queued.also { queued = null }
    val waiting get() = queued != null
}

internal fun RouteMapContent.scene(guided: Boolean, legIndex: Int?): Scene {
    val active = legs.getOrNull(legIndex ?: 0)?.mode
    return when {
        transit || active == TravelMode.TRANSIT -> Scene.TRANSIT
        active == TravelMode.BIKE -> Scene.CYCLE
        active == TravelMode.DRIVE -> Scene.DRIVE
        guided -> Scene.WALK_FOLLOW
        else -> Scene.WALK_PREVIEW
    }
}

/** Fits the short longitude arc, including dates across the anti-meridian. The full view is still
 * used for coverage. Margins affect framing only and are not subtracted again from the street view.
 */
internal fun fitPosition(
    points: List<GeoPoint>,
    widthPx: Int,
    heightPx: Int,
    density: Float,
    singleZoom: Float,
): DiscoveryCameraPosition {
    require(points.isNotEmpty() && density > 0f)
    val w = widthPx.coerceAtLeast(1)
    val h = heightPx.coerceAtLeast(1)
    if (points.all { it == points.first() }) return DiscoveryCameraPosition(points.first(), singleZoom)
    val world = CAMERA_WORLD_DP * density
    val span = busiestLongitudeSpan(points.map { it.longitude }, 360.0 * w / worldPixels(world, PAGE_MIN_ZOOM))
    val chosen = points.filter { it.longitude in span }
    val north = chosen.maxBy { it.latitude }.toWorld().y
    val south = chosen.minBy { it.latitude }.toWorld().y
    val center = WorldPoint(((span.west + span.east) / 2.0 + 180.0) / 360.0, (south + north) / 2.0).toGeo()
    val pixels = minOf(w * 360.0 / span.width, h / (south - north))
    val ceiling = RoutePose(center, MAX_FRAME_ZOOM).businessPosition().zoom
    return DiscoveryCameraPosition(center, log2(pixels / world).toFloat().coerceIn(PAGE_MIN_ZOOM, ceiling))
}
