package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.ui.platform.LocalView
import cn.anitabi.navigator.core.model.GeoPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Asks the map on screen to leave: fly out towards [destination] (stored WGS84), then capture itself. */
data class DiscoveryDeparture(val sequence: Long, val destination: GeoPoint, val zoom: Float)

/** Asks a new map to open where the last one stopped, with [camera]'s WGS84 point at the content centre. */
data class DiscoveryArrival(val sequence: Long, val camera: DiscoveryCameraPosition)

/** What a departing map reports: where it stopped and what it showed. Either may be missing. */
class DiscoveryDeparted(val sequence: Long, val bridge: DiscoveryCameraPosition?, val cover: Bitmap?)

/** The part one map plays in a switch between AMap and Google. */
class DiscoveryMapHandoff(
    val departure: DiscoveryDeparture? = null,
    val arrival: DiscoveryArrival? = null,
    val onDeparted: (DiscoveryDeparted) -> Unit = {},
    val onArrived: (Long) -> Unit = {},
)

internal const val HANDOFF_ID = "__handoff"
private const val BRIDGE_TIMEOUT_MILLIS = 1_500L
private const val SNAPSHOT_TIMEOUT_MILLIS = 400L

/**
 * Flies the leaving map out to where both ends of the switch share the view, then captures it.
 * Reports exactly once per departure; a failed flight or capture reports what it has.
 */
@Composable
internal fun DiscoveryDepartureEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    handoff: State<DiscoveryMapHandoff?>,
    motion: DiscoveryMotion,
) {
    val host = LocalView.current
    val departure = handoff.value?.departure
    LaunchedEffect(session, departure?.sequence, state.width > 0 && state.height > 0) {
        val active = session ?: return@LaunchedEffect
        val leaving = departure ?: return@LaunchedEffect
        if (state.width <= 0 || state.height <= 0) return@LaunchedEffect
        val content = scene.padding.content(state.width, state.height)
        val bridge = try {
            val flown = withTimeoutOrNull(BRIDGE_TIMEOUT_MILLIS) { active.flyToBridge(leaving, content, state, motion) }
            // A slow flight is stopped where it is, so the capture and the bridge show the same view.
            if (flown == null) { active.flights.cancel(); active.map.stop() }
            active.contentCamera(content)
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { null }
        val cover = if (bridge == null) null else capture(active.map, host)
        handoff.value?.onDeparted?.invoke(DiscoveryDeparted(leaving.sequence, bridge, cover))
    }
}

/**
 * Opens a new map where the last one stopped, before any command runs. The arrival is reported
 * at the next rest, so the command that follows can fly from there.
 */
internal fun DiscoveryMapSession.arrive(arrival: DiscoveryArrival, content: ScreenRect, onArrived: (Long) -> Unit) {
    val centre = map.displayCoordinate(HANDOFF_ID, arrival.camera.center)
    onArrivalSettled = { onArrived(arrival.sequence) }
    map.focus(centre, arrival.camera.zoom.coerceIn(map.minZoom, map.maxZoom), content)
}

/** Out to the zoom that shows both ends; a short switch only steps back from where it is. */
private suspend fun DiscoveryMapSession.flyToBridge(
    leaving: DiscoveryDeparture,
    content: ScreenRect,
    state: DiscoveryMapState,
    motion: DiscoveryMotion,
) {
    flights.cancel()
    val destination = map.displayCoordinate(HANDOFF_ID, leaving.destination)
    val camera = map.camera()
    val legs = map.planFlightTo(destination, leaving.zoom.coerceIn(map.minZoom, map.maxZoom), content, state.width, state.height, motion)
    val leg = when {
        legs.size > 1 -> legs.first()
        legs.isNotEmpty() -> DiscoveryFlightLeg(worldMidpoint(camera.center, destination), minOf(camera.zoom, leaving.zoom),
            FLIGHT_SHORT_MIN_MILLIS)
        else -> return
    }
    suspendCancellableCoroutine { continuation ->
        val done = { if (continuation.isActive) continuation.resume(Unit) }
        flights.start(
            listOf(leg),
            fly = { next, finished, cancelled -> map.animate(next.center, next.zoom, next.durationMillis, finished, cancelled) },
            onArrived = done,
            // Stopped part way, the switch carries on from wherever the map is.
            onInterrupted = done,
        )
    }
}

/** The WGS84 point at the centre of [content], with the camera's zoom, bearing and tilt. */
private fun DiscoveryMapSession.contentCamera(content: ScreenRect): DiscoveryCameraPosition? {
    val camera = map.camera()
    val centre = map.fromScreen(content.center) ?: return null
    return DiscoveryCameraPosition(map.sourceCoordinate(centre), camera.zoom, camera.bearing, camera.tilt)
}

private suspend fun capture(map: DiscoveryMapAdapter, host: View): Bitmap? {
    val sdk = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MILLIS) {
        suspendCancellableCoroutine<Bitmap?> { continuation ->
            try { map.snapshot { if (continuation.isActive) continuation.resume(it) } }
            catch (_: RuntimeException) { continuation.resume(null) }
        }
    }
    return sdk ?: captureMapPixels(host)
}
