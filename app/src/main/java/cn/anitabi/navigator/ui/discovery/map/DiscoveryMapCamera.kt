package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.map.MAP_WAIT_MILLIS
import cn.anitabi.navigator.ui.map.waitForDrawnTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

private const val FOCUS_MIN_ZOOM = 15f
private const val FOCUS_EDGE_DP = 28f

/** Tells the map how much room the card and the window leave it. */
@Composable
internal fun DiscoveryLayoutEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    currentCommand: State<DiscoveryCameraCommand?>,
    events: State<DiscoveryMapEvents>,
) {
    LaunchedEffect(session, scene.padding, state.width, state.height) {
        val active = session ?: return@LaunchedEffect
        if (state.width <= 0 || state.height <= 0) return@LaunchedEffect
        // The card tucks itself away under a drag, and new room would stop the fling that follows
        // dead. It can wait until the map rests. A move of the app's own starts again instead.
        if (active.isPlaced && active.pendingCommand == null) snapshotFlow { state.cameraMoving }.first { !it }
        try { active.layOut(state, scene, currentCommand.value) }
        catch (_: RuntimeException) { events.value.onUnavailable() }
    }
}

/** Runs the newest camera command once the card is at rest, and shows the map once it is where it should be. */
@Composable
internal fun DiscoveryCommandEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    command: DiscoveryCameraCommand?,
    motion: DiscoveryMotion,
    events: State<DiscoveryMapEvents>,
) {
    val newest = rememberUpdatedState(command)
    LaunchedEffect(
        session, state.index, scene.dataVersion, command?.sequence, scene.isCardSettled, scene.padding, state.width, state.height,
    ) {
        val active = session ?: return@LaunchedEffect
        try {
            if (command == null) active.dropPendingCommand()
            if (state.width <= 0 || state.height <= 0) return@LaunchedEffect
            if (!scene.isCardSettled) waitForDrawnTime(MAP_WAIT_MILLIS)
            if (command != null) {
                active.follow(command, state, scene, motion, newest, events)
                if (!active.isShown && state.consumedCommand != command.sequence) waitForDrawnTime(MAP_WAIT_MILLIS)
            }
            active.isShown = true
            // Under a card that still moves the view is set for the wrong room, and once more when it rests.
            if (scene.isCardSettled) active.isPlaced = true
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { active.pendingCommand = null; events.value.onUnavailable() }
    }
}

/**
 * Gives the map its room, without moving what it shows. Only a map that is not placed yet gets its
 * first view here, again for every new room. The move under way, if there is one, is stopped by
 * this and has to go on from where it is.
 */
internal fun DiscoveryMapSession.layOut(state: DiscoveryMapState, scene: DiscoveryMapScene, command: DiscoveryCameraCommand?) {
    val wanted = DiscoveryMapLayout(scene.padding, state.width, state.height)
    if (layout == wanted) return
    layout = wanted
    if (pendingCommand != null) {
        // First, so that the map's own word of the stop does not count as an arrival.
        cameraRequestGeneration++
        flights.cancel()
        isMoveCutShort = true
    }
    map.configure(scene.darkTheme, scene.padding, state.width, state.height)
    if (!isPlaced) {
        val opening = command?.takeUnless { it.sequence == state.consumedCommand && state.lastCamera != null }
        map.restore(openingCamera(opening, state.lastCamera ?: scene.startCamera))
    }
    state.cameraRevision++
}

/** Runs [command] if it is its turn; [newest] is the command by the time its move ends. */
internal fun DiscoveryMapSession.follow(
    command: DiscoveryCameraCommand,
    state: DiscoveryMapState,
    scene: DiscoveryMapScene,
    motion: DiscoveryMotion,
    newest: State<DiscoveryCameraCommand?>,
    events: State<DiscoveryMapEvents>,
) {
    if (!isDue(command, state, scene)) return
    layOut(state, scene, command)
    if (pendingCommand == null) locateZoom = null
    state.generation.invalidate()
    events.value.onViewportInvalidated(DiscoveryViewportInvalidation.CAMERA)
    val request = ++cameraRequestGeneration
    val resuming = state.interruptedCommand == command.sequence
    state.interruptedCommand = null
    state.consumedCommand = command.sequence
    pendingCommand = command.sequence
    isMoveCutShort = false
    flights.cancel()
    run(command, state, scene, if (resuming) DiscoveryMotion { false } else motion) {
        if (cameraRequestGeneration == request && pendingCommand == command.sequence) {
            pendingCommand = null
            state.cameraMoving = false
            if (newest.value?.sequence == command.sequence) {
                val camera = map.camera()
                state.lastCamera = camera
                events.value.onCameraCommandApplied(command.sequence, camera)
            }
            state.cameraRevision++
        }
    }
}

/** A command runs once, as soon as its places are on the map; its move goes on if new room stopped it. */
private fun DiscoveryMapSession.isDue(command: DiscoveryCameraCommand, state: DiscoveryMapState, scene: DiscoveryMapScene): Boolean {
    // New data must not start a move again in mid-air.
    if (pendingCommand == command.sequence) return isMoveCutShort
    if (state.consumedCommand == command.sequence && state.interruptedCommand != command.sequence) return false
    val needsIndex = command is DiscoveryCameraCommand.Focus || command is DiscoveryCameraCommand.FitAll
    if (needsIndex && state.index?.key != scene.indexKey) return false
    return command !is DiscoveryCameraCommand.Focus || command.pointId in state.displayPoints
}

/** The user has moved the map: it shows what they want to see, and no [command] from before may take that away. */
internal fun DiscoveryMapSession.takenByHand(state: DiscoveryMapState, command: DiscoveryCameraCommand?) {
    state.generation.invalidate()
    flights.cancel()
    cameraRequestGeneration++
    pendingCommand = null
    isShown = true
    isPlaced = true
    state.interruptedCommand = null
    state.consumedCommand = command?.sequence
}

/** A cleared command stops whatever move it had started. */
internal fun DiscoveryMapSession.dropPendingCommand() {
    if (pendingCommand == null) return
    cameraRequestGeneration++
    pendingCommand = null
    isMoveCutShort = false
    flights.cancel()
    map.stop()
}

/**
 * Whether the view the map came to rest at is worth remembering. Between the legs of a flight and
 * while the next view is on its way it is not: nobody asked to be there.
 */
internal fun DiscoveryMapSession.restsForGood(state: DiscoveryMapState, command: DiscoveryCameraCommand?): Boolean =
    pendingCommand == null && (command == null || command.sequence == state.consumedCommand)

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
        is DiscoveryCameraCommand.FitCoordinates -> map.fit(command.coordinates, scene.padding, state.width, state.height, onSettled)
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
    // A flight zooms out on its way. The one that takes over from it still ends as close as it was going to.
    val zoom = command.targetZoom(maxOf(map.camera().zoom, locateZoom ?: 0f), map.maxZoom)
    locateZoom = zoom
    val legs = if (command.animate && mapSettled) map.planFlightTo(point, zoom, content, state.width, state.height, motion)
    else emptyList()
    if (legs.isEmpty()) return map.focus(point, zoom, content, onSettled = onSettled)
    flights.start(
        legs,
        fly = { leg, finished, cancelled -> map.animate(leg.center, leg.zoom, leg.durationMillis, finished, cancelled) },
        onArrived = { map.nudge(point, content, onSettled) },
        // MapLibre may cancel the animation before reporting the drag. Release the viewport
        // here, but only a completed flight may report that the requested camera was applied.
        onInterrupted = {
            pendingCommand = null
            state.cameraMoving = false
            state.cameraRevision++
        },
    )
}
