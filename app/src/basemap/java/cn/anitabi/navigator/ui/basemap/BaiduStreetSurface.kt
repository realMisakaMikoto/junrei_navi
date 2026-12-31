package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.graphics.Point
import androidx.core.view.doOnLayout
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import com.baidu.mapapi.map.BaiduMapOptions
import com.baidu.mapapi.map.BitmapDescriptorFactory
import com.baidu.mapapi.map.LogoPosition
import com.baidu.mapapi.map.MapStatus
import com.baidu.mapapi.map.MapStatusUpdateFactory
import com.baidu.mapapi.map.MarkerOptions
import com.baidu.mapapi.map.PolylineOptions
import com.baidu.mapapi.map.TextureMapView
import com.baidu.mapapi.model.LatLng
import com.baidu.mapapi.model.LatLngBounds
import com.baidu.mapapi.utils.CoordinateConverter
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * No implementation is shipped. A real trial needs its own reviewed coverage, billing controls and a
 * device-measured zoom curve. Neither the simulated viewport nor a key can supply that authority.
 */
internal interface ReviewedTrial {
    val geometry: ViewportCoverage
    val margins: Margins
    val limits: Pair<GeoPoint, GeoPoint>
    val access: Access
    val globalRights: GlobalRights
    val globalToken: ApiKey?
    fun measuredZoom(metresPerPixel: Double, layout: MapLayout): Float?
    fun permits(snapshot: CameraSnapshot, zoom: Float, anchor: ScreenPoint): Boolean
}

/** This check must run even before shared SDK authentication, and again after it returns. */
internal fun ReviewedTrial.initialZoom(snapshot: CameraSnapshot): Float {
    val rights = access
    check(rights.enabled && rights.consent == true && rights.channelAllowed && rights.keyBound &&
        rights.requestsBounded && rights.online && !rights.hasMaps && rights.sdkAvailable &&
        snapshot.scene != Scene.PICK_EMPTY && snapshot.scene in rights.scenes)
    check(snapshot.camera.position.bearing == 0f && snapshot.camera.flat)
    val zoom = requireNotNull(measuredZoom(snapshot.metresPerPixel, snapshot.camera.layout))
    check(zoom.isFinite() && permits(snapshot, zoom, snapshot.pixel))
    return zoom
}

/** Only WGS-84 control points enter this adapter. An SDK LatLng is already in its display CRS. */
@JvmInline
private value class BdDisplay(val value: LatLng)

