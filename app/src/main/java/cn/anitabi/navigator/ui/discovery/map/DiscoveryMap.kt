package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import cn.anitabi.navigator.ui.map.rememberAccuracyHaloMeters
import cn.anitabi.navigator.ui.map.rememberLocationGlide
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.measure
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.map.MapLibreMapView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * dataVersion identifies the coordinate/member set, including which works are shown.
 * Detail-only changes may replace points without rebuilding the spatial index or the dot tiles.
 *
 * Every point is a dot drawn into map tiles, so none disappears while the map zooms. Only work
 * covers and highlighted places are native markers, which keeps their number small.
 */
@Composable
fun DiscoveryMap(
    dataVersion: String,
    points: List<DiscoveryMapPoint>,
    selectedIds: Set<String>,
    focusedPointId: String?,
    imagesEnabled: Boolean,
    darkTheme: Boolean,
    padding: DiscoveryMapPadding,
    cameraCommand: DiscoveryCameraCommand?,
    onVisibleIdsChanged: (Set<String>) -> Unit,
    onPointClick: (String) -> Unit,
    onOverlapClick: (List<String>) -> Unit,
    onCameraChanged: (DiscoveryCameraPosition) -> Unit,
    onManualMove: () -> Unit,
    onUnavailable: () -> Unit,
    modifier: Modifier = Modifier,
    onCameraCommandApplied: (Long, DiscoveryCameraPosition) -> Unit = { _, _ -> },
    imageRetryRevision: Int = 0,
    viewportToken: DiscoveryViewportToken? = null,
    onViewportInvalidated: (DiscoveryViewportInvalidation) -> Unit = {},
    onViewportCalculated: (DiscoveryViewportToken, Set<String>) -> Boolean = { _, _ -> false },
    userLocation: GeoPoint? = null,
    userHeading: Float? = null,
    /** [userLocation] only says roughly where the user is: it is coarse, or it could not be renewed. */
    userLocationApproximate: Boolean = false,
    /** How exact [userLocation] is, drawn as a disc around it; null draws none. */
    userAccuracyMeters: Double? = null,
    /** Rings the areas the [points] lie in and fades the rest of the map; null while every work is shown. */
    outlineColorArgb: Int? = null,
    motion: DiscoveryMotion = DiscoveryMotion.System,
    onSubjectClick: (Long) -> Unit = {},
    /** The view to open on when no command brings one, as for a map that has to be made again. */
    startCamera: DiscoveryCameraPosition? = null,
    /** Whether [padding] is that of a card at rest. A new camera move waits for one that is moving. */
    isCardSettled: Boolean = true,
    scenePreviews: Boolean = imagesEnabled,
    onNeedDetails: (Long) -> Unit = {},
    onPickCoordinate: ((GeoPoint) -> Unit)? = null,
    controlAreas: List<ScreenRect> = emptyList(),
) {
    val fontDensity = LocalDensity.current
    val events = rememberUpdatedState(DiscoveryMapEvents(onVisibleIdsChanged, onPointClick, onOverlapClick, onSubjectClick,
        onCameraChanged, onManualMove, onUnavailable, onCameraCommandApplied, onViewportInvalidated, onViewportCalculated))
    val currentCommand = rememberUpdatedState(cameraCommand)
    val state = remember { DiscoveryMapState() }
    val session = remember(state.adapter) { state.adapter?.let { DiscoveryMapSession(it) } }
    val scene = DiscoveryMapScene(dataVersion, points, selectedIds, focusedPointId, imagesEnabled, darkTheme,
        padding, viewportToken, fontDensity, outlineColorArgb, startCamera, isCardSettled, scenePreviews, controlAreas)

    DiscoveryUserLocationEffects(session, scene, userLocation, userHeading, userLocationApproximate, userAccuracyMeters)
    DisposableEffect(padding, state.width, state.height, fontDensity, imagesEnabled) {
        state.generation.invalidate()
        events.value.onViewportInvalidated(DiscoveryViewportInvalidation.LAYOUT)
        onDispose { }
    }
    androidx.compose.foundation.layout.Box(modifier) {
        DiscoveryMapView(state, session, darkTheme, Modifier.matchParentSize(), events, padding)
        if (scenePreviews) ScenePictures(state, controlAreas, onNeedDetails, onPointClick)
    }
    DiscoveryMapListeners(state, session, scene.density, currentCommand, events, onPickCoordinate)
    DiscoveryIndexEffect(state, session, scene, events)
    DiscoveryLayoutEffect(state, session, scene, currentCommand, events)
    DiscoveryCommandEffect(state, session, scene, cameraCommand, motion, events)
    DiscoveryDotsEffect(state, session, scene, events)
    DiscoveryOutlineEffect(state, session, scene)
    DiscoveryViewportEffect(state, session, scene, cameraCommand, events)
    DiscoveryMarkersEffect(state, session, scene, imageRetryRevision, events)
}

