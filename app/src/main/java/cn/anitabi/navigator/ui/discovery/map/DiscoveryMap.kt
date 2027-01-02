package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.withRotation
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.measure
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * dataVersion identifies the coordinate/member set, including which works are shown.
 * Detail-only changes may replace points without rebuilding the spatial index or the dot tiles.
 *
 * All places share a WGS-84 index. Only the current renderer owns drawing resources and listeners.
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
    /** Follow the card during a drag. The camera continues to use the settled [padding]. */
    creditBottom: Dp? = null,
) {
    val fontDensity = LocalDensity.current
    val events = rememberUpdatedState(DiscoveryMapEvents(onVisibleIdsChanged, onPointClick, onOverlapClick, onSubjectClick,
        onCameraChanged, onManualMove, onUnavailable, onCameraCommandApplied, onViewportInvalidated, onViewportCalculated))
    val currentCommand = rememberUpdatedState(cameraCommand)
    val state = remember { DiscoveryMapState() }
    val session = remember(state.adapter) { state.adapter?.let { DiscoveryMapSession(it) } }
    val scene = DiscoveryMapScene(dataVersion, points, selectedIds, focusedPointId, imagesEnabled, darkTheme,
        padding, viewportToken, fontDensity, outlineColorArgb, startCamera, isCardSettled, scenePreviews, controlAreas, creditBottom)

    DiscoveryUserLocationEffects(session, scene, userLocation, userHeading, userLocationApproximate, userAccuracyMeters)
    DisposableEffect(padding, state.width, state.height, fontDensity, imagesEnabled) {
        state.generation.invalidate()
        events.value.onViewportInvalidated(DiscoveryViewportInvalidation.LAYOUT)
        onDispose { }
    }
    androidx.compose.foundation.layout.Box(modifier.then(state.credits.mapOrigin)) {
        LocalDiscoveryMapHost.current.View(state, session, scene, Modifier.matchParentSize(), events, onPickCoordinate != null)
        DiscoveryMarkersEffect(state, session, scene, imageRetryRevision, events)
        if (session != null) DiscoveryGroups(state, scene) { group ->
            session.openGroup(group, state.displayPoints, events.value)
        }
        if (session?.map is MapLibreDiscoveryMapAdapter && userLocation != null) {
            DiscoveryPosition(state, session, scene, userHeading, userLocationApproximate, Modifier.matchParentSize())
        }
        if (scenePreviews) ScenePictures(state, controlAreas + state.credits.onMap(), onNeedDetails, onPointClick)
    }
    DiscoveryMapListeners(state, session, scene.density, currentCommand, events, onPickCoordinate)
    DiscoveryIndexEffect(state, scene, events)
    LaunchedEffect(session, state.index) {
        if (state.index != null) session?.map?.trimCoordinates(state.displayPoints.keys)
    }
    DiscoveryLayoutEffect(state, session, scene, currentCommand, events)
    DiscoveryCommandEffect(state, session, scene, cameraCommand, motion, events)
    DiscoveryDotsEffect(state, session, scene, events)
    DiscoveryOutlineEffect(state, session, scene)
    DiscoveryViewportEffect(state, session, scene, cameraCommand, events)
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
            if (active.map !is MapLibreDiscoveryMapAdapter) {
                runCatching { active.map.setUserLocation(display, direction, scene.density, scene.darkTheme, approximate) }
            }
        }
    }
    LaunchedEffect(session, scene.darkTheme) {
        val active = session ?: return@LaunchedEffect
        snapshotFlow { gliding.value to haloMeters.value }.collect { (location, radius) ->
            runCatching { active.map.setUserAccuracy(location?.let { active.displayOf(it) }, radius, scene.darkTheme) }
        }
    }
}

/** Keep the location above counts even when an SDK driver omits symbol textures. The SDK still
 * projects the same coordinates and draws the ground-scale accuracy disc. */
