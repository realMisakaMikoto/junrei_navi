package cn.anitabi.navigator.ui.map

import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.RouteEndpoints
import cn.anitabi.navigator.core.model.endpoints
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.placesInOrder
import cn.anitabi.navigator.core.model.requiresBaiduTiles
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.MapPill
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.home.MapControlAreas
import cn.anitabi.navigator.ui.discovery.map.discoveryUserLocationColor
import cn.anitabi.navigator.ui.navigation.TripPaints
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

private const val LOG_TAG = "RouteMap"

/**
 * What a route map draws: numbered stops in order and, once a route exists, its legs.
 * Built only through [routeMapContent], [tripMapContent] or [stopsMapContent]; a plan whose geometry is not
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
    val endpoints: RouteEndpoints = RouteEndpoints(),
) {
    val numbers = if (numbered) endpoints.numbers(stops, firstNumber) else List(stops.size) { null }
    /** The colours of the rides, worked out once and not on every step of the user. */
    val paints: TripPaints by lazy { TripPaints(legs) }
    val hasBaiduLeg = legs.any { it.requiresBaiduTiles }
}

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
            endpoints = plan.schedule.endpoints(),
        )
    }

/**
 * As [routeMapContent], for a trip whose list tells all its places. The ones reached before a route
 * was planned again are in no order any more, and would otherwise be missing from the map alone.
 */
internal fun tripMapContent(plan: TourPlan, completedIds: Set<String>): RouteMapContent? =
    routeMapContent(plan, completedIds)?.copy(stops = plan.placesInOrder(completedIds), firstNumber = 1)

/**
 * A new route is planned only for the stops still ahead, so the reached ones drop out of the
 * order. They keep their numbers: the first stop in the order comes after them.
 */