@Composable
private fun DiscoveryMapView(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    darkTheme: Boolean,
    modifier: Modifier,
    events: State<DiscoveryMapEvents>,
    padding: DiscoveryMapPadding,
) {
    val density = LocalDensity.current.density
    val hidden = remember(state.viewport, padding, state.width, state.height, density) {
        val free = padding.free(state.width, state.height)
        buildList {
            add(android.graphics.RectF(0f, 0f, state.width.toFloat(), free.top))
            add(android.graphics.RectF(free.right - 66 * density, free.bottom - 150 * density, free.right, free.bottom))
            for (cover in state.viewport.avatars) with(cover.bounds) {
                add(android.graphics.RectF(left, top, right, bottom))
            }
            for (picture in state.viewport.exposed) with(picture.bounds) {
                add(android.graphics.RectF(left, top, right, bottom))
            }
            for (point in state.viewport.visible.take(60)) with(point.screen) {
                val radius = 7 * density
                add(android.graphics.RectF(x - radius, y - radius, x + radius, y + radius))
            }
        }
    }
    MapLibreMapView(
        darkTheme = darkTheme,
        coveredNames = hidden,
        modifier = modifier,
        onMapReady = { state.adapter = MapLibreDiscoveryMapAdapter(it) { at, long -> state.pictureTap?.invoke(at, long) == true } },
        onStyleLoaded = { _, style -> (state.adapter as? MapLibreDiscoveryMapAdapter)?.attach(style) },
        onUnavailable = { events.value.onUnavailable() },
        onViewportSizeChanged = { w, h ->
            if (state.width != w || state.height != h) events.value.onViewportInvalidated(DiscoveryViewportInvalidation.LAYOUT)
            state.width = w
            state.height = h
        },
        isPlaced = session?.isShown == true,
    )
}

@Composable
private fun DiscoveryUserLocationEffects(
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    userLocation: GeoPoint?,
    userHeading: Float?,
    approximate: Boolean,
    accuracyMeters: Double?,
) {
    val gliding = rememberLocationGlide(userLocation)
    val heading = rememberUpdatedState(userHeading)
    val haloMeters = rememberAccuracyHaloMeters(accuracyMeters)
    // Both effects read their state here, not in composition: it changes on every frame.
    LaunchedEffect(session, approximate, scene.density, scene.darkTheme) {
        val active = session ?: return@LaunchedEffect
        snapshotFlow { gliding.value to heading.value }.collect { (location, direction) ->
            val display = location?.let { active.displayOf(it) }
            active.userDisplayCoordinate = display
            // Heading never takes part in source conversion, dots or camera calculations.
            runCatching { active.map.setUserLocation(display, direction, scene.density, scene.darkTheme, approximate) }
        }
    }
    LaunchedEffect(session, scene.darkTheme) {
        val active = session ?: return@LaunchedEffect
        snapshotFlow { gliding.value to haloMeters.value }.collect { (location, radius) ->
            runCatching { active.map.setUserAccuracy(location?.let { active.displayOf(it) }, radius, scene.darkTheme) }
        }
    }
}

private fun DiscoveryMapSession.displayOf(location: GeoPoint): GeoPoint? =
    runCatching { map.displayCoordinate(USER_LOCATION_ID, location) }.getOrNull()

internal const val USER_LOCATION_ID = "__user_location"

