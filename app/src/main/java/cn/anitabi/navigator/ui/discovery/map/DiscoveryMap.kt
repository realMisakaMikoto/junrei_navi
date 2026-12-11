package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.measure
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.map.AmapMapView
import cn.anitabi.navigator.ui.map.NavigationMapView
import cn.anitabi.navigator.ui.map.isAmapMapCreationReady
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * dataVersion identifies the coordinate/member set, including active subject filters.
 * Detail-only changes may replace points without rebuilding the spatial index or the dot tiles.
 * The caller supplies only classified points; the adapter also enforces provider equality.
 *
 * Every point is a dot drawn into map tiles, so none disappears while the map zooms. Only work
 * covers and highlighted places are native markers, which keeps their number small.
 *
 * [handoff] is this map's part in a switch between AMap and Google: fly out and capture itself
 * before it leaves, or open where the last map stopped.
 */
@Composable
fun DiscoveryMap(
    dataVersion: String,
    points: List<DiscoveryMapPoint>,
    provider: MapProvider,
    privacyReady: Boolean,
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
    userLocationProvider: MapProvider? = null,
    userHeading: Float? = null,
    motion: DiscoveryMotion = DiscoveryMotion.System,
    onSubjectClick: (Long) -> Unit = {},
    handoff: DiscoveryMapHandoff? = null,
) {
    val context = LocalContext.current
    val fontDensity = LocalDensity.current
    val events = rememberUpdatedState(DiscoveryMapEvents(onVisibleIdsChanged, onPointClick, onOverlapClick, onSubjectClick,
        onCameraChanged, onManualMove, onUnavailable, onCameraCommandApplied, onViewportInvalidated, onViewportCalculated))
    val currentCommand = rememberUpdatedState(cameraCommand)
    val currentHandoff = rememberUpdatedState(handoff)
    val state = remember(provider) { DiscoveryMapState() }
    val session = remember(state.adapter) { state.adapter?.let(::DiscoveryMapSession) }
    val scene = DiscoveryMapScene(dataVersion, points, provider, selectedIds, focusedPointId, imagesEnabled, darkTheme,
        padding, viewportToken, fontDensity)

    DiscoveryUserLocationEffects(session, scene, privacyReady, userLocation, userLocationProvider, userHeading)
    DisposableEffect(padding, state.width, state.height, fontDensity, imagesEnabled) {
        state.generation.invalidate()
        events.value.onViewportInvalidated(DiscoveryViewportInvalidation.LAYOUT)
        onDispose { }
    }
    DiscoveryMapView(state, provider, privacyReady && isAmapMapCreationReady(context), modifier, events)
    DiscoveryMapListeners(state, session, scene.density, currentCommand, events)
    DiscoveryIndexEffect(state, scene, events)
    DiscoveryConfigureEffect(state, session, scene, currentCommand, currentHandoff, events)
    DiscoveryCommandEffect(state, session, scene, cameraCommand, motion, events)
    DiscoveryDepartureEffect(state, session, scene, currentHandoff, motion)
    DiscoveryDotsEffect(state, session, scene, events)
    DiscoveryViewportEffect(state, session, scene, cameraCommand, events)
    DiscoveryMarkersEffect(state, session, scene, imageRetryRevision, events)
}

@Composable
private fun DiscoveryMapView(
    state: DiscoveryMapState,
    provider: MapProvider,
    amapReady: Boolean,
    modifier: Modifier,
    events: State<DiscoveryMapEvents>,
) {
    val context = LocalContext.current
    val resized = { w: Int, h: Int ->
        if (state.width != w || state.height != h) events.value.onViewportInvalidated(DiscoveryViewportInvalidation.LAYOUT)
        state.width = w
        state.height = h
    }
    key(provider) {
        when (provider) {
            MapProvider.GOOGLE -> NavigationMapView(
                modifier = modifier.observeTouchRelease(state),
                onMapReady = { state.adapter = GoogleDiscoveryMapAdapter(it) { state.lastTouchRelease } },
                onUnavailable = { events.value.onUnavailable() },
                onViewportSizeChanged = resized,
            )
            MapProvider.AMAP -> AmapMapView(
                modifier = modifier,
                privacyReady = amapReady,
                onMapReady = { state.adapter = AmapDiscoveryMapAdapter(context, it) { events.value.onUnavailable() } },
                onUnavailable = { events.value.onUnavailable() },
                onViewportSizeChanged = resized,
            )
        }
    }
}

