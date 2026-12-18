package cn.anitabi.navigator.ui.map

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val LOG_TAG = "RouteMap"

/**
 * What a route map draws: numbered stops in order and, once a route exists, its legs.
 * Built only through [routeMapContent] or [stopsMapContent]; a plan whose geometry is not
 * WGS-84 is refused, so nothing drawn is ever offset from the base map.
 */
@Immutable
internal data class RouteMapContent(
    val stops: List<PilgrimagePoint>,
    val legs: List<TourLeg> = emptyList(),
    val transit: Boolean = false,
    /** Stops carry their visiting order only once a route exists; before that they are plain dots. */
    val numbered: Boolean = true,
)

/** A planned route, or null when its legs or coordinate system do not match the map. */
internal fun routeMapContent(plan: TourPlan): RouteMapContent? =
    if (routeGeometryMismatch(plan) != null) {
        null
    } else {
        RouteMapContent(plan.orderedPoints, plan.legs, plan.mode == TravelMode.TRANSIT)
    }

/** Stops before a route exists. Every place shares the one WGS-84 map. */
internal fun stopsMapContent(points: List<PilgrimagePoint>): RouteMapContent? =
    points.takeIf { it.isNotEmpty() }?.let { RouteMapContent(it, numbered = false) }

/** Map padding in pixels: the card on top of the map. */
@Immutable
private data class MapInsetsPx(val left: Int, val top: Int, val right: Int, val bottom: Int)

private fun PaddingValues.toPx(density: Density, direction: LayoutDirection) = with(density) {
    MapInsetsPx(
        left = calculateLeftPadding(direction).roundToPx(),
        top = calculateTopPadding().roundToPx(),
        right = calculateRightPadding(direction).roundToPx(),
        bottom = calculateBottomPadding().roundToPx(),
    )
}

/** Colors for one theme, as ARGB ints the map takes. */
@Immutable
private data class RouteColors(val line: Int, val walk: Int, val stopFill: Int, val stopText: Int)

@Composable
private fun routeColors(): RouteColors {
    val c = LocalAppColors.current
    return RouteColors(c.ink.toArgb(), c.inkMuted.toArgb(), c.ink.toArgb(), c.onInk.toArgb())
}

/**
 * One route map for planning, previews, saved trips and transit navigation.
 *
 * [padding] is the area covered by the card. It becomes the camera padding, so fitted routes,
 * the followed location and the attribution all stay in the part of the map the card leaves
 * free. The map fits its content again when the content or the settled padding changes.
 *
 * [approximateLocation] draws the location as a ring where it stands: it is old, or it only tells
 * which station the user is at.
 */
