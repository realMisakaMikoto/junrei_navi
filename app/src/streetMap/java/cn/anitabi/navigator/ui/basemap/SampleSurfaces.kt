package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.RouteColors

/** No camera, touch, overlay or listener type crosses from one SDK into the other. */
internal interface SampleSurface {
    val view: View
    val copyright: String? get() = null
    val approval: String? get() = null
    fun apply(frame: Frame, snapshot: CameraSnapshot, correction: Alignment?)
    fun project(point: GeoPoint): ScreenPoint?
    fun tapSource(point: ScreenPoint): Boolean = false
    fun destroy()
}

internal interface SurfaceEvents {
    fun globalCamera(frame: Frame, position: cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition)
    fun globalPose(frame: Frame, alignment: Alignment?)
    fun streetLaidOut(frame: Frame)
    fun awaitingRender(frame: Frame)
    fun rendered(frame: Frame, proof: RenderProof)
    fun failed(frame: Frame, cause: Reason = Reason.FAILED)
    fun sources(frame: Frame)
}

/** A page supplies only its own overlay. Each renderer owns and retires its private resources.
 * Preparing may suspend. The deck cancels it on replacement and checks the frame again before commit.
 */
internal interface PageOverlay {
    fun global(map: org.maplibre.android.maps.MapLibreMap, style: org.maplibre.android.maps.Style): () -> Unit = {}
    suspend fun prepare(frame: Frame, camera: BusinessCamera, surface: SampleSurface) = Unit
    fun draw(canvas: Canvas, view: MapLease, camera: BusinessCamera, surface: SampleSurface)
    fun tap(at: ScreenPoint, long: Boolean): Boolean
    fun release(view: MapLease) = Unit
}

internal class SampleArt(
    var dark: Boolean,
    val colors: RouteColors,
    val icon: Bitmap,
    val page: PageOverlay? = null,
    val example: MapExample? = null,
) {
    val overviewPaper get() = if (dark) "#17252C" else "#E8EFEF"
    val streetPaper get() = if (dark) 0xff29271f.toInt() else 0xfff3ecdb.toInt()
    val road get() = if (dark) 0xff484f50.toInt() else 0xfffefefd.toInt()
    val ink get() = if (dark) 0xffe5ede9.toInt() else 0xff28413f.toInt()
}

/** Implemented only by the isolated sample. Runtime maps always receive their own page overlay. */
internal interface MapExample {
    fun coverage(): ViewportCoverage
    fun street(context: Context, art: SampleArt, events: SurfaceEvents, slow: Boolean): SampleSurface
    fun global(style: org.maplibre.android.maps.Style, art: SampleArt, online: Boolean)
    fun native(map: com.baidu.mapapi.map.BaiduMap, art: SampleArt, density: Float,
        display: (GeoPoint) -> com.baidu.mapapi.model.LatLng): () -> Unit
    fun draw(canvas: Canvas, surface: SampleSurface, density: Float, caption: Paint,
        online: Boolean, global: Boolean): ScreenPoint?
}