internal fun firstStopNumber(plan: TourPlan, completedIds: Set<String>): Int {
    if (completedIds.isEmpty()) return 1
    val inOrder = plan.orderedPoints.mapTo(HashSet(), PilgrimagePoint::id)
    val endpoints = plan.schedule.endpoints()
    return 1 + plan.selectedPoints.count { it.id in completedIds && it.id !in inOrder && endpoints.label(it.id) == null }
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

/** The room for a route map of size [viewport]. It runs under the status bar, but a route has to stay below that. */
@Composable
private fun routeRoom(viewport: IntSize, padding: PaddingValues): RouteRoom {
    val density = LocalDensity.current
    val insets = padding.toPx(density, LocalLayoutDirection.current)
    val leastCard = with(density) { LEAST_CARD.roundToPx() }
    return RouteRoom(
        viewport,
        insets.copy(top = maxOf(insets.top, WindowInsets.statusBars.getTop(density))),
        isCardAtRest = maxOf(insets.left, insets.right, insets.bottom) >= leastCard,
    )
}

/** Room kept around the places of a frame, so that no marker is cut off by an edge. */
internal val FRAME_MARGIN = 48.dp

/** The map behind a route map, as far as it exists by now. */
@Stable
private class LiveRouteMap {
    var map by mutableStateOf<MapLibreMap?>(null)
        private set
    var style by mutableStateOf<Style?>(null)
    var camera by mutableStateOf<RoutePose?>(null)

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
 * changes, until the user moves it to look closer; a button then brings the whole of it back.
 * What they have moved it to is not lost when the phone is turned, although that makes a new map.
 *
 * [guidance] adds the user and turns the map into one that guides: it follows the user until
 * they move it themselves, which [onMovedByUser] reports, and the caller has the buttons.
 * [onTouch] tells whether a finger is on the map, and [onBearing] how it is turned.
 */
@Composable
internal fun RouteMap(
    content: RouteMapContent?,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    guidance: MapGuidance? = null,
    onMovedByUser: () -> Unit = {},
    onTouch: (Boolean) -> Unit = {},
    onBearing: (Float) -> Unit = {},
    emptyCenter: GeoPoint? = null,
    onStopTap: ((List<String>) -> Unit)? = null,
    selectedStopId: String? = null,
    keepAboveCard: Boolean = false,
    creditObstacles: List<ScreenRect> = emptyList(),
    stopOverlay: (@Composable BoxScope.(StopProjection) -> Unit)? = null,
) {
    if (content == null) {
        UndrawableMessage(padding, modifier)
        return
    }
    val frame = rememberOverview(content, guidance)
    val overview = if (frame.places.isEmpty() && emptyCenter != null) frame.copy(places = listOf(emptyCenter)) else frame
    val look = rememberFreeLook(overview)
    val aim = guidance?.aim(overview) ?: look.aim
    val onMoved = if (guidance == null) look::moved else onMovedByUser
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val room = routeRoom(viewport, padding).copy(keepAboveCard = keepAboveCard)
    val last = rememberLastCamera(isMoved = aim is RouteAim.Leave)
    val location = if (guidance != null) rememberLocationGlide(guidance.location) else remember { mutableStateOf(null) }
    val heading = if (guidance != null) rememberUserHeading(guidance) else remember { mutableStateOf(null) }
    val overviewButton = remember { MapControlAreas() }
    val page = RoutePage(content, guidance, room, padding, last, stopOverlay != null, selectedStopId, location, heading,
        { viewport = it }, onMoved, onBearing, creditObstacles + overviewButton.onMap())

    Box(modifier.then(overviewButton.mapOrigin)) {
        val view = LocalRouteMapHost.current.render(page, Modifier.fillMaxSize().onFingers(onTouch, onMoved))
        if (!page.customStops && content.hasBaiduLeg && view?.baiduTiles != true && room.isOpen) {
            Surface(
                Modifier.align(Alignment.TopCenter).padding(padding).padding(top = Space.m),
                shape = MaterialTheme.shapes.medium,
                color = LocalAppColors.current.surface,
                shadowElevation = 2.dp,
            ) {
                Text(RouteMapCopy.BAIDU_TILES_REQUIRED, Modifier.padding(horizontal = Space.m, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium, color = LocalAppColors.current.ink)
            }
        }
        if (view?.session?.isPlaced == true) {
            if (view.stops != null) {
                if (stopOverlay != null) {
                    stopOverlay(view.stops)
                } else if (guidance != null && onStopTap != null && content.numbered) {
                    NavigationStopTaps(view.stops, content, onStopTap)
                }
            }
            if (guidance == null) ShowAllPill(look, hasRoute = content.legs.isNotEmpty(), room, padding, overviewButton)
        }
        RouteCameraEffects(view?.session, room, aim, location, heading)
    }
}

internal object MapLibreRouteHost : RouteMapHost {
    @Composable
    override fun render(page: RoutePage, modifier: Modifier): RouteView? {
        val context = LocalContext.current
        var software by remember(context) { mutableStateOf(!MapLibreRuntime.isRendererSupported(context)) }
        if (software) return flatRouteMap(page, modifier)
        val live = remember { LiveRouteMap() }
        val session = remember(live.map) {
            live.map?.let { RouteMapSession(MapLibreRouteCamera(it), left = page.last.position) }
        }
        val stops = remember(live.map) { live.map?.let(::MapLibreStops) }
        MapLibreMapView(
            darkTheme = LocalAppColors.current.isDark,
            modifier = modifier,
            onMapReady = live::start,
            onStyleLoaded = { _, loaded -> live.style = loaded },
            onUnavailable = { live.stop(); software = true },
            onViewportSizeChanged = { width, height -> page.onSize(IntSize(width, height)) },
            isPlaced = session?.isPlaced == true,
            messagePadding = page.padding,
            creditObstacles = page.creditObstacles,
            markers = {
                if (stops != null && (!page.customStops || page.guidance != null)) {
                    val markers = rememberRouteMarkers(page)
                    Canvas(Modifier.fillMaxSize()) {
                        val bearing = live.camera?.bearing?.toFloat() ?: 0f
                        markers.draw(drawContext.canvas.nativeCanvas, stops, page, bearing)
                    }
                }
            },
        )
        if (!page.customStops) DrawnRoute(live.style, page.content, page.guidance?.legIndex)
        MapMoves(live.map, page.onMoved) {
            live.camera = it
            page.movedTo(it, session?.isPlaced == true)
        }
        page.guidance?.let { GuidedUser(live.style, page.content, it, page.location) }
        return session?.let { RouteView(it, stops.takeIf { live.style != null }) }
    }
}

/** The frame around the way that is left, or around the whole route where nobody is guided. */
@Composable
private fun rememberOverview(content: RouteMapContent, guidance: MapGuidance?): RouteAim.Frame {
    val margins = (guidance?.overviewMargins ?: PaddingValues(FRAME_MARGIN)).toPx(LocalDensity.current, LocalLayoutDirection.current)
    val ahead = guidance?.overviewLegs ?: IntRange.EMPTY
    return remember(content, ahead, margins) { content.overview(ahead, margins) }
}

/** The map's own credit stands at the start of the edge above the card. */
private val PILL_START = 44.dp

/** Brings the whole route back on a map without other buttons, once the user has moved the map. */
@Composable
private fun BoxScope.ShowAllPill(look: FreeLook, hasRoute: Boolean, room: RouteRoom, padding: PaddingValues, area: MapControlAreas) {
    val start = padding.calculateStartPadding(LocalLayoutDirection.current)
    // The padding changes when the card has come to rest, and the pill then goes after it.
    val bottom by animateDpAsState(padding.calculateBottomPadding(), Motion.spatial(), label = "pill")
    AnimatedVisibility(
        look.isMoved && room.isOpen,
        Modifier.align(Alignment.BottomStart).padding(start = start, bottom = bottom.coerceAtLeast(0.dp)),
        enter = Motion.popIn,
        exit = Motion.popOut,
    ) {
        MapPill(
            if (hasRoute) GuidanceCopy.OVERVIEW else RouteMapCopy.ALL_PLACES,
            Icons.Rounded.ZoomOutMap,
            look::showAll,
            Modifier.padding(start = PILL_START, top = Space.m, end = Space.m, bottom = Space.m)
                .onGloballyPositioned(area.reserve("overview")),
        )
    }
}

/** The legs are drawn again on every new style. Markers stay above the native view. */
@Composable
private fun DrawnRoute(style: Style?, content: RouteMapContent, legUnderWay: Int?) {
    val colors = routeColors()
    LaunchedEffect(style, content, colors, legUnderWay) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        runCatching { drawRoute(loaded, content, colors, emptyList(), legUnderWay) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
    }
}

/** Keeps the accuracy disc and the passed segment on the route. */
@Composable
private fun GuidedUser(
    style: Style?,
    content: RouteMapContent,
    guidance: MapGuidance,
    location: State<GeoPoint?>,
) {
    val dark = LocalAppColors.current.isDark
    val colors = routeColors()
    val haloMeters = rememberAccuracyHaloMeters(guidance.accuracyMeters.takeIf { guidance.location != null })
    LaunchedEffect(style, content, colors, guidance.legIndex, guidance.position) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        runCatching { drawLegUnderWay(loaded, content, colors, guidance.legIndex, guidance.position) }
            .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
    }
    LaunchedEffect(style, dark, location) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        val haloColor = discoveryUserLocationColor(dark)
        snapshotFlow { location.value to haloMeters.value }.collect { (point, radius) ->
            runCatching { drawUserAccuracy(loaded, point, radius, haloColor) }
                .onFailure { Log.w(LOG_TAG, "DRAW failed (${it.javaClass.name})") }
        }
    }
}

/**
 * Tells in [onTouch] when the first finger comes down on the map and when the last one has left it, and
 * when a [second one][onSecond] comes down: a tap with two fingers zooms out without a drag or a pinch.
 * The map's own word for that gets lost while the camera follows, see [MapMoves].
 */
@Composable
internal fun Modifier.onFingers(onTouch: (Boolean) -> Unit, onSecond: () -> Unit = {}): Modifier {
    val touched by rememberUpdatedState(onTouch)
    val second by rememberUpdatedState(onSecond)
    return pointerInput(Unit) {
        var isTouched = false
        try {
            awaitPointerEventScope {
                while (true) {
                    // Looked at on its way to the map, which gets it all the same.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val fingers = event.changes.count { it.pressed }
                    if (isTouched != fingers > 0) {
                        isTouched = fingers > 0
                        touched(isTouched)
                    }
                    if (event.type == PointerEventType.Press && fingers > 1) second()
                }
            }
        } finally {
            // Nobody would tell of the finger leaving any more.
            if (isTouched) touched(false)
        }
    }
}

/** Tells when a finger moves the map, and where the map looks whenever that changes. */
@Composable
private fun MapMoves(map: MapLibreMap?, onMovedByUser: () -> Unit, onCamera: (RoutePose) -> Unit) {
    val moved by rememberUpdatedState(onMovedByUser)
    val looksAt by rememberUpdatedState(onCamera)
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
        val moves = MapLibreMap.OnCameraMoveListener { map.cameraPosition.routePose()?.let(looksAt) }
        map.addOnCameraMoveStartedListener(starts)
        map.addOnMoveListener(drags)
        map.addOnScaleListener(pinches)
        map.addOnCameraMoveListener(moves)
        onDispose {
            map.removeOnCameraMoveStartedListener(starts)
            map.removeOnMoveListener(drags)
            map.removeOnScaleListener(pinches)
            map.removeOnCameraMoveListener(moves)
        }
    }
}

/** Trying again would not help: it is the route that does not fit the map. */
@Composable
private fun UndrawableMessage(padding: PaddingValues, modifier: Modifier) = MapMessage(padding, modifier) {
    Text(
        RouteMapCopy.UNAVAILABLE,
        style = MaterialTheme.typography.bodyLarge,
        color = LocalAppColors.current.inkMuted,
        textAlign = TextAlign.Center,
    )
}