@Composable
internal fun RouteMap(
    content: RouteMapContent?,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    currentLocation: GeoPoint? = null,
    followCurrentLocation: Boolean = false,
    approximateLocation: Boolean = false,
    /** How exact [currentLocation] is, drawn as a disc around it; null draws none. */
    locationAccuracyMeters: Double? = null,
) {
    if (content == null) {
        RouteMapUnavailable(modifier)
        return
    }
    val density = LocalDensity.current
    // The map runs under the status bar; keep the fitted route below it.
    val statusTop = WindowInsets.statusBars.getTop(density)
    val insets = padding.toPx(density, LocalLayoutDirection.current).let { it.copy(top = maxOf(it.top, statusTop)) }
    val colors = routeColors()
    val dark = LocalAppColors.current.isDark
    val stopIcons = remember(content.stops.size, content.numbered, colors, density) {
        List(content.stops.size) { index -> stopBitmap((index + 1).takeIf { content.numbered }, density, colors) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val fitMargin = with(density) { 48.dp.roundToPx() }

    MapLibreMapView(
        darkTheme = dark,
        modifier = modifier,
        onMapReady = { ready ->
            ready.uiSettings.isRotateGesturesEnabled = false
            ready.uiSettings.isTiltGesturesEnabled = false
            map = ready
        },
        onStyleLoaded = { _, loaded -> style = loaded },
        onUnavailable = { map = null; style = null },
        onViewportSizeChanged = { width, height -> viewport = IntSize(width, height) },
    )

    val glide = rememberLocationGlide(currentLocation)
    val gliding = glide.shown
    val haloMeters = rememberAccuracyHaloMeters(locationAccuracyMeters.takeIf { currentLocation != null })
    val userColor = LocalAppColors.current.location.toArgb()
    LaunchedEffect(style, content, approximateLocation, colors, stopIcons, userColor) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        runCatching { drawRoute(loaded, content, colors, stopIcons, userColor) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
        // Read here, not in composition: the gliding point changes on every frame.
        snapshotFlow { gliding.value to haloMeters.value }.collect { (location, radius) ->
            runCatching { drawUser(loaded, location, approximateLocation, userColor, radius) }
                .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
        }
    }

    // Only a followed location moves the camera; a plain location update just redraws its dot.
    // The camera goes where the dot is gliding to, over the same time, so the dot stays in its middle.
    val followTarget = glide.goal.value.takeIf { followCurrentLocation }
    LaunchedEffect(map, style, insets, viewport, content.stops, content.legs, followTarget) {
        val ready = map ?: return@LaunchedEffect
        if (style == null || viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        runCatching { fitRoute(ready, content, insets, viewport, fitMargin, followTarget) }
            .onFailure { Log.w(LOG_TAG, "CAMERA failed (${it.javaClass.name})") }
    }
}

@Composable
private fun RouteMapUnavailable(modifier: Modifier) {
    val c = LocalAppColors.current
    Box(modifier.background(c.surfaceMuted), contentAlignment = Alignment.Center) {
        Text(
            RouteMapCopy.UNAVAILABLE,
            style = MaterialTheme.typography.bodyLarge,
            color = c.inkMuted,
            modifier = Modifier.padding(Space.xl),
        )
    }
}

private const val LINE_SOURCE = "route-lines"
private const val STOP_SOURCE = "route-stops"
private const val USER_SOURCE = "route-user"
private const val USER_HALO_SOURCE = "route-user-halo"
private const val USER_HALO_LAYER = "route-user-halo"
private const val LINE_LAYER = "route-line"
private const val WALK_LAYER = "route-walk"
private const val STOP_LAYER = "route-stop"
private const val USER_LAYER = "route-user"
private const val STOP_IMAGE_PREFIX = "route-stop:"
private const val PROPERTY_WALK = "walk"
private const val PROPERTY_IMAGE = "image"
private const val PROPERTY_ORDER = "order"
private const val USER_STROKE = 0xffffffff.toInt()

/** Replaces the route sources; a new style gets its layers first. */
private fun drawRoute(
    style: Style,
    content: RouteMapContent,
    colors: RouteColors,
    stopIcons: List<Bitmap>,
    userColor: Int,
) {
    ensureRouteLayers(style, userColor)
    style.getLayerAs<LineLayer>(LINE_LAYER)?.setProperties(PropertyFactory.lineColor(colors.line))
    style.getLayerAs<LineLayer>(WALK_LAYER)?.setProperties(PropertyFactory.lineColor(colors.walk))
    stopIcons.forEachIndexed { index, icon -> style.addImage("$STOP_IMAGE_PREFIX$index", icon) }

    val lines = content.legs.mapNotNull { leg ->
        val geometry = leg.geometry.ifEmpty { listOf(leg.from, leg.to) }.withoutConsecutiveDuplicates()
        if (geometry.size < 2) return@mapNotNull null
        Feature.fromGeometry(LineString.fromLngLats(geometry.map { it.point() })).apply {
            // Dots also where only the order is known, so that a straight line never passes for a route.
            addBooleanProperty(PROPERTY_WALK, leg.geometry.isEmpty() || content.transit && leg.mode == TravelMode.WALK)
        }
    }
    val stops = content.stops.mapIndexed { index, stop ->
        Feature.fromGeometry(stop.coordinate.point()).apply {
            addStringProperty(PROPERTY_IMAGE, "$STOP_IMAGE_PREFIX$index")
            addNumberProperty(PROPERTY_ORDER, index)
        }
    }
    style.getSourceAs<GeoJsonSource>(LINE_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(lines))
    style.getSourceAs<GeoJsonSource>(STOP_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(stops))
}

/** The user's dot, after [drawRoute] made its layer. A rough position swaps the colors: a ring, not a dot. */
private fun drawUser(style: Style, location: GeoPoint?, approximate: Boolean, userColor: Int, haloMeters: Float) {
    style.getSourceAs<GeoJsonSource>(USER_HALO_SOURCE)?.setGeoJson(accuracyHalo(location, haloMeters))
    style.getSourceAs<GeoJsonSource>(USER_SOURCE)?.setGeoJson(
        FeatureCollection.fromFeatures(listOfNotNull(location?.let { Feature.fromGeometry(it.point()) })),
    )
    style.getLayerAs<CircleLayer>(USER_LAYER)?.setProperties(
        PropertyFactory.circleColor(if (approximate) USER_STROKE else userColor),
        PropertyFactory.circleStrokeColor(if (approximate) userColor else USER_STROKE),
    )
}

private fun ensureRouteLayers(style: Style, userColor: Int) {
    if (style.getSource(LINE_SOURCE) != null) return
    style.addSource(GeoJsonSource(LINE_SOURCE))
    style.addSource(GeoJsonSource(STOP_SOURCE))
    style.addSource(GeoJsonSource(USER_SOURCE))
    style.addSource(GeoJsonSource(USER_HALO_SOURCE))
    // First, so the disc lies under the route, the stops and the user's dot.
    style.addLayer(
        FillLayer(USER_HALO_LAYER, USER_HALO_SOURCE).withProperties(
            PropertyFactory.fillColor(userColor),
            PropertyFactory.fillOpacity(ACCURACY_HALO_OPACITY),
        ),
    )
    style.addLayer(
        LineLayer(LINE_LAYER, LINE_SOURCE).withFilter(eq(get(PROPERTY_WALK), literal(false))).withProperties(
            PropertyFactory.lineWidth(4f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    // Round caps on zero-length dashes draw the walking legs as dots.
    style.addLayer(
        LineLayer(WALK_LAYER, LINE_SOURCE).withFilter(eq(get(PROPERTY_WALK), literal(true))).withProperties(
            PropertyFactory.lineWidth(3.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineDasharray(arrayOf(0f, 2f)),
        ),
    )
    style.addLayer(
        SymbolLayer(STOP_LAYER, STOP_SOURCE).withProperties(
            PropertyFactory.iconImage(get(PROPERTY_IMAGE)),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.symbolSortKey(get(PROPERTY_ORDER)),
        ),
    )
    style.addLayer(
        CircleLayer(USER_LAYER, USER_SOURCE).withProperties(
            PropertyFactory.circleRadius(7f),
            PropertyFactory.circleColor(userColor),
            PropertyFactory.circleStrokeWidth(2f),
            PropertyFactory.circleStrokeColor(USER_STROKE),
        ),
    )
}

/** Padding first, then the camera, so every camera update is computed against the padded region. */
private fun fitRoute(
    map: MapLibreMap,
    content: RouteMapContent,
    insets: MapInsetsPx,
    viewport: IntSize,
    fitMargin: Int,
    followTarget: GeoPoint?,
) {
    val padding = doubleArrayOf(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
    map.uiSettings.setAttributionMargins(insets.left + ATTRIBUTION_MARGIN, 0, 0, insets.bottom + ATTRIBUTION_MARGIN)
    if (paddedArea(viewport, insets, fitMargin) == null) {
        map.moveCamera(CameraUpdateFactory.paddingTo(padding))
        return
    }
    val target = followTarget?.let { it to FOLLOW_ZOOM } ?: content.cameraCoordinates().let { coordinates ->
        when {
            coordinates.isEmpty() -> null
            coordinates.distinct().size == 1 -> coordinates.first() to SINGLE_ZOOM
            else -> null
        }
    }
    val camera = if (target != null) {
        CameraPosition.Builder().target(target.first.latLng()).zoom(target.second).padding(padding).build()
    } else {
        val coordinates = content.cameraCoordinates()
        if (coordinates.isEmpty()) return
        val fitted = map.getCameraForLatLngBounds(mapBounds(coordinates), intArrayOf(
            insets.left + fitMargin, insets.top + fitMargin, insets.right + fitMargin, insets.bottom + fitMargin,
        ), 0.0, 0.0) ?: return
        // The fitted target is the centre of the padded area, so the card padding keeps it there.
        CameraPosition.Builder().target(fitted.target).zoom(fitted.zoom).bearing(0.0).tilt(0.0).padding(padding).build()
    }
    val update = CameraUpdateFactory.newCameraPosition(camera)
    when {
        !ValueAnimator.areAnimatorsEnabled() -> map.moveCamera(update)
        // Following keeps pace with the gliding dot: even speed, and there when the next position comes.
        followTarget != null -> map.easeCamera(update, LOCATION_GLIDE_MILLIS, false)
        else -> map.easeCamera(update, CAMERA_MILLIS)
    }
}

/** MapLibre zoom levels: one less than the Google scale the rest of the app was tuned on. */
private const val FOLLOW_ZOOM = 15.0
private const val SINGLE_ZOOM = 14.0
private const val CAMERA_MILLIS = 450
private const val ATTRIBUTION_MARGIN = 8

/** The part of the map the card leaves free, or null when it is too small to fit a route into. */
private fun paddedArea(viewport: IntSize, insets: MapInsetsPx, margin: Int): IntSize? {
    val width = viewport.width - insets.left - insets.right
    val height = viewport.height - insets.top - insets.bottom
    return if (width > margin * 3 && height > margin * 3) IntSize(width, height) else null
}

private fun RouteMapContent.cameraCoordinates(): List<GeoPoint> =
    legs.flatMap { it.geometry.ifEmpty { listOf(it.from, it.to) } }
        .ifEmpty { stops.map { it.coordinate } }
        .withoutConsecutiveDuplicates()

private fun <T> List<T>.withoutConsecutiveDuplicates(): List<T> =
    fold(ArrayList<T>(size)) { out, item -> if (out.lastOrNull() != item) out += item; out }

private fun GeoPoint.latLng() = LatLng(latitude, longitude)

private fun GeoPoint.point(): Point = Point.fromLngLat(longitude, latitude)

/** Round marker with the stop number (at least 14sp, follows the font size), or a small dot without one. */
private fun stopBitmap(number: Int?, density: Density, colors: RouteColors): Bitmap {
    val ring = 2f * density.density
    if (number == null) {
        val size = (14f * density.density + ring * 2).toInt()
        return createBitmap(size, size).also { bitmap ->
            val canvas = Canvas(bitmap)
            val center = size / 2f
            canvas.drawCircle(center, center, center, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopText })
            canvas.drawCircle(center, center, center - ring, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopFill })
        }
    }
    val textPx = 14f * density.density * density.fontScale
    val text = number.toString()
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.stopText
        textSize = textPx
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val diameter = maxOf(28f * density.density, textPaint.measureText(text) + 14f * density.density, textPx * 1.8f)
    val size = (diameter + ring * 2).toInt()
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    canvas.drawCircle(center, center, center, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopText })
    canvas.drawCircle(center, center, center - ring, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopFill })
    val baseline = center - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(text, center, baseline, textPaint)
    return bitmap
}
