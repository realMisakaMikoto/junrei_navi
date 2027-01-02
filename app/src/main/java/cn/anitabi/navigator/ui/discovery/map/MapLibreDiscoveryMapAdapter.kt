package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.navigation.normalizePhoneHeading
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.map.ACCURACY_HALO_OPACITY
import cn.anitabi.navigator.ui.map.LocalTileServer
import cn.anitabi.navigator.ui.map.MAX_FRAME_ZOOM
import cn.anitabi.navigator.ui.map.RingVertex
import cn.anitabi.navigator.ui.map.accuracyHalo
import cn.anitabi.navigator.ui.map.busiestLongitudeSpan
import cn.anitabi.navigator.ui.map.mapBounds
import cn.anitabi.navigator.ui.map.shortestLongitudeSpan
import com.google.gson.JsonArray
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circlePitchScale
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillAntialias
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOffset
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * Discovery on MapLibre. Coordinates are WGS-84 throughout, so display and source coordinates are
 * the same. Zoom crosses this boundary in Google's scale (a 256 dp world at zoom 0) because the
 * discovery logic, the saved cameras and the dot sizes were all tuned to it; MapLibre's own zoom is
 * one level lower for the same view.
 *
 * The map may change style at any time (a theme switch), which drops everything added at runtime,
 * so this adapter keeps its own markers and dot layers and reinstalls them in [attach].
 */
