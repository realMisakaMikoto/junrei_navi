package cn.anitabi.navigator.ui.basemap

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.withRotation
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryUserLocationStyle
import cn.anitabi.navigator.ui.discovery.map.discoveryUserLocationArtwork
import cn.anitabi.navigator.ui.discovery.map.toGeo
import cn.anitabi.navigator.ui.discovery.map.toWorld
import cn.anitabi.navigator.ui.discovery.map.worldLength
import cn.anitabi.navigator.ui.map.ACCURACY_HALO_OPACITY
import cn.anitabi.navigator.ui.map.RouteUser

/** Artwork is cached by density, theme and accuracy, independently from heading and camera ticks. */
internal class PagePaint(private val density: Float, private val dark: Boolean) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val path = Path()
    private val icons = mutableMapOf<DiscoveryUserLocationStyle, android.graphics.Bitmap>()

    fun halo(canvas: Canvas, at: GeoPoint?, radius: Float, color: Int, surface: SampleSurface) {
        if (at == null || radius < 1f || !radius.isFinite()) return
        val center = surface.project(at) ?: return
        val origin = at.toWorld()
        val edge = surface.project(origin.copy(x = origin.x + origin.worldLength(radius.toDouble())).toGeo()) ?: return
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.alpha = (255 * ACCURACY_HALO_OPACITY).toInt()
        canvas.drawCircle(center.x, center.y, center.distance(edge), paint)
    }

    fun user(canvas: Canvas, user: RouteUser, camera: BusinessCamera, surface: SampleSurface) {
        val center = user.point?.let(surface::project) ?: return
        val style = DiscoveryUserLocationStyle(density, dark, user.heading != null, user.approximate)
        val icon = icons.getOrPut(style) { discoveryUserLocationArtwork(style).bitmap }
        canvas.withRotation((user.heading ?: 0f) - camera.position.bearing, center.x, center.y) {
            drawBitmap(icon, center.x - icon.width / 2f, center.y - icon.height / 2f, null)
        }
    }
}
