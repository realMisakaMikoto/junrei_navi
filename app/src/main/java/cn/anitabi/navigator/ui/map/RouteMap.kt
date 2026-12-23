package cn.anitabi.navigator.ui.map

import android.animation.ValueAnimator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.map.discoveryUserLocationColor
import kotlin.coroutines.cancellation.CancellationException
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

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
    /** The number of the first stop drawn; stops reached before a new route was planned come first. */
    val firstNumber: Int = 1,
    /** The places already reached. They matter least on the map, so where stops overlap they lie at the bottom. */
    val reachedIds: Set<String> = emptySet(),
)

/** A planned route, or null when its legs or coordinate system do not match the map. */
internal fun routeMapContent(plan: TourPlan, completedIds: Set<String> = emptySet()): RouteMapContent? =
    if (routeGeometryMismatch(plan) != null) {
        null
    } else {
        RouteMapContent(
            plan.orderedPoints,
            plan.legs,
            plan.mode == TravelMode.TRANSIT,
            firstNumber = firstStopNumber(plan, completedIds),
            reachedIds = completedIds,
        )
    }

/**
 * A new route is planned only for the stops still ahead, so the reached ones drop out of the
 * order. They keep their numbers: the first stop in the order comes after them.
 */
internal fun firstStopNumber(plan: TourPlan, completedIds: Set<String>): Int {
    if (completedIds.isEmpty()) return 1
    val inOrder = plan.orderedPoints.mapTo(HashSet(), PilgrimagePoint::id)
    return 1 + plan.selectedPoints.count { it.id in completedIds && it.id !in inOrder }
}

/** Stops before a route exists. Every place shares the one WGS-84 map. */
internal fun stopsMapContent(points: List<PilgrimagePoint>): RouteMapContent? =
    points.takeIf { it.isNotEmpty() }?.let { RouteMapContent(it, numbered = false) }

/** Map padding in pixels: the card on top of the map. */
@Immutable
internal data class MapInsetsPx(val left: Int, val top: Int, val right: Int, val bottom: Int)

private fun PaddingValues.toPx(density: Density, direction: LayoutDirection) = with(density) {
    MapInsetsPx(
        left = calculateLeftPadding(direction).roundToPx(),
        top = calculateTopPadding().roundToPx(),
        right = calculateRightPadding(direction).roundToPx(),
        bottom = calculateBottomPadding().roundToPx(),
    )
}

/**
 * One route map for planning, previews, saved trips and navigation.
 *
 * [padding] is the area covered by the card and by what floats at the top. It becomes the camera
 * padding, so fitted routes, the followed user and the attribution all stay in the part of the
 * map that is free. The map fits its content again when the content or the settled padding
 * changes.
 *
 * [guidance] adds the user and turns the map into one that guides: it follows the user until
 * they move it themselves, which [onMovedByUser] reports. [onBearing] tells how it is turned.
 */