@Composable
private fun DiscoveryUserLocationEffects(
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    privacyReady: Boolean,
    userLocation: GeoPoint?,
    userLocationProvider: MapProvider?,
    userHeading: Float?,
) {
    LaunchedEffect(session, userLocation, userLocationProvider, privacyReady) {
        val active = session ?: return@LaunchedEffect
        active.userDisplayCoordinate = null
        active.map.setUserLocation(null, null, scene.density, scene.darkTheme)
        if (userLocation == null || userLocationProvider != scene.provider) return@LaunchedEffect
        if (scene.provider == MapProvider.AMAP && !privacyReady) return@LaunchedEffect
        active.userDisplayCoordinate = runCatching { active.map.displayCoordinate(USER_LOCATION_ID, userLocation) }.getOrNull()
    }
    LaunchedEffect(session, session?.userDisplayCoordinate, userHeading, scene.density, scene.darkTheme) {
        // Heading never takes part in source conversion, dots or camera calculations.
        runCatching { session?.map?.setUserLocation(session.userDisplayCoordinate, userHeading, scene.density, scene.darkTheme) }
    }
}

internal const val USER_LOCATION_ID = "__user_location"

@Composable
private fun DiscoveryMapListeners(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    density: Float,
    currentCommand: State<DiscoveryCameraCommand?>,
    events: State<DiscoveryMapEvents>,
) {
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
                events.value.onCameraChanged(map.camera())
                active.onArrivalSettled?.also { active.onArrivalSettled = null }?.invoke()
            },
            onMove = {
                state.cameraMoving = true
                state.generation.invalidate()
                events.value.onViewportInvalidated(DiscoveryViewportInvalidation.CAMERA)
            },
            onGesture = {
                state.generation.invalidate()
                active.flights.cancel()
                active.cameraRequestGeneration++
                active.pendingCommand = null
                // A pending initial/focus command may not run after a user's gesture.
                state.consumedCommand = currentCommand.value?.sequence
                events.value.onManualMove()
            },
            onMarker = { id -> active.openMarker(id, events.value) },
            onMapTap = { screen -> active.openTap(screen, state.displayPoints, currentDensity.value, events.value) },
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
            // A provider switch may have destroyed the old map lease before this effect.
            runCatching { active.dots.clear() }
            runCatching { map.close() }
        }
    }
}

@Composable
private fun DiscoveryIndexEffect(state: DiscoveryMapState, scene: DiscoveryMapScene, events: State<DiscoveryMapEvents>) {
    val trace = LocalDiscoveryTrace.current
    val currentPoints = rememberUpdatedState(scene.points)
    LaunchedEffect(state.adapter, scene.dataVersion, scene.provider) {
        val map = state.adapter ?: return@LaunchedEffect
        state.generation.invalidate()
        state.index = null
        events.value.onVisibleIdsChanged(emptySet())
        try {
            val source = currentPoints.value.filter { it.provider == scene.provider }
            val converted = LinkedHashMap<String, GeoPoint>(source.size)
            trace.measure(DiscoveryLoadPhase.CONVERT, source.size.toLong()) { source.forEachCooperatively(trace) { point ->
                require(point.id !in converted) { "Discovery IDs must be unique" }
                converted[point.id] = map.displayCoordinate(point.id, point.coordinate)
            } }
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
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { events.value.onUnavailable() }
    }
}
