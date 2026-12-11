package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation

/** The authored country overview a fresh Google map opens on: not a place, a user or a route. */
private val INITIAL_OVERVIEW = DiscoveryCameraPosition(GeoPoint(37.0, 138.0), 4.5f)
private const val FOCUS_MIN_ZOOM = 15f
private const val FOCUS_EDGE_DP = 28f

@Composable
internal fun DiscoveryConfigureEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    currentCommand: State<DiscoveryCameraCommand?>,
    handoff: State<DiscoveryMapHandoff?>,
    events: State<DiscoveryMapEvents>,
) {
    LaunchedEffect(session, scene.darkTheme, scene.padding, state.width, state.height) {
        val active = session ?: return@LaunchedEffect
        if (state.width <= 0 || state.height <= 0) return@LaunchedEffect
        try {
            active.map.configure(scene.darkTheme, scene.padding, state.width, state.height)
            val arrival = handoff.value?.arrival
            if (!active.initializedCamera && arrival != null) {
                // Opens where the last map stopped, so the switch reads as one map.
                active.arrive(arrival, scene.padding.content(state.width, state.height)) { handoff.value?.onArrived?.invoke(it) }
            } else if (shouldUseInitialDiscoveryOverview(active.initializedCamera, currentCommand.value, scene.provider,
                    state.consumedCommand, arriving = arrival != null)) {
                active.map.restore(INITIAL_OVERVIEW)
            }
            active.initializedCamera = true
            state.cameraRevision++
        } catch (_: RuntimeException) { events.value.onUnavailable() }
    }
}

@Composable
internal fun DiscoveryCommandEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    command: DiscoveryCameraCommand?,
    motion: DiscoveryMotion,
    events: State<DiscoveryMapEvents>,
) {
    val currentCommand = rememberUpdatedState(command)
    LaunchedEffect(session, state.index, scene.dataVersion, command?.sequence, scene.padding, state.width, state.height, scene.density) {
        val active = session ?: return@LaunchedEffect
        if (command == null) return@LaunchedEffect active.dropPendingCommand(events.value)
        if (!state.readyFor(command, active, scene)) return@LaunchedEffect
        try {
            state.generation.invalidate()
            events.value.onViewportInvalidated(DiscoveryViewportInvalidation.CAMERA)
            val requestGeneration = ++active.cameraRequestGeneration
            state.consumedCommand = command.sequence
            // Geometry changes restart only an unfinished command; settled/manual views stay put.
            active.pendingCommand = command.sequence
            val onSettled = {
                if (active.cameraRequestGeneration == requestGeneration && currentCommand.value?.sequence == command.sequence) {
                    active.pendingCommand = null
                    state.cameraMoving = false
                    events.value.onCameraCommandApplied(command.sequence, active.map.camera())
                    state.cameraRevision++
                }
            }
            active.flights.cancel()
            active.run(command, state, scene, motion, onSettled)
        } catch (_: RuntimeException) { active.pendingCommand = null; events.value.onUnavailable() }
    }
}

/** A cleared command stops whatever move it had started. */
private fun DiscoveryMapSession.dropPendingCommand(events: DiscoveryMapEvents) {
    if (pendingCommand == null) return
    cameraRequestGeneration++
    pendingCommand = null
    flights.cancel()
    runCatching(map::stop).onFailure { events.onUnavailable() }
}

/** Whether [command] can run now; records the layout it runs against. */
private fun DiscoveryMapState.readyFor(command: DiscoveryCameraCommand, session: DiscoveryMapSession, scene: DiscoveryMapScene): Boolean {
    if (width <= 0 || height <= 0) return false
    if (consumedCommand == command.sequence && session.pendingCommand != command.sequence) return false
    val needsIndex = command is DiscoveryCameraCommand.Focus || command is DiscoveryCameraCommand.FitAll
    if (needsIndex && index?.key != scene.indexKey) return false
    val geometry = DiscoveryCommandGeometry(command.sequence, scene.padding, width, height, scene.density)
    // Data refreshes must not restart an unfinished move mid-air; only a new layout may.
    if (!needsIndex && session.pendingCommand == command.sequence && session.commandGeometry == geometry) return false
    session.commandGeometry = geometry
    return command !is DiscoveryCameraCommand.Focus || command.pointId in displayPoints
}

private fun DiscoveryMapSession.run(
    command: DiscoveryCameraCommand,
    state: DiscoveryMapState,
    scene: DiscoveryMapScene,
    motion: DiscoveryMotion,
    onSettled: () -> Unit,
) {
    val content = scene.padding.content(state.width, state.height)
    when (command) {
        is DiscoveryCameraCommand.Focus -> {
            val point = state.displayPoints[command.pointId] ?: return
            map.focus(point, maxOf(FOCUS_MIN_ZOOM, map.camera().zoom).coerceAtMost(map.maxZoom),
                if (command.minimallyPan) content.inset(FOCUS_EDGE_DP * scene.density) else content,
                command.minimallyPan, onSettled)
        }
        is DiscoveryCameraCommand.FitAll -> map.fit(
            state.displayPoints.filterKeys { command.pointIds == null || it in command.pointIds }.values.toList(),
            scene.padding, state.width, state.height, onSettled,
        )
        is DiscoveryCameraCommand.Restore -> map.restore(command.camera, onSettled)
        is DiscoveryCameraCommand.ResetBearing -> map.resetBearing(onSettled)
        is DiscoveryCameraCommand.Locate -> locate(command, content, state, motion, onSettled)
    }
}

private fun DiscoveryMapSession.locate(
    command: DiscoveryCameraCommand.Locate,
    content: ScreenRect,
    state: DiscoveryMapState,
    motion: DiscoveryMotion,
    onSettled: () -> Unit,
) {
    val point = map.displayCoordinate(USER_LOCATION_ID, command.coordinate)
    val zoom = command.targetZoom(map.camera().zoom, map.maxZoom)
    val legs = if (command.animate && mapSettled) map.planFlightTo(point, zoom, content, state.width, state.height, motion)
    else emptyList()
    if (legs.isEmpty()) return map.focus(point, zoom, content, onSettled = onSettled)
    flights.start(
        legs,
        fly = { leg, finished, cancelled -> map.animate(leg.center, leg.zoom, leg.durationMillis, finished, cancelled) },
        onArrived = { map.nudge(point, content, onSettled) },
        // A gesture already cleared the command; any other interruption settles where it is.
        onInterrupted = onSettled,
    )
}