@Composable
internal fun RouteMap(
    content: RouteMapContent?,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    guidance: MapGuidance? = null,
    onMovedByUser: () -> Unit = {},
    onBearing: (Float) -> Unit = {},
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
    val stopIcons = remember(content.stops.size, content.numbered, content.firstNumber, colors, density) {
        List(content.stops.size) { index ->
            stopBitmap((content.firstNumber + index).takeIf { content.numbered }, density, colors)
        }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    MapLibreMapView(
        darkTheme = LocalAppColors.current.isDark,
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

    LaunchedEffect(style, content, colors, stopIcons, guidance?.legIndex) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        runCatching { drawRoute(loaded, content, colors, stopIcons, guidance?.legIndex) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
    }
    val scene = map?.let { ready -> style?.let { RouteScene(ready, it, content, insets, viewport) } }
    if (guidance == null) {
        FitContent(scene)
    } else {
        val gliding = rememberLocationGlide(guidance.location).shown
        val heading = rememberUserHeading(guidance)
        GuidedUser(scene, guidance, gliding, heading)
        GuidedCamera(scene, guidance, gliding, heading)
        MapMoves(scene?.map, onMovedByUser, onBearing)
    }
}

/** The loaded map with what it shows and the room it has. */
private data class RouteScene(
    val map: MapLibreMap,
    val style: Style,
    val content: RouteMapContent,
    val insets: MapInsetsPx,
    val viewport: IntSize,
) {
    val hasSize: Boolean get() = viewport.width > 0 && viewport.height > 0
}

@Composable
private fun FitContent(scene: RouteScene?) {
    val margin = with(LocalDensity.current) { FIT_MARGIN.roundToPx() }
    LaunchedEffect(scene) {
        if (scene == null || !scene.hasSize) return@LaunchedEffect
        runCatching { fitCoordinates(scene, scene.content.cameraCoordinates(), margin) }
            .onFailure { Log.w(LOG_TAG, "CAMERA failed (${it.javaClass.name})") }
    }
}

/** Draws the user's dot with its arrow, and how much of the leg under way is behind them. */
@Composable
private fun GuidedUser(scene: RouteScene?, guidance: MapGuidance, location: State<GeoPoint?>, heading: State<Float?>) {
    val dark = LocalAppColors.current.isDark
    val density = LocalDensity.current.density
    val haloMeters = rememberAccuracyHaloMeters(guidance.accuracyMeters.takeIf { guidance.location != null })
    LaunchedEffect(scene?.style, scene?.content, guidance.legIndex, guidance.position) {
        if (scene == null || !scene.style.isFullyLoaded) return@LaunchedEffect
        runCatching { drawLegUnderWay(scene.style, scene.content, guidance.legIndex, guidance.position) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
    }
    LaunchedEffect(scene?.style, guidance.isApproximate, dark, density) {
        if (scene == null || !scene.style.isFullyLoaded) return@LaunchedEffect
        runCatching { addUserImages(scene.style, density, dark) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
        val haloColor = discoveryUserLocationColor(dark)
        // Read here, not in composition: the point and the heading change on every frame.
        snapshotFlow { Triple(location.value, heading.value, haloMeters.value) }.collect { (point, facing, radius) ->
            runCatching { drawUser(scene.style, point, facing, guidance.isApproximate, radius, haloColor) }
                .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
        }
    }
}

/** Points the camera at what [MapGuidance.view] asks for; a map the user moved is left alone. */
@Composable
private fun GuidedCamera(scene: RouteScene?, guidance: MapGuidance, location: State<GeoPoint?>, heading: State<Float?>) {
    val margin = with(LocalDensity.current) { FIT_MARGIN.roundToPx() }
    val view = guidance.view
    val isFollowing = view == GuidanceView.FOLLOW && guidance.location != null
    LaunchedEffect(scene, view, isFollowing, guidance.framing, guidance.overviewLegs) {
        if (scene == null || !scene.hasSize) return@LaunchedEffect
        scene.placeAttribution()
        // A double tap zooms without a drag, which would fight with a camera that keeps moving.
        scene.map.uiSettings.isDoubleTapGesturesEnabled = !isFollowing
        try {
            when {
                view == GuidanceView.FREE -> Unit
                isFollowing -> followUser(scene.map, guidance.framing, scene.insets, scene.viewport, location, heading)
                else -> fitCoordinates(scene, scene.content.overviewCoordinates(guidance), margin)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: RuntimeException) {
            Log.w(LOG_TAG, "CAMERA failed (${exception.javaClass.name})")
        }
    }
}

/** Tells when a finger moves the map, and how the map is turned. */
@Composable
private fun MapMoves(map: MapLibreMap?, onMovedByUser: () -> Unit, onBearing: (Float) -> Unit) {
    val moved by rememberUpdatedState(onMovedByUser)
    val turned by rememberUpdatedState(onBearing)
    DisposableEffect(map) {
        if (map == null) return@DisposableEffect onDispose {}
        // The gestures themselves are listened to: a camera that follows is always moving, so the
        // start of a movement says nothing about a finger.
        val drags = object : MapLibreMap.OnMoveListener {
            override fun onMoveBegin(detector: MoveGestureDetector) = moved()
            override fun onMove(detector: MoveGestureDetector) = Unit
            override fun onMoveEnd(detector: MoveGestureDetector) = Unit
        }
        val pinches = object : MapLibreMap.OnScaleListener {
            override fun onScaleBegin(detector: StandardScaleGestureDetector) = moved()
            override fun onScale(detector: StandardScaleGestureDetector) = Unit
            override fun onScaleEnd(detector: StandardScaleGestureDetector) = Unit
        }
        val turns = MapLibreMap.OnCameraMoveListener { turned(map.cameraPosition.bearing.toFloat()) }
        map.addOnMoveListener(drags)
        map.addOnScaleListener(pinches)
        map.addOnCameraMoveListener(turns)
        onDispose {
            map.removeOnMoveListener(drags)
            map.removeOnScaleListener(pinches)
            map.removeOnCameraMoveListener(turns)
        }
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

private val FIT_MARGIN = 48.dp

private fun RouteScene.placeAttribution() =
    map.uiSettings.setAttributionMargins(insets.left + ATTRIBUTION_MARGIN, 0, 0, insets.bottom + ATTRIBUTION_MARGIN)

/** Padding first, then the camera, so every camera update is computed against the padded region. */
private fun fitCoordinates(scene: RouteScene, coordinates: List<GeoPoint>, wantedMargin: Int) {
    val (map, _, _, insets, viewport) = scene
    val padding = doubleArrayOf(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
    scene.placeAttribution()
    val margin = fitMargin(viewport, insets, wantedMargin)
    if (margin == null) {
        map.moveCamera(CameraUpdateFactory.paddingTo(padding))
        return
    }
    if (coordinates.isEmpty()) return
    val (target, zoom) = if (coordinates.distinct().size == 1) {
        LatLng(coordinates.first().latitude, coordinates.first().longitude) to SINGLE_ZOOM
    } else {
        val fitted = map.getCameraForLatLngBounds(mapBounds(coordinates), intArrayOf(
            insets.left + margin, insets.top + margin, insets.right + margin, insets.bottom + margin,
        ), 0.0, 0.0) ?: return
        // The fitted target is the centre of the padded area, so the card padding keeps it there.
        fitted.target to fitted.zoom.coerceAtMost(MAX_ROUTE_ZOOM)
    }
    val camera = CameraPosition.Builder().target(target).zoom(zoom).bearing(0.0).tilt(0.0).padding(padding).build()
    val update = CameraUpdateFactory.newCameraPosition(camera)
    if (ValueAnimator.areAnimatorsEnabled()) map.easeCamera(update, CAMERA_MILLIS) else map.moveCamera(update)
}

/** MapLibre zoom levels: one less than the Google scale the rest of the app was tuned on. */
private const val SINGLE_ZOOM = 14.0

/** Two places across the street from each other still leave the streets around them on the map. */
private const val MAX_ROUTE_ZOOM = 17.0
private const val CAMERA_MILLIS = 450
private const val ATTRIBUTION_MARGIN = 8

/**
 * The room to keep around a route in the part of the map the card leaves free: [wanted], or less
 * where that part is low, as in a split screen, so that half of it is left for the route. Null when
 * the card leaves nothing worth fitting a route into.
 */
internal fun fitMargin(viewport: IntSize, insets: MapInsetsPx, wanted: Int): Int? {
    val width = viewport.width - insets.left - insets.right
    val height = viewport.height - insets.top - insets.bottom
    val margin = minOf(wanted, minOf(width, height) / 4)
    return margin.takeIf { it >= wanted / 8 && it > 0 }
}

private fun RouteMapContent.cameraCoordinates(): List<GeoPoint> =
    legs.flatMap { it.geometry.ifEmpty { listOf(it.from, it.to) } }
        .ifEmpty { stops.map { it.coordinate } }
        .withoutConsecutiveDuplicates()

/** The legs an overview is about, with the user, who may stand beside them. */
private fun RouteMapContent.overviewCoordinates(guidance: MapGuidance): List<GeoPoint> {
    val shown = legs.filterIndexed { index, _ -> index in guidance.overviewLegs }
    val way = copy(legs = shown.ifEmpty { legs }).cameraCoordinates()
    return way + listOfNotNull(guidance.location.takeIf { shown.isNotEmpty() })
}
