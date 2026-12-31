package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow

/**
 * The first value is only a conservative probe, never evidence that two scales match. Learn a
 * device-specific curve from the SDK's own projection of independent east-west and north-south
 * pairs. The deck still requires alignment proof for the final command, including when panning.
 */
internal class StreetProjection {
    private var sample: Scale? = null
    private data class Scale(val density: Float, val reference: Double)
    private fun latitudeFactor(shot: CameraSnapshot) = cos(Math.toRadians(shot.anchor.latitude))

    fun initial(shot: CameraSnapshot): Float {
        val measured = sample?.takeIf { it.density == shot.camera.layout.density }
        // 9.0.4 on a 520-dpi device measured -1.551 zoom units from the 18-level
        // equatorial probe. Scale the seed by density, then learn from this view's own pairs.
        val reference = measured?.reference ?: (16.449 + log2(3.25 / shot.camera.layout.density))
        val level = reference + log2(latitudeFactor(shot) / shot.metresPerPixel)
        // Probe on the narrower side when the phone's pixel scale is unknown.
        return level.coerceIn(if (measured == null) 13.0 else 12.0, 21.0).toFloat()
    }

    fun observe(shot: CameraSnapshot, zoom: Float, measurement: Alignment) {
        if (!measurement.acceptable || !zoom.isFinite()) return
        val measured = shot.metresPerPixel * 2.0.pow(measurement.zoomCorrection.toDouble())
        val reference = zoom + log2(measured / latitudeFactor(shot))
        if (reference.isFinite() && reference in 12.0..23.0) {
            sample = Scale(shot.camera.layout.density, reference)
        }
    }

    /** No reverse conversion of a Baidu point. Only refinements inside the worker's reserve. */
    fun accepts(shot: CameraSnapshot, zoom: Float, anchor: ScreenPoint): Boolean {
        val camera = shot.camera
        if (!camera.flat || camera.position.bearing != 0f || camera.position.zoom <= 11f ||
            zoom !in 12f..21f || !shot.metresPerPixel.isFinite() || shot.metresPerPixel <= 0) return false
        if (anchor.x !in 0f..camera.layout.width.toFloat() || anchor.y !in 0f..camera.layout.height.toFloat()) return false
        if (anchor.distance(camera.project(shot.anchor)) > 96f * camera.layout.density) return false
        return abs(zoom - initial(shot)) <= 3f
    }
}
