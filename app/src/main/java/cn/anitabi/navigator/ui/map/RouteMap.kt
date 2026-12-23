package cn.anitabi.navigator.ui.map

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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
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

private fun PaddingValues.toPx(density: Density, direction: LayoutDirection) = with(density) {
    MapInsetsPx(
        left = calculateLeftPadding(direction).roundToPx(),
        top = calculateTopPadding().roundToPx(),
        right = calculateRightPadding(direction).roundToPx(),
        bottom = calculateBottomPadding().roundToPx(),
    )
}

/** More than any system bar or cutout takes. Only a card does, and it is no part of the padding before it stands still. */
private val LEAST_CARD = 64.dp

private fun PaddingValues.hasCard(direction: LayoutDirection): Boolean =
    maxOf(calculateLeftPadding(direction), calculateRightPadding(direction), calculateBottomPadding()) >= LEAST_CARD

/** Room kept around the places of a frame, so that no marker is cut off by an edge. */
private val FRAME_MARGINS = PaddingValues(48.dp)

/** The map behind a route map, as far as it exists by now. */
@Stable
private class LiveRouteMap {
    var map by mutableStateOf<MapLibreMap?>(null)
        private set
    var style by mutableStateOf<Style?>(null)
    var viewport by mutableStateOf(IntSize.Zero)

    fun start(ready: MapLibreMap) {
        ready.uiSettings.isRotateGesturesEnabled = false
        ready.uiSettings.isTiltGesturesEnabled = false
        map = ready
    }

    fun stop() {
        map = null
        style = null
    }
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
    val live = remember { LiveRouteMap() }
    val session = remember(live.map) { live.map?.let { RouteMapSession(MapLibreRouteCamera(it)) } }
    MapLibreMapView(
        darkTheme = LocalAppColors.current.isDark,
        modifier = modifier.onSecondFinger(onMovedByUser),
        onMapReady = live::start,
        onStyleLoaded = { _, loaded -> live.style = loaded },
        onUnavailable = live::stop,
        onViewportSizeChanged = { width, height -> live.viewport = IntSize(width, height) },
        isPlaced = session?.isPlaced == true,
    )
    DrawnRoute(live.style, content, guidance?.legIndex)

    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    // The map runs under the status bar; keep the fitted route below it.
    val statusTop = WindowInsets.statusBars.getTop(density)
    val room = RouteRoom(live.viewport, padding.toPx(density, direction).let { it.copy(top = maxOf(it.top, statusTop)) })
    val isCardAtRest = padding.hasCard(direction)
    val margins = FRAME_MARGINS.toPx(density, direction)
    val ahead = guidance?.overviewLegs ?: IntRange.EMPTY
    val overview = remember(content, ahead, margins) { content.overview(ahead, margins) }
    if (guidance == null) {
        RouteCameraEffects(session, room, isCardAtRest, overview)
    } else {
        val location = rememberLocationGlide(guidance.location).shown
        val heading = rememberUserHeading(guidance)
        GuidedUser(live.style, content, guidance, location, heading)
        RouteCameraEffects(session, room, isCardAtRest, guidance.aim(overview), location, heading)
        MapMoves(live.map, onMovedByUser, onBearing)
    }
}

/** The legs and stops, drawn again on every new style, which comes without them. */
@Composable
private fun DrawnRoute(style: Style?, content: RouteMapContent, legUnderWay: Int?) {
    val density = LocalDensity.current
    val colors = routeColors()
    val stopIcons = remember(content.stops.size, content.numbered, content.firstNumber, colors, density) {
        List(content.stops.size) { index ->
            stopBitmap((content.firstNumber + index).takeIf { content.numbered }, density, colors)
        }
    }
    LaunchedEffect(style, content, colors, stopIcons, legUnderWay) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        runCatching { drawRoute(loaded, content, colors, stopIcons, legUnderWay) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
    }
}

/** Draws the user's dot with its arrow, and how much of the leg under way is behind them. */
@Composable
private fun GuidedUser(
    style: Style?,
    content: RouteMapContent,
    guidance: MapGuidance,
    location: State<GeoPoint?>,
    heading: State<Float?>,
) {
    val dark = LocalAppColors.current.isDark
    val density = LocalDensity.current.density
    val haloMeters = rememberAccuracyHaloMeters(guidance.accuracyMeters.takeIf { guidance.location != null })
    LaunchedEffect(style, content, guidance.legIndex, guidance.position) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        runCatching { drawLegUnderWay(loaded, content, guidance.legIndex, guidance.position) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
    }
    LaunchedEffect(style, guidance.isApproximate, dark, density) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        runCatching { addUserImages(loaded, density, dark) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
        val haloColor = discoveryUserLocationColor(dark)
        // Read here, not in composition: the point and the heading change on every frame.
        snapshotFlow { Triple(location.value, heading.value, haloMeters.value) }.collect { (point, facing, radius) ->
            runCatching { drawUser(loaded, point, facing, guidance.isApproximate, radius, haloColor) }
                .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
        }
    }
}

/**
 * Tells when a second finger comes down on the map: a tap with two fingers zooms out without a drag
 * or a pinch. The map's own word for it gets lost while the camera follows, see [MapMoves].
 */
@Composable
private fun Modifier.onSecondFinger(action: () -> Unit): Modifier {
    val latest by rememberUpdatedState(action)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                // Looked at on its way to the map, which gets it all the same.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.changes.count { it.pressed } > 1) latest()
            }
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
        // A double tap moves the camera and nothing else tells of it. A camera that follows is always
        // moving, so there the start of a movement gets lost and the gestures have to be listened to.
        val starts = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) moved()
        }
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
        map.addOnCameraMoveStartedListener(starts)
        map.addOnMoveListener(drags)
        map.addOnScaleListener(pinches)
        map.addOnCameraMoveListener(turns)
        onDispose {
            map.removeOnCameraMoveStartedListener(starts)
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
