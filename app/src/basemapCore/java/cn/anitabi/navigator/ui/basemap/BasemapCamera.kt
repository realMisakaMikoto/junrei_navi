package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.discovery.map.WorldPoint
import cn.anitabi.navigator.ui.discovery.map.flatProjector
import cn.anitabi.navigator.ui.discovery.map.toGeo
import cn.anitabi.navigator.ui.discovery.map.toWorld
import cn.anitabi.navigator.ui.discovery.map.worldLength
import cn.anitabi.navigator.ui.discovery.map.worldPixels
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/** All pixels are local to the full view. Center is the point in the middle of the unobscured content. */
internal data class MapLayout(
    val width: Int,
    val height: Int,
    val padding: DiscoveryMapPadding,
    val density: Float,
    val version: Long,
) {
    init {
        require(width > 0 && height > 0 && density.isFinite() && density > 0)
        require(padding.left + padding.right < width && padding.top + padding.bottom < height)
        require(minOf(padding.left, padding.top, padding.right, padding.bottom) >= 0)
    }
    val content = padding.free(width, height)
}

internal data class ViewVersion(val camera: Long, val layout: Long)

internal data class BusinessCamera(val position: DiscoveryCameraPosition, val layout: MapLayout, val revision: Long) {
    val version = ViewVersion(revision, layout.version)
    private val world = position.center.toWorld()
    private val scale = worldPixels(256.0 * layout.density, position.zoom)
    private val angle = Math.toRadians(position.bearing.toDouble())
    /** A prediction only. The native street map must return its own control projections. */
    val project = flatProjector(position, layout.content.center, 256.0 * layout.density)
    val flat = position.tilt == 0f && position.bearing.isFinite() && position.zoom in 0f..24f &&
        abs(position.center.latitude) < 85.05112878

    private fun worldAt(at: ScreenPoint): WorldPoint {
        val dx = (at.x - layout.content.center.x) / scale
        val dy = (at.y - layout.content.center.y) / scale
        return WorldPoint(world.x + dx * cos(angle) - dy * sin(angle), world.y + dx * sin(angle) + dy * cos(angle))
    }

    /** Move the world under the previous centroid to the new centroid, including pinch and rotation. */
    fun move(from: ScreenPoint, to: ScreenPoint, zoomDelta: Float = 0f, rotation: Float = 0f): BusinessCamera {
        require(flat)
        val fixed = worldAt(from)
        val changed = copy(position = position.copy(
            zoom = (position.zoom + zoomDelta).coerceIn(3f, 20f),
            bearing = (position.bearing + rotation).mod(360f),
        ), revision = revision + 1)
        val offset = changed.worldAt(to)
        val center = WorldPoint(world.x + fixed.x - offset.x, (world.y + fixed.y - offset.y).coerceIn(.001, .999))
        return changed.copy(position = changed.position.copy(center = center.toGeo()))
    }

    /** Conservative axis-aligned envelope. Include the sheet, system bars and all four rotated corners. */
    fun footprint(extraPx: Float): RequestBounds? {
        if (!flat || !extraPx.isFinite() || extraPx < 0f) return null
        val corners = listOf(-extraPx, layout.width + extraPx).flatMap { x ->
            listOf(-extraPx, layout.height + extraPx).map { y -> worldAt(ScreenPoint(x, y)) }
        }
        if (corners.any { it.x !in 0.0..<1.0 || it.y !in 0.0..<1.0 }) return null
        val points = corners.map { it.toGeo() }
        return RequestBounds(points.minOf { it.longitude }, points.minOf { it.latitude },
            points.maxOf { it.longitude }, points.maxOf { it.latitude }).takeIf { it.valid }
    }

    fun snapshot(
        selected: PilgrimagePoint? = null, following: GeoPoint? = null, scene: Scene = Scene.SAMPLE,
        navigating: Boolean = false,
    ): CameraSnapshot {
        require(flat)
        val shot = selected?.takeIf { layout.content.contains(project(it.coordinate)) }
        val anchor = following ?: shot?.coordinate ?: position.center
        val metresPerPx = 1.0 / (anchor.toWorld().worldLength(1.0) * scale)
        return CameraSnapshot(this, anchor, if (following == null) shot?.id else null, project(anchor), metresPerPx, scene, navigating)
    }
}

internal data class CameraSnapshot(
    val camera: BusinessCamera,
    val anchor: GeoPoint,
    val selectedId: String?,
    val pixel: ScreenPoint,
    val metresPerPixel: Double,
    val scene: Scene = Scene.SAMPLE,
    val navigating: Boolean = false,
) {
    /** Navigation owns the rotation, including the bearing held while the user pans.
     * A browser gesture, a saved preview or a tilted camera cannot opt into this. */
    val canTurnStreet get() = navigating && when (scene) {
        Scene.WALK_FOLLOW, Scene.CYCLE, Scene.DRIVE, Scene.TRANSIT -> true
        else -> false
    }
    val streetPoseSupported get() = camera.flat && (camera.position.bearing == 0f || canTurnStreet)

    /** Hand off the last measured pixel and local scale without changing the business camera. */
    fun observedBy(source: Alignment) = copy(
        pixel = ScreenPoint(pixel.x - source.dx, pixel.y - source.dy),
        metresPerPixel = metresPerPixel * 2.0.pow(source.zoomCorrection.toDouble()),
    )

    /** Pairs are WGS-84 controls, not coordinates read back from the other SDK. */
    val controls: List<GeoPoint> = run {
        val centre = anchor.toWorld()
        val step = centre.worldLength(64 * camera.layout.density * metresPerPixel)
        listOf(centre.copy(x = centre.x - step), centre.copy(x = centre.x + step),
            centre.copy(y = centre.y - step), centre.copy(y = centre.y + step)).map { it.toGeo() }
    }

    fun measure(project: (GeoPoint) -> ScreenPoint?): Alignment? {
        val actual = project(anchor) ?: return null
        val pixels = controls.map { project(it) ?: return null }
        fun scale(first: Int): Double {
            val metres = TourOptimizer.haversineMeters(controls[first], controls[first + 1])
            val observed = pixels[first].distance(pixels[first + 1])
            return if (observed > 1f) metres / observed else Double.NaN
        }
        val eastWest = scale(0)
        val northSouth = scale(2)
        val density = camera.layout.density
        val residual = controls.indices.maxOf { pixels[it].distance(camera.project(controls[it])) } / density
        if (!eastWest.isFinite() || !northSouth.isFinite() || !residual.isFinite() ||
            !actual.x.isFinite() || !actual.y.isFinite()) return null
        return Alignment(
            dx = pixel.x - actual.x, dy = pixel.y - actual.y,
            anchorDp = pixel.distance(actual) / density, maxControlDp = residual,
            scaleError = maxOf(abs(eastWest / metresPerPixel - 1), abs(northSouth / metresPerPixel - 1)),
            zoomCorrection = log2((eastWest + northSouth) * .5 / metresPerPixel).toFloat(),
        )
    }
}

internal fun ScreenPoint.distance(other: ScreenPoint) = hypot(x - other.x, y - other.y)

internal data class Alignment(
    val dx: Float, val dy: Float, val anchorDp: Float, val maxControlDp: Float,
    val scaleError: Double, val zoomCorrection: Float,
) {
    val acceptable get() = anchorDp in 0f..8f && maxControlDp in 0f..8f && scaleError in 0.0..0.05 &&
        dx.isFinite() && dy.isFinite() && zoomCorrection.isFinite()
}