@Composable
private fun DiscoveryPosition(
    state: DiscoveryMapState, session: DiscoveryMapSession, scene: DiscoveryMapScene,
    heading: Float?, approximate: Boolean, modifier: Modifier,
) {
    val look = DiscoveryUserLocationStyle(scene.density, scene.darkTheme, heading != null && !approximate, approximate)
    val dot = remember(look) { discoveryUserLocationArtwork(look).bitmap }
    Canvas(modifier) {
        val location = session.userDisplayCoordinate ?: return@Canvas
        if (state.adapter !== session.map || !session.isShown) return@Canvas
        state.projectionFrame
        val at = session.map.project(location)
        val canvas = drawContext.canvas.nativeCanvas
        val angle = if (look.headingAvailable) (heading ?: 0f) - session.map.camera().bearing else 0f
        canvas.withRotation(angle, at.x, at.y) {
            drawBitmap(dot, at.x - dot.width / 2f, at.y - dot.height / 2f, null)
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
        var listening = true
        fun ownsInput() = listening && state.adapter === map
        map.listen(
            onIdle = {
                if (!ownsInput()) return@listen
                state.cameraMoving = false
                state.projectionFrame++
                active.mapSettled = true
                state.cameraRevision++
                if (active.layout != null && active.restsForGood(state, currentCommand.value)) {
                    val camera = map.camera()
                    state.lastCamera = camera
                    events.value.onCameraChanged(camera)
                }
            },
            onMove = {
                if (!ownsInput()) return@listen
                state.generation.invalidate()
                // Once per move, not per frame: whoever listens draws itself anew each time.
                if (!state.cameraMoving) events.value.onViewportInvalidated(DiscoveryViewportInvalidation.CAMERA)
                state.cameraMoving = true
                state.projectionFrame++
            },
            onGesture = {
                if (!ownsInput()) return@listen
                active.takenByHand(state, currentCommand.value)
                events.value.onManualMove()
            },
            onMarker = { id -> if (ownsInput()) active.openMarker(id, state.displayPoints, currentDensity.value, events.value) },
            onMapTap = { screen ->
                if (!ownsInput()) return@listen
                val picking = pick.value
                if (picking != null) map.fromScreen(screen)?.let(picking)
                else if (state.viewport.clusters.isNotEmpty()) {
                    val targets = state.groupTargets
                    if (!state.cameraMoving && state.viewport.cameraRevision == state.cameraRevision &&
                        targets != null && targets.cameraRevision == state.cameraRevision) {
                        val group = targets.at(screen)
                        val cover = state.viewport.avatars.firstOrNull { it.bounds.contains(screen) }
                        if (cover != null && cover.avatar.anchorId != group?.anchor?.id) {
                            events.value.onSubjectClick(cover.avatar.subjectId)
                        } else if (group != null) active.openGroup(group, state.displayPoints, events.value)
                    } else if (map.camera().zoom >= DISCOVERY_AVATAR_MAX_ZOOM) {
                        // A confirmed street tap may beat both the idle callback and the new badges.
                        // Hit-test the current projection, never the old positions on screen.
                        active.openTap(screen, state.displayPoints, currentDensity.value, events.value)
                    }
                } else active.openTap(screen, state.displayPoints, currentDensity.value, events.value)
            },
        )
        onDispose {
            listening = false
            state.interruptedCommand = active.pendingCommand?.takeIf { it == currentCommand.value?.sequence }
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

/** Business coordinates and the spatial index outlive any one renderer. No SDK call on this worker. */
private inline fun sourcePoints(
    places: List<DiscoveryMapPoint>,
    checkActive: () -> Unit,
): Map<String, GeoPoint> = places.associateTo(LinkedHashMap(places.size)) { place ->
    checkActive()
    place.id to place.coordinate
}.also { require(it.size == places.size) { "Discovery IDs must be unique" } }

@Composable
internal fun DiscoveryIndexEffect(
    state: DiscoveryMapState,
    scene: DiscoveryMapScene,
    events: State<DiscoveryMapEvents>,
) {
    val trace = LocalDiscoveryTrace.current
    val currentPoints = rememberUpdatedState(scene.points)
    LaunchedEffect(scene.indexKey) {
        state.generation.invalidate()
        state.index = null
        events.value.onVisibleIdsChanged(emptySet())
        state.wholeIndex?.takeIf { it.index.key == scene.indexKey }?.let { known ->
            state.displayPoints = known.displayPoints
            state.index = known.index
            return@LaunchedEffect
        }
        try {
            val source = currentPoints.value
            val converted = trace.measure(DiscoveryLoadPhase.CONVERT, source.size.toLong()) {
                withContext(Dispatchers.Default) {
                    val workerContext = coroutineContext
                    sourcePoints(source) { workerContext.ensureActive() }
                }
            }
            trace.increment(DiscoveryLoadCounter.INDEX_REBUILD_COUNT)
            val rebuilt = withContext(Dispatchers.Default) {
                val workerContext = coroutineContext
                trace.measure(DiscoveryLoadPhase.INDEX_BUILD, converted.size.toLong()) {
                    DiscoverySpatialIndex(scene.indexKey, converted.map { IndexedDiscoveryPoint(it.key, it.value) }) { workerContext.ensureActive() }
                }
            }
            // Old display points stay until now so covers and highlights never blink during a rebuild.
            state.displayPoints = converted
            state.index = rebuilt
            if (scene.showsEveryWork) state.wholeIndex = DiscoveryWholeIndex(rebuilt, converted)
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { events.value.onUnavailable() }
    }
}
