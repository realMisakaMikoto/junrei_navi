package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.view.Gravity
import android.view.View
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.MapLibreDiscoveryMapAdapter
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.ATTRIBUTION_TAG
import cn.anitabi.navigator.ui.map.MapLibreRuntime
import cn.anitabi.navigator.ui.map.MapViewSteps
import cn.anitabi.navigator.ui.map.MemoryShortage
import cn.anitabi.navigator.ui.map.StreetNames
import cn.anitabi.navigator.ui.map.nameItsSources
import kotlin.math.abs
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** Native MapLibre texture. Only the offline variant uses the paper background and synthetic streets. */
internal class GlobalSurface(
    context: Context,
    initial: CameraSnapshot,
    private val art: SampleArt,
    private val events: SurfaceEvents,
    private val trial: ReviewedTrial?,
) : SampleSurface {
    override val view: MapView = run {
        check(MapLibreRuntime.isRendererSupported(context))
        MapLibreRuntime.ensure(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true).camera(initial.nativeCamera()).compassEnabled(false)
            .rotateGesturesEnabled(false).scrollGesturesEnabled(false).zoomGesturesEnabled(false)
            .tiltGesturesEnabled(false).doubleTapGesturesEnabled(false).quickZoomGesturesEnabled(false)
            // The installed app has an accessible source strip that also credits Mapbox.
            .logoEnabled(art.example != null).attributionEnabled(true)
        MapView(context, options).apply { onCreate(null) }
    }
    private val steps = MapViewSteps(view)
    private var destroyed = false
    private var map: MapLibreMap? = null
    private val memory = MemoryShortage { if (!destroyed && loaded) view.onLowMemory() }
    private var releaseLayers: (() -> Unit)? = null
    private var names: StreetNames? = null
    private var loaded = false
    private var command: Frame? = null
    private var snapshot = initial
    private var rendering: Frame? = null
    private var applied: Frame? = null
    private var sampled: Frame? = null
    private var adjusted = initial.camera
    private var requested = initial.nativeCamera()
    private var styleVersion = 0L
    private fun matches(position: CameraPosition) =
        abs(position.zoom - requested.zoom) < .01 && abs(position.tilt) < .01 &&
            abs((position.bearing - requested.bearing + 540.0).mod(360.0) - 180.0) < .1 &&
            position.target?.distanceTo(requireNotNull(requested.target))?.let { it < 1.0 } == true

    // App controls and native accessibility can also reposition the global renderer. Read only
    // MapLibre's WGS-84 camera. No Baidu display point is ever interpreted as a GPS position.
    private val idle = MapLibreMap.OnCameraIdleListener {
        val frame = command
        val position = map?.cameraPosition
        val target = position?.target
        if (!destroyed && loaded && applied == null && frame != null && position != null && target != null &&
            !matches(position)) {
            events.globalCamera(frame, DiscoveryCameraPosition(GeoPoint(target.latitude, target.longitude),
                position.zoom.toFloat() + MapLibreDiscoveryMapAdapter.ZOOM_OFFSET, position.bearing.toFloat()))
        }
    }
    private val failed = MapView.OnDidFailLoadingMapListener { command?.let(events::failed) }
    private val start = MapView.OnWillStartRenderingFrameListener { rendering = applied }
    private val finish = MapView.OnDidFinishRenderingFrameListener { complete, _, _ ->
        val frame = rendering
        if (frame != null && frame == command && frame == applied && loaded && !destroyed && (complete || sampled != frame)) {
            val pos = map?.cameraPosition
            val layout = snapshot.camera.layout
            if (pos != null && matches(pos) && view.width == layout.width && view.height == layout.height) {
                val measurement = snapshot.measure(::project)
                if (complete) {
                    applied = null
                    events.rendered(frame, RenderProof(true, true, true, true, true, measurement))
                } else if (measurement?.acceptable == true) {
                    sampled = frame
                    if (view.isEnabled) events.globalPose(frame, measurement) else events.awaitingRender(frame)
                }
            }
        }
    }

    init {
        view.addOnDidFailLoadingMapListener(failed)
        view.addOnWillStartRenderingFrameListener(start)
        view.addOnDidFinishRenderingFrameListener(finish)
        steps.follow(Lifecycle.Event.ON_RESUME)
        view.context.registerComponentCallbacks(memory)
        view.getMapAsync { ready ->
            if (destroyed) return@getMapAsync
            runCatching {
                map = ready
                ready.uiSettings.setAllGesturesEnabled(false)
                ready.uiSettings.setLogoGravity(Gravity.BOTTOM or Gravity.START)
                ready.uiSettings.setAttributionGravity(
                    if (art.example == null) Gravity.TOP or Gravity.START else Gravity.BOTTOM or Gravity.START,
                )
                view.nameItsSources(ready) { command?.let(events::sources) }
                ready.addOnCameraIdleListener(idle)
                loadStyle()
            }.onFailure { command?.let(events::failed) }
        }
    }

    fun loadStyle() {
        val ready = map ?: return
        val revision = ++styleVersion
        applied = null
        rendering = null
        loaded = false
        names?.release()
        names = null
        releaseLayers?.invoke()
        releaseLayers = null
        val json = if (trial == null) {
            """{"version":8,"sources":{},"layers":[{"id":"paper","type":"background","paint":{"background-color":"${art.overviewPaper}"}}]}"""
        } else MapLibreRuntime.styleJson(view.context, art.dark, trial.globalToken)
        ready.setStyle(Style.Builder().fromJson(json)) { style ->
            if (destroyed || revision != styleVersion) return@setStyle
            runCatching {
                art.example?.global(style, art, trial != null)
                if (trial != null && style.getLayer("road-names") != null) {
                    names = StreetNames(view, ready, art.dark)
                }
                releaseLayers = art.page?.global(ready, style)
                loaded = true
                send()
            }.onFailure { command?.let(events::failed) }
        }
    }

    override fun apply(frame: Frame, snapshot: CameraSnapshot, correction: Alignment?) {
        command = frame
        this.snapshot = snapshot
        applied = null
        rendering = null
        adjusted = if (correction == null) snapshot.camera else {
            val actual = ScreenPoint(snapshot.pixel.x - correction.dx, snapshot.pixel.y - correction.dy)
            adjusted.move(actual, snapshot.pixel, correction.zoomCorrection)
        }
        requested = snapshot.copy(camera = adjusted).nativeCamera()
        if (loaded) send()
    }

    private fun send() {
        val frame = command ?: return
        view.doOnLayout {
            if (destroyed || frame != command || !loaded) return@doOnLayout
            val ready = map ?: return@doOnLayout
            val inset = snapshot.camera.layout.padding
            val gap = (8 * snapshot.camera.layout.density).toInt()
            ready.uiSettings.setLogoMargins(inset.left + gap, inset.top, inset.right, inset.bottom + gap)
            // Keep the source button beside the logo, away from edge gestures and the zoom column.
            val wordmark = view.findViewWithTag<View>("logoView")?.measuredWidth ?: 0
            val labelWidth = maxOf(wordmark, (96 * snapshot.camera.layout.density).toInt())
            if (art.example == null) {
                ready.uiSettings.setAttributionMargins(inset.left + gap, inset.top + gap, inset.right, inset.bottom)
            } else {
                ready.uiSettings.setAttributionMargins(inset.left + labelWidth + gap * 2, inset.top, inset.right, inset.bottom + gap)
            }
            ready.cameraPosition = requested
            applied = frame
            ready.triggerRepaint()
        }
    }

    override fun project(point: GeoPoint): ScreenPoint? = map?.projection?.toScreenLocation(
        LatLng(point.latitude, point.longitude),
    )?.let { ScreenPoint(it.x, it.y) }

    // The deck owns the gesture stream, so a confirmed tap must still reach the SDK's source control.
    override fun tapSource(point: ScreenPoint): Boolean {
        val control = view.findViewWithTag<View>(ATTRIBUTION_TAG) ?: return false
        if (!control.isShown || !control.isEnabled) return false
        if (point.x !in control.x..(control.x + control.width) ||
            point.y !in control.y..(control.y + control.height)) return false
        return control.performClick()
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        command = null
        names?.release()
        names = null
        view.context.unregisterComponentCallbacks(memory)
        runCatching { releaseLayers?.invoke() }
        releaseLayers = null
        map?.removeOnCameraIdleListener(idle)
        map = null
        view.removeOnDidFailLoadingMapListener(failed)
        view.removeOnWillStartRenderingFrameListener(start)
        view.removeOnDidFinishRenderingFrameListener(finish)
        steps.destroy()
    }
}

private fun CameraSnapshot.nativeCamera(): CameraPosition {
    val position = camera.position
    val p = camera.layout.padding
    return CameraPosition.Builder().target(LatLng(position.center.latitude, position.center.longitude))
        .zoom((position.zoom - MapLibreDiscoveryMapAdapter.ZOOM_OFFSET).toDouble())
        .bearing(position.bearing.toDouble()).tilt(0.0)
        .padding(p.left.toDouble(), p.top.toDouble(), p.right.toDouble(), p.bottom.toDouble()).build()
}