@Composable
private fun DiscoveryMapListeners(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    density: Float,
    currentCommand: State<DiscoveryCameraCommand?>,
    events: State<DiscoveryMapEvents>,
    onPickCoordinate: ((GeoPoint) -> Unit)?,
) {
    val pick = rememberUpdatedState(onPickCoordinate)
    val context = LocalContext.current
    val currentDensity = rememberUpdatedState(density)
    DisposableEffect(session) {
        val active = session ?: return@DisposableEffect onDispose { }
        val map = active.map
        map.listen(
            onIdle = {
                state.cameraMoving = false
                active.mapSettled = true
                state.cameraRevision++
                if (active.restsForGood(state, currentCommand.value)) events.value.onCameraChanged(map.camera())
            },
            onMove = {
                state.generation.invalidate()
                // Once per move, not per frame: whoever listens draws itself anew each time.
                if (!state.cameraMoving) events.value.onViewportInvalidated(DiscoveryViewportInvalidation.CAMERA)
                state.cameraMoving = true
            },
            onGesture = {
                active.takenByHand(state, currentCommand.value)
                events.value.onManualMove()
            },
            onMarker = { id -> active.openMarker(id, state.displayPoints, currentDensity.value, events.value) },
            onMapTap = { screen ->
                val picking = pick.value
                if (picking == null) active.openTap(screen, state.displayPoints, currentDensity.value, events.value)
                else map.fromScreen(screen)?.let(picking)
            },
        )
        onDispose {
            active.flights.cancel()
            active.cameraRequestGeneration++
            active.pendingCommand = null
            state.generation.invalidate()
            events.value.onViewportInvalidated(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
            if (BuildConfig.DISCOVERY_MEASUREMENT) {
                (context.applicationContext as? AnitabiApplication)?.discoveryDiagnostics?.clearVisualFrame(map)
            }
            runCatching { active.dots.clear() }
            runCatching { map.close() }
        }
    }
}

/** Where [map] draws the places. There are tens of thousands, so this is no work for the main thread. */
private inline fun displayPoints(
    places: List<DiscoveryMapPoint>,
    map: DiscoveryMapAdapter,
    checkActive: () -> Unit,
): Map<String, GeoPoint> = places.associateTo(LinkedHashMap(places.size)) { place ->
    checkActive()
    place.id to map.displayCoordinate(place.id, place.coordinate)
}.also { require(it.size == places.size) { "Discovery IDs must be unique" } }

@Composable
internal fun DiscoveryIndexEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    events: State<DiscoveryMapEvents>,
) {
    val trace = LocalDiscoveryTrace.current
    val currentPoints = rememberUpdatedState(scene.points)
    LaunchedEffect(session, scene.dataVersion) {
        val active = session ?: return@LaunchedEffect
        val map = active.map
        state.generation.invalidate()
        state.index = null
        events.value.onVisibleIdsChanged(emptySet())
        active.wholeIndex?.takeIf { it.index.key == scene.indexKey }?.let { known ->
            state.displayPoints = known.displayPoints
            state.index = known.index
            return@LaunchedEffect
        }
        try {
            val source = currentPoints.value
            val converted = trace.measure(DiscoveryLoadPhase.CONVERT, source.size.toLong()) {
                withContext(Dispatchers.Default) {
                    val workerContext = coroutineContext
                    displayPoints(source, map) { workerContext.ensureActive() }
                }
            }
            trace.increment(DiscoveryLoadCounter.INDEX_REBUILD_COUNT)
            val rebuilt = withContext(Dispatchers.Default) {
                val workerContext = coroutineContext
                trace.measure(DiscoveryLoadPhase.INDEX_BUILD, converted.size.toLong()) {
                    DiscoverySpatialIndex(scene.indexKey, converted.map { IndexedDiscoveryPoint(it.key, it.value) }) { workerContext.ensureActive() }
                }
            }
            map.trimCoordinates(converted.keys)
            // Old display points stay until now so covers and highlights never blink during a rebuild.
            state.displayPoints = converted
            state.index = rebuilt
            if (scene.showsEveryWork) active.wholeIndex = DiscoveryWholeIndex(rebuilt, converted)
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { events.value.onUnavailable() }
    }
}
