package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.view.Gravity
import android.view.View
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.discovery.map.MapLibreDiscoveryMapAdapter
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.ATTRIBUTION_TAG
import cn.anitabi.navigator.ui.map.MapLibreRuntime
import cn.anitabi.navigator.ui.map.MapViewSteps
import cn.anitabi.navigator.ui.map.MemoryShortage
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.drawRoute
import cn.anitabi.navigator.ui.map.nameItsSources
import kotlin.math.abs
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Native MapLibre texture, the app's route layers, and an entirely in-memory synthetic street style. */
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
            .logoEnabled(true).attributionEnabled(true)
        MapView(context, options).apply { onCreate(null) }
    }
    private val steps = MapViewSteps(view)
    private var destroyed = false
    private var map: MapLibreMap? = null
    private val memory = MemoryShortage { if (!destroyed && loaded) view.onLowMemory() }
    private var releaseLayers: (() -> Unit)? = null
    private var loaded = false
    private var command: Frame? = null
    private var snapshot = initial
    private var rendering: Frame? = null
    private var applied: Frame? = null
    private var adjusted = initial.camera
    private var requested = initial.nativeCamera()
    private val failed = MapView.OnDidFailLoadingMapListener { command?.let(events::failed) }
    private val start = MapView.OnWillStartRenderingFrameListener { rendering = applied }
    private val finish = MapView.OnDidFinishRenderingFrameListener { complete, _, _ ->
        val frame = rendering
        if (complete && frame != null && frame == command && frame == applied && loaded && !destroyed) {
            val pos = map?.cameraPosition
            val layout = snapshot.camera.layout
            val matches = pos != null && abs(pos.zoom - requested.zoom) < .01 && abs(pos.tilt) < .01 &&
                abs((pos.bearing - requested.bearing + 540.0).mod(360.0) - 180.0) < .1 &&
                pos.target?.distanceTo(requireNotNull(requested.target))?.let { it < 1.0 } == true
            if (matches && view.width == layout.width && view.height == layout.height) {
                applied = null
                events.rendered(frame, RenderProof(true, true, true, true, true, snapshot.measure(::project)))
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
                ready.uiSettings.setAttributionGravity(Gravity.BOTTOM or Gravity.START)
                if (trial == null) view.nameItsSources(ready) { command?.let(events::sources) }
                val json = if (trial == null) {
                    """{"version":8,"sources":{},"layers":[{"id":"paper","type":"background","paint":{"background-color":"${art.overviewPaper}"}}]}"""
                } else MapLibreRuntime.styleJson(context, art.dark, trial.globalToken)
                ready.setStyle(Style.Builder().fromJson(json)) { style ->
                    if (destroyed) return@setStyle
                    runCatching {
                        style.installSample()
                        releaseLayers = art.page?.global(ready, style)
                        loaded = true
                        send()
                    }.onFailure { command?.let(events::failed) }
                }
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
            ready.uiSettings.setAttributionMargins(inset.left + labelWidth + gap * 2, inset.top, inset.right, inset.bottom + gap)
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
        view.context.unregisterComponentCallbacks(memory)
        runCatching { releaseLayers?.invoke() }
        releaseLayers = null
        map = null
        view.removeOnDidFailLoadingMapListener(failed)
        view.removeOnWillStartRenderingFrameListener(start)
        view.removeOnDidFinishRenderingFrameListener(finish)
        steps.destroy()
    }

    private fun Style.installSample() {
        if (trial == null) {
            val features = SampleScene.blocks.map { road ->
                Feature.fromGeometry(LineString.fromLngLats(road.map { Point.fromLngLat(it.longitude, it.latitude) }))
            }
            addSource(GeoJsonSource("sample-streets", FeatureCollection.fromFeatures(features)))
            addLayer(LineLayer("sample-ways", "sample-streets").withProperties(
                PropertyFactory.lineColor(art.road), PropertyFactory.lineWidth(5f),
            ).apply { minZoom = 11f })
        }
        if (art.page != null) return
        val legs = SampleScene.walk.map { stroke ->
            TourLeg(stroke.points.first(), stroke.points.last(), TravelMode.WALK,
                if (stroke.dotted) emptyList() else stroke.points,
                emptyList(), 0.0, 0.0, "TEST_ONLY")
        }
        drawRoute(this, RouteMapContent(listOf(SampleScene.stop), legs), art.colors, listOf(art.icon), null)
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