internal class BaiduStreetSurface(
    context: Context,
    initial: CameraSnapshot,
    private val art: SampleArt,
    private val events: SurfaceEvents,
    private val trial: ReviewedTrial,
) : SampleSurface {
    private val controls = object : LinkedHashMap<GeoPoint, BdDisplay>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GeoPoint, BdDisplay>?) = size > 4096
    }

    private fun display(point: GeoPoint) = controls.getOrPut(point) {
        BdDisplay(requireNotNull(CoordinateConverter().from(CoordinateConverter.CoordType.GPS)
            .coord(LatLng(point.latitude, point.longitude)).convert()))
    }

    private fun status(snapshot: CameraSnapshot, zoom: Float, at: ScreenPoint): MapStatus {
        check(snapshot.camera.position.bearing == 0f && snapshot.camera.position.tilt == 0f)
        check(zoom.isFinite() && trial.permits(snapshot, zoom, at))
        return MapStatus.Builder().target(display(snapshot.anchor).value)
            .targetScreen(Point(at.x.roundToInt(), at.y.roundToInt())).zoom(zoom)
            .rotate(0f).overlook(0f).build()
    }

    private var anchor = initial.pixel
    private var zoom = trial.initialZoom(initial)
    private var requested = status(initial, zoom, anchor)
    override val view = TextureMapView(context, BaiduMapOptions().mapStatus(requested)
        .compassEnabled(false).scrollGesturesEnabled(false).rotateGesturesEnabled(false)
        .zoomGesturesEnabled(false).overlookingGesturesEnabled(false)
        .scaleControlEnabled(false).zoomControlsEnabled(false).logoPosition(LogoPosition.logoPostionleftTop))
    private val map = view.map
    private val icon = if (art.page == null) BitmapDescriptorFactory.fromBitmap(art.icon) else null
    private var current: Frame? = null
    private var snapshot = initial
    private var loaded = false
    private var installed = false
    private var destroyed = false
    private var validData = false
    private var issued: Frame? = null

    init {
        map.uiSettings.setAllGesturesEnabled(false)
        map.setOnMapLoadedCallback {
            if (!destroyed && !loaded) runCatching {
                val (southWest, northEast) = trial.limits
                // Additional UI restraint only. This API cannot secure the constructor's first fetch.
                map.setMapStatusLimits(LatLngBounds.Builder().include(display(southWest).value)
                    .include(display(northEast).value).build())
                loaded = true
                install()
                send()
            }.onFailure { current?.let(events::failed) }
        }
        map.setOnMapRenderValidDataListener { valid, _, _ ->
            if (!destroyed) validData = valid
        }
        view.onResume()
    }

    private fun install() {
        if (art.page != null) {
            // The page's batch is installed after the SDK render callback, before the deck commits.
            installed = true
            return
        }
        SampleScene.walk.forEach { stroke ->
            checkNotNull(map.addOverlay(PolylineOptions().points(stroke.points.map { display(it).value })
                .color(art.colors.way).width(5f * snapshot.camera.layout.density).dottedLine(stroke.dotted)))
        }
        checkNotNull(map.addOverlay(MarkerOptions().position(display(SampleScene.stop.coordinate).value)
            .icon(requireNotNull(icon)).anchor(.5f, .5f)))
        installed = true
    }

    override fun apply(frame: Frame, snapshot: CameraSnapshot, correction: Alignment?) {
        if (correction == null) {
            anchor = snapshot.pixel
            zoom = trial.initialZoom(snapshot)
        } else {
            anchor = ScreenPoint(anchor.x + correction.dx, anchor.y + correction.dy)
            zoom += correction.zoomCorrection
        }
        requested = status(snapshot, zoom, anchor)
        current = frame
        issued = null
        this.snapshot = snapshot
        if (loaded) send()
    }

    private fun send() {
        val frame = current ?: return
        view.doOnLayout {
            if (destroyed || frame != current || !installed) return@doOnLayout
            val p = snapshot.camera.layout.padding
            map.setViewPadding(p.left, p.top, p.right, p.bottom)
            validData = false
            // The spelling below is the actual API of the pinned 9.0.4 AAR.
            map.setOnMapRenderCallbadk {
                if (issued == frame && current == frame && !destroyed && validData) {
                    val actual = map.mapStatus
                    val layout = snapshot.camera.layout
                    val matches = abs(actual.zoom - requested.zoom) < .02f &&
                        abs(actual.overlook) < .1f && abs(actual.rotate) < .1f &&
                        abs(actual.target.latitude - requested.target.latitude) < .00001 &&
                        abs(actual.target.longitude - requested.target.longitude) < .00001
                    if (matches && view.width == layout.width && view.height == layout.height) {
                        issued = null
                        events.rendered(frame, RenderProof(true, loaded, installed, true, true, snapshot.measure(::project)))
                    }
                }
            }
            check(trial.permits(snapshot, zoom, anchor))
            map.setMapStatus(MapStatusUpdateFactory.newMapStatus(requested))
            issued = frame
        }
    }

    override fun project(point: GeoPoint): ScreenPoint? =
        map.projection?.toScreenLocation(display(point).value)?.let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        issued = null
        current = null
        map.setOnMapLoadedCallback(null)
        map.setOnMapRenderCallbadk(null)
        map.setOnMapRenderValidDataListener(null)
        map.clear()
        controls.clear()
        icon?.recycle()
        view.onPause()
        view.onDestroy()
    }
}