internal class MapLibreDiscoveryMapAdapter(
    private val map: MapLibreMap,
    private val pictureTap: (ScreenPoint, Boolean) -> Boolean = { _, _ -> false },
) : DiscoveryMapAdapter {
    private class MarkerEntry(val coordinate: GeoPoint, val imageId: String, val offset: FloatArray, val z: Float)
    private class DotEntry(val tileId: String, val zIndex: Float, val strokeColor: Int)
    private class UserEntry(val coordinate: GeoPoint, val imageId: String, val rotation: Float)
    private class HaloEntry(val center: GeoPoint?, val radiusMeters: Float, val color: Int)
    private class OutlineEntry(val rings: List<List<RingVertex>>, val color: Int, val paper: Int)

    private val handler = Handler(Looper.getMainLooper())
    private var style: Style? = null
    private val markers = LinkedHashMap<String, MarkerEntry>()
    private val markerImages = HashMap<String, Bitmap>()
    private val dots = ArrayList<DotEntry>()
    private var user: UserEntry? = null
    private var userImage: Pair<DiscoveryUserLocationStyle, Bitmap>? = null
    private var halo = HaloEntry(null, 0f, discoveryUserLocationColor(dark = false))
    private var outline: OutlineEntry? = null
    private var flushPosted = false
    private var layout: DiscoveryMapLayout? = null
    private var contentPadding = DoubleArray(4)
    private val removeListeners = ArrayList<() -> Unit>()

    /**
     * The style while it can take changes. Between two styles, as on a theme switch, it cannot, and
     * asking it would fail; [attach] then puts everything onto the new one.
     */
    private val readyStyle: Style? get() = style?.takeIf { it.isFullyLoaded }

    init {
        // This map is only ever looked at from above, and nothing on it would lay a tilted one flat again.
        map.uiSettings.isTiltGesturesEnabled = false
    }

    override val maxZoom: Float get() = map.maxZoomLevel.toFloat() + ZOOM_OFFSET
    override val minZoom: Float get() = map.minZoomLevel.toFloat() + ZOOM_OFFSET
    override val centresOnContent = true

    /** Installs this adapter's layers on a newly loaded style. */
    fun attachIfCurrent(owner: MapLibreMap, loaded: Style) {
        if (map === owner) attach(loaded)
    }

    fun attach(loaded: Style) {
        style = loaded
        // First, so the rings and the disc lie under every place and under the user's dot.
        installOutline(loaded)
        loaded.addSource(GeoJsonSource(USER_HALO_SOURCE))
        loaded.addLayer(FillLayer(USER_HALO_LAYER, USER_HALO_SOURCE).withProperties(fillOpacity(ACCURACY_HALO_OPACITY)))
        loaded.addSource(GeoJsonSource(MARKER_SOURCE))
        loaded.addLayer(SymbolLayer(MARKER_LAYER, MARKER_SOURCE).withProperties(
            iconImage(get("image")), iconOffset(get("offset")), symbolSortKey(get("z")),
            iconAllowOverlap(true), iconIgnorePlacement(true),
        ))
        loaded.addSource(GeoJsonSource(USER_SOURCE))
        loaded.addLayer(SymbolLayer(USER_LAYER, USER_SOURCE).withProperties(
            iconImage(get("image")), iconRotate(get("rotate")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
            iconAllowOverlap(true), iconIgnorePlacement(true),
        ))
        markerImages.forEach { (id, bitmap) -> loaded.addImage(id, bitmap) }
        userImage?.let { (_, bitmap) -> loaded.addImage(USER_IMAGE, bitmap) }
        dots.forEach { installDots(loaded, it) }
        flushMarkers()
        flushUser()
        flushHalo()
        flushOutline()
    }

    override fun displayCoordinate(id: String, source: GeoPoint): GeoPoint = source
    override fun trimCoordinates(ids: Set<String>) = Unit

    override fun project(displayCoordinate: GeoPoint): ScreenPoint =
        map.projection.toScreenLocation(displayCoordinate.latLng()).let { ScreenPoint(it.x, it.y) }

    override fun projector(): (GeoPoint) -> ScreenPoint {
        val projection = map.projection
        return { coordinate -> projection.toScreenLocation(coordinate.latLng()).let { ScreenPoint(it.x, it.y) } }
    }

    override fun bounds(): DiscoveryGeoBounds = map.projection.visibleRegion.latLngBounds.let {
        visibleGeoBounds(it.latitudeSouth, it.longitudeWest, it.latitudeNorth, it.longitudeEast)
    }

    override fun camera(): DiscoveryCameraPosition = map.cameraPosition.let {
        val target = it.target ?: LatLng(0.0, 0.0)
        DiscoveryCameraPosition(GeoPoint(target.latitude, target.longitude), it.zoom.toFloat() + ZOOM_OFFSET,
            it.bearing.toFloat(), it.tilt.toFloat())
    }

    /**
     * The camera looks at the centre of the content. When only the card has changed, that centre is
     * another place on the same picture, so the camera is told that place along with the new padding
     * and nothing on screen moves. A view of another size keeps the place it was looking at.
     */
    override fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int) {
        val content = padding.content(width, height)
        val sameSize = layout?.let { it.width == width && it.height == height } == true
        val centre = if (sameSize) map.projection.fromScreenLocation(PointF(content.center.x, content.center.y)) else null
        layout = DiscoveryMapLayout(padding, width, height)
        contentPadding = doubleArrayOf(content.left.toDouble(), content.top.toDouble(),
            (width - content.right).toDouble(), (height - content.bottom).toDouble())
        map.moveCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder(map.cameraPosition).target(centre ?: map.cameraPosition.target).padding(contentPadding).build(),
        ))
        // Attribution stays above the card, inside the part of the map left visible.
        val free = padding.free(width, height)
        map.uiSettings.setAttributionMargins(free.left.toInt() + ATTRIBUTION_MARGIN_PX, 0, 0,
            (height - free.bottom).toInt() + ATTRIBUTION_MARGIN_PX)
    }

    override fun listen(
        onIdle: () -> Unit,
        onMove: () -> Unit,
        onGesture: () -> Unit,
        onMarker: (String) -> Unit,
        onMapTap: (ScreenPoint) -> Unit,
    ) {
        val idle = MapLibreMap.OnCameraIdleListener { onIdle() }
        val started = MapLibreMap.OnCameraMoveStartedListener { reason ->
            onMove()
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onGesture()
        }
        val moving = MapLibreMap.OnCameraMoveListener { onMove() }
        val click = MapLibreMap.OnMapClickListener { latLng ->
            val screen = map.projection.toScreenLocation(latLng)
            if (pictureTap(ScreenPoint(screen.x, screen.y), false)) return@OnMapClickListener true
            val hit = if (markers.isEmpty()) null else runCatching { map.queryRenderedFeatures(screen, MARKER_LAYER) }.getOrNull()
                ?.firstNotNullOfOrNull { it.getStringProperty("id") }
            if (hit != null) onMarker(hit) else onMapTap(ScreenPoint(screen.x, screen.y))
            true
        }
        val longClick = MapLibreMap.OnMapLongClickListener { latLng ->
            val screen = map.projection.toScreenLocation(latLng)
            pictureTap(ScreenPoint(screen.x, screen.y), true)
        }
        map.addOnCameraIdleListener(idle)
        map.addOnCameraMoveStartedListener(started)
        map.addOnCameraMoveListener(moving)
        map.addOnMapClickListener(click)
        map.addOnMapLongClickListener(longClick)
        removeListeners += {
            map.removeOnCameraIdleListener(idle)
            map.removeOnCameraMoveStartedListener(started)
            map.removeOnCameraMoveListener(moving)
            map.removeOnMapClickListener(click)
            map.removeOnMapLongClickListener(longClick)
        }
    }

    override fun fromScreen(point: ScreenPoint): GeoPoint? =
        map.projection.fromScreenLocation(PointF(point.x, point.y))
            .takeIf { it.latitude.isFinite() && it.longitude.isFinite() }
            ?.let { GeoPoint(it.latitude, it.longitude.wrapLongitude()) }

    override fun addDotOverlay(source: DiscoveryDotSource, zIndex: Float, onTile: () -> Unit): DiscoveryDotOverlay {
        val entry = DotEntry(LocalTileServer.register({ x, y, zoom -> source.tile(x, y, zoom) }, onTile), zIndex, source.strokeColor)
        dots += entry
        readyStyle?.let { installDots(it, entry) }
        return DiscoveryDotOverlay {
            dots.remove(entry)
            readyStyle?.let { loaded ->
                runCatching { loaded.removeLayer(dotLayerId(entry)) }
                runCatching { loaded.removeSource(dotLayerId(entry)) }
            }
            LocalTileServer.unregister(entry.tileId)
        }
    }

    override fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean) {
        val imageId = "$MARKER_IMAGE_PREFIX$id"
        if (markerImages[imageId] !== icon.bitmap) {
            markerImages[imageId] = icon.bitmap
            readyStyle?.addImage(imageId, icon.bitmap)
        }
        markers[id] = MarkerEntry(coordinate, imageId, anchorOffset(icon), if (selected) 2f else 1f)
        scheduleFlush()
    }

    override fun remove(id: String) {
        val entry = markers.remove(id) ?: return
        markerImages.remove(entry.imageId)
        scheduleFlush()
        // The image goes once the source no longer names it.
        handler.post { if (entry.imageId !in markerImages) runCatching { readyStyle?.removeImage(entry.imageId) } }
    }

    override fun setUserLocation(
        displayCoordinate: GeoPoint?,
        headingDegrees: Float?,
        density: Float,
        dark: Boolean,
        approximate: Boolean,
    ) {
        if (displayCoordinate == null) {
            user = null
            flushUser()
            return
        }
        val heading = headingDegrees?.takeUnless { approximate }?.let(::normalizePhoneHeading)
        val look = DiscoveryUserLocationStyle(density, dark, heading != null, approximate)
        if (userImage?.first != look) {
            val bitmap = discoveryUserLocationArtwork(look).bitmap
            userImage = look to bitmap
            readyStyle?.addImage(USER_IMAGE, bitmap)
        }
        user = UserEntry(displayCoordinate, USER_IMAGE, heading ?: 0f)
        flushUser()
    }

    override fun setUserAccuracy(displayCoordinate: GeoPoint?, radiusMeters: Float, dark: Boolean) {
        halo = HaloEntry(displayCoordinate, radiusMeters, discoveryUserLocationColor(dark))
        flushHalo()
    }

    override fun setOutline(rings: List<List<RingVertex>>, colorArgb: Int?, dark: Boolean) {
        outline = colorArgb?.takeIf { rings.isNotEmpty() }?.let { OutlineEntry(rings, it, discoveryDotStrokeColor(dark)) }
        flushOutline()
    }

    /** A view kept from when this map could still be tilted comes back flat. */
    override fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit) {
        map.moveCamera(CameraUpdateFactory.newCameraPosition(
            cameraAt(position.center.latLng(), position.zoom, position.bearing.toDouble(), tilt = 0.0),
        ))
        onSettled()
    }

    override fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean, onSettled: () -> Unit) {
        if (!minimallyPan) map.moveCamera(CameraUpdateFactory.newCameraPosition(cameraAt(coordinate.latLng(), zoom)))
        scrollBy(focusPan(project(coordinate), content, minimallyPan))
        onSettled()
    }

    override fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit) {
        if (coordinates.isEmpty() || width <= 0 || height <= 0) return onSettled()
        if (coordinates.distinct().size == 1) {
            map.moveCamera(CameraUpdateFactory.newCameraPosition(cameraAt(coordinates.first().latLng(), SINGLE_POINT_ZOOM.coerceAtMost(maxZoom))))
            return onSettled()
        }
        val content = padding.content(width, height)
        val margin = minOf(content.right - content.left, content.bottom - content.top) * FIT_MARGIN_FRACTION
        val insets = intArrayOf(
            (content.left + margin).toInt(), (content.top + margin).toInt(),
            (width - content.right + margin).toInt(), (height - content.bottom + margin).toInt(),
        )
        val longitudes = coordinates.map { it.longitude }
        val shortest = shortestLongitudeSpan(longitudes)
        moveToFit(mapBounds(coordinates, shortest), insets)
        // The map stops zooming out once the world fills the view's height, so a phone shows only
        // about 200 degrees. Places that do not fit even the margins are framed where most of them are.
        val contentWidth = content.right - content.left
        if (shortest.width > longitudeWidth(contentWidth)) {
            moveToFit(mapBounds(coordinates, busiestLongitudeSpan(longitudes, longitudeWidth(contentWidth - 2 * margin))), insets)
        }
        onSettled()
    }

    /** Moves to the camera that fits [bounds] inside [insets]; the content padding keeps it centred. */
    private fun moveToFit(bounds: LatLngBounds, insets: IntArray) {
        val fitted = map.getCameraForLatLngBounds(bounds, insets, 0.0, 0.0) ?: return
        val target = fitted.target ?: return
        val zoom = fitted.zoom.coerceAtMost(MAX_FRAME_ZOOM).toFloat() + ZOOM_OFFSET
        map.moveCamera(CameraUpdateFactory.newCameraPosition(cameraAt(target, zoom, bearing = 0.0, tilt = 0.0)))
    }

    /** Degrees of longitude that [pixels] cover at the current zoom; a whole turn when unmeasurable. */
    private fun longitudeWidth(pixels: Float): Double {
        val camera = camera()
        val world = measuredWorldPixelsAtZoomZero(camera.center, camera.zoom, projector()) ?: return FULL_TURN_DEGREES
        return pixels / worldPixels(world, camera.zoom) * FULL_TURN_DEGREES
    }

    override fun resetBearing(onSettled: () -> Unit) {
        val current = map.cameraPosition
        map.moveCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder(current).bearing(0.0).tilt(0.0).padding(contentPadding).build(),
        ))
        onSettled()
    }

    override fun animate(center: GeoPoint, zoom: Float, durationMillis: Int, onFinish: () -> Unit, onCancel: () -> Unit) {
        val finished = onFinish
        val cancelled = onCancel
        map.easeCamera(CameraUpdateFactory.newCameraPosition(cameraAt(center.latLng(), zoom)), durationMillis,
            object : MapLibreMap.CancelableCallback {
                override fun onFinish() = finished()
                override fun onCancel() = cancelled()
            })
    }

    override fun nudge(coordinate: GeoPoint, content: ScreenRect, onSettled: () -> Unit) {
        scrollBy(focusPan(project(coordinate), content, minimallyPan = false))
        onSettled()
    }

    override fun snapshot(onReady: (Bitmap?) -> Unit) = map.snapshot { onReady(it) }

    override fun stop() = map.cancelTransitions()

    override fun close() {
        removeListeners.forEach { it() }
        removeListeners.clear()
        handler.removeCallbacksAndMessages(null)
        dots.forEach { LocalTileServer.unregister(it.tileId) }
        readyStyle?.let { loaded ->
            runCatching {
                dots.forEach { loaded.removeLayer(dotLayerId(it)); loaded.removeSource(dotLayerId(it)) }
                loaded.removeLayer(MARKER_LAYER)
                loaded.removeLayer(USER_LAYER)
                loaded.removeLayer(USER_HALO_LAYER)
                OUTLINE_LAYERS.forEach(loaded::removeLayer)
                loaded.removeSource(MARKER_SOURCE)
                loaded.removeSource(USER_SOURCE)
                loaded.removeSource(USER_HALO_SOURCE)
                loaded.removeSource(OUTLINE_SOURCE)
                loaded.removeSource(VEIL_SOURCE)
                markerImages.keys.forEach(loaded::removeImage)
                loaded.removeImage(USER_IMAGE)
            }
        }
        dots.clear()
        markers.clear()
        markerImages.clear()
        user = null
        userImage = null
        outline = null
        style = null
    }

    private fun installOutline(loaded: Style) {
        val fade = TransitionOptions(Motion.FADE_MILLIS.toLong(), 0)
        // Colours start out black, so only the opacity may fade.
        val atOnce = TransitionOptions(0, 0)
        loaded.addSource(GeoJsonSource(VEIL_SOURCE))
        loaded.addSource(GeoJsonSource(OUTLINE_SOURCE))
        loaded.addLayer(FillLayer(VEIL_LAYER, VEIL_SOURCE).apply {
            fillColorTransition = atOnce
            fillOpacityTransition = fade
            // The line covers the edge; smoothing it would only show the joints between tiles.
            setProperties(fillAntialias(false), fillOpacity(0f))
        })
        for ((id, width) in listOf(OUTLINE_CASING_LAYER to OUTLINE_CASING_DP, OUTLINE_LAYER to OUTLINE_LINE_DP)) {
            loaded.addLayer(LineLayer(id, OUTLINE_SOURCE).apply {
                lineColorTransition = atOnce
                lineOpacityTransition = fade
                // The round cap closes the gap where a ring ends at its own start.
                setProperties(
                    lineWidth(width), lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND), lineOpacity(0f),
                )
            })
        }
    }

    private fun installDots(loaded: Style, entry: DotEntry) {
        val id = dotLayerId(entry)
        val tiles = TileSet(TILEJSON_VERSION, LocalTileServer.urlTemplate(entry.tileId)).apply {
            setMinZoom(0f)
            setMaxZoom(MAX_DOT_TILE_ZOOM)
        }
        // Made in the app each time, so they must not push base map tiles out of the disk cache.
        loaded.addSource(VectorSource(id, tiles).apply { setVolatile(true) })
        // The map sizes the dots, not the tiles: a tile of another zoom, shown while a zoom is under
        // way, still has dots of the right size. Within a tile they draw in the tile's order.
        val dots = CircleLayer(id, id).withSourceLayer(DOT_TILE_LAYER).withProperties(
            circleColor(toColor(get(DOT_COLOR_PROPERTY))), circleStrokeColor(entry.strokeColor),
            circleRadius(dotSize(DOT_SMALL_RADIUS_DP, DOT_LARGE_RADIUS_DP)),
            circleStrokeWidth(dotSize(DOT_SMALL_STROKE_DP, DOT_LARGE_STROKE_DP)),
            circlePitchScale(Property.CIRCLE_PITCH_SCALE_VIEWPORT),
        )
        // At wider scales the viewport draws one counted marker for each group of nearby shots.
        dots.minZoom = INDIVIDUAL_DOT_ZOOM - ZOOM_OFFSET
        // Newer dot layers draw above older ones, and every dot layer under the markers.
        loaded.addLayerBelow(dots, MARKER_LAYER)
    }

    private fun scheduleFlush() {
        if (flushPosted) return
        flushPosted = true
        handler.post {
            flushPosted = false
            flushMarkers()
        }
    }

    private fun flushMarkers() {
        val source = readyStyle?.getSourceAs<GeoJsonSource>(MARKER_SOURCE) ?: return
        source.setGeoJson(FeatureCollection.fromFeatures(markers.map { (id, entry) ->
            Feature.fromGeometry(entry.coordinate.point()).apply {
                addStringProperty("id", id)
                addStringProperty("image", entry.imageId)
                addNumberProperty("z", entry.z)
                addProperty("offset", JsonArray().apply { add(entry.offset[0]); add(entry.offset[1]) })
            }
        }))
    }

    private fun flushUser() {
        val source = readyStyle?.getSourceAs<GeoJsonSource>(USER_SOURCE) ?: return
        val current = user
        source.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(current?.let {
            Feature.fromGeometry(it.coordinate.point()).apply {
                addStringProperty("image", it.imageId)
                addNumberProperty("rotate", it.rotation)
            }
        })))
    }

    private fun flushHalo() {
        val loaded = readyStyle ?: return
        val current = halo
        loaded.getLayerAs<FillLayer>(USER_HALO_LAYER)?.setProperties(fillColor(current.color))
        loaded.getSourceAs<GeoJsonSource>(USER_HALO_SOURCE)?.setGeoJson(accuracyHalo(current.center, current.radiusMeters))
    }

    private fun flushOutline() {
        val loaded = readyStyle ?: return
        val current = outline
        val veil = loaded.getLayerAs<FillLayer>(VEIL_LAYER)
        val casing = loaded.getLayerAs<LineLayer>(OUTLINE_CASING_LAYER)
        val line = loaded.getLayerAs<LineLayer>(OUTLINE_LAYER)
        if (current == null) {
            // The shapes stay for the fade; at zero the map skips these layers.
            veil?.setProperties(fillOpacity(0f))
            casing?.setProperties(lineOpacity(0f))
            line?.setProperties(lineOpacity(0f))
            return
        }
        loaded.getSourceAs<GeoJsonSource>(VEIL_SOURCE)?.setGeoJson(outlineVeil(current.rings))
        loaded.getSourceAs<GeoJsonSource>(OUTLINE_SOURCE)?.setGeoJson(outlineLines(current.rings))
        veil?.setProperties(fillColor(current.paper), fillOpacity(OUTLINE_VEIL_OPACITY))
        casing?.setProperties(lineColor(current.paper), lineOpacity(OUTLINE_CASING_OPACITY))
        line?.setProperties(lineColor(current.color), lineOpacity(1f))
    }

    /** Google-scale [zoom] to a MapLibre camera at [target], keeping the content padding. */
    private fun cameraAt(
        target: LatLng,
        zoom: Float,
        bearing: Double = map.cameraPosition.bearing,
        tilt: Double = map.cameraPosition.tilt,
    ): CameraPosition = CameraPosition.Builder().target(target).zoom((zoom - ZOOM_OFFSET).toDouble())
        .bearing(bearing).tilt(tilt).padding(contentPadding).build()

    /** Moves the camera by screen pixels, like Google's scrollBy: content shifts the other way. */
    private fun scrollBy(offset: ScreenPoint) {
        if (offset.x == 0f && offset.y == 0f) return
        val projection = map.projection
        val target = map.cameraPosition.target ?: return
        val centre = projection.toScreenLocation(target)
        val moved = projection.fromScreenLocation(PointF(centre.x + offset.x, centre.y + offset.y))
        if (!moved.latitude.isFinite() || !moved.longitude.isFinite()) return
        map.moveCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder(map.cameraPosition).target(moved).padding(contentPadding).build(),
        ))
    }

    internal companion object {
        /** MapLibre zoom is one level below the Google scale the discovery logic and saved cameras use. */
        const val ZOOM_OFFSET = 1f
        const val SINGLE_POINT_ZOOM = 16f
        const val FIT_MARGIN_FRACTION = .08f
        const val FULL_TURN_DEGREES = 360.0
        const val ATTRIBUTION_MARGIN_PX = 16
        const val MARKER_SOURCE = "discovery-markers"
        const val MARKER_LAYER = "discovery-markers"
        const val MARKER_IMAGE_PREFIX = "discovery-marker:"
        const val USER_SOURCE = "discovery-user"
        const val USER_LAYER = "discovery-user"
        const val USER_IMAGE = "discovery-user"
        const val USER_HALO_SOURCE = "discovery-user-halo"
        const val USER_HALO_LAYER = "discovery-user-halo"
        const val VEIL_SOURCE = "discovery-veil"
        const val VEIL_LAYER = "discovery-veil"
        const val OUTLINE_SOURCE = "discovery-outline"
        const val OUTLINE_CASING_LAYER = "discovery-outline-casing"
        const val OUTLINE_LAYER = "discovery-outline"
        val OUTLINE_LAYERS = listOf(VEIL_LAYER, OUTLINE_CASING_LAYER, OUTLINE_LAYER)
        const val TILEJSON_VERSION = "2.2.0"
        const val MAX_DOT_TILE_ZOOM = 22f

        private fun dotLayerId(entry: DotEntry) = "discovery-dots:${entry.tileId}"
    }
}

/** A dot size that follows [discoveryDotStyle] at every moment of a zoom, in logical pixels. */
private fun dotSize(smallDp: Float, largeDp: Float): Expression = interpolate(linear(), zoom(),
    stop(DOT_SMALL_ZOOM - MapLibreDiscoveryMapAdapter.ZOOM_OFFSET, smallDp),
    stop(DOT_LARGE_ZOOM - MapLibreDiscoveryMapAdapter.ZOOM_OFFSET, largeDp))

/** Icon offset in MapLibre's logical pixels that puts the bitmap's anchor on the coordinate. */
private fun anchorOffset(icon: DiscoveryMarkerBitmap): FloatArray {
    val ratio = icon.bitmap.density.takeIf { it > 0 }?.let { it.toFloat() / DisplayMetrics.DENSITY_DEFAULT } ?: 1f
    return floatArrayOf((.5f - icon.anchorX) * icon.bitmap.width / ratio, (.5f - icon.anchorY) * icon.bitmap.height / ratio)
}

private fun GeoPoint.latLng() = LatLng(latitude, longitude)

private fun GeoPoint.point(): Point = Point.fromLngLat(longitude, latitude)

private fun Double.wrapLongitude(): Double = ((this + 180.0).mod(360.0)) - 180.0
