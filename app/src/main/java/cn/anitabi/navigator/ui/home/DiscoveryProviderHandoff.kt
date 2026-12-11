package cn.anitabi.navigator.ui.home

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.discovery.map.DiscoveryArrival
import cn.anitabi.navigator.ui.discovery.map.DiscoveryDeparted
import cn.anitabi.navigator.ui.discovery.map.DiscoveryDeparture
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapHandoff
import kotlinx.coroutines.delay

/** The leaving map's flight out, capture included; past this the switch goes straight to the new map. */
private const val DEPARTURE_TIMEOUT_MILLIS = 2_500L
/** A new map that has not opened by now is revealed as it is. */
private const val ARRIVAL_TIMEOUT_MILLIS = 3_000L
/** Lets the arriving map draw its first tiles under the cover. */
private const val COVER_HOLD_MILLIS = 150L
private const val COVER_FADE_MILLIS = 250

/**
 * Follows the map the app asks for and runs the animated switch between AMap and Google. Only
 * one live map exists at a time, so the leaving map captures itself before the new one is created.
 * Main thread only.
 */
@Stable
internal class ProviderHandoffController(initial: MapProvider) {
    var handoff by mutableStateOf<DiscoveryHandoff?>(null)
        private set
    var cover by mutableStateOf<Bitmap?>(null)
        private set
    /** Whether the map on screen was live at the last composition. */
    var mapShowing = false
    private var requested = initial
    private var sequence = 0L

    /**
     * Called while composing with the map the app asks for; returns the map to show. A second
     * switch while one runs goes straight to its map.
     */
    fun follow(target: MapProvider, request: (from: MapProvider) -> HandoffRequest): MapProvider {
        if (target != requested) {
            val from = requested
            requested = target
            val running = Snapshot.withoutReadObservation { handoff }
            handoff = if (running == null) startHandoff(++sequence, request(from)) else null
            cover = null
        }
        return handoff?.shownProvider ?: target
    }

    fun departed(report: DiscoveryDeparted) {
        val current = handoff ?: return
        if (report.sequence != current.sequence) return
        handoff = current.departed(report.sequence, report.bridge)
        cover = report.cover.takeIf { handoff != null }
    }

    fun arrived(sequence: Long) { handoff = handoff?.arrived(sequence) }

    fun revealed(sequence: Long) {
        handoff = handoff?.revealed(sequence)
        if (handoff == null) cover = null
    }

    /** A gesture or a stalled step: the switch ends on the map the app asked for. */
    fun abandon(sequence: Long? = null) {
        if (sequence != null && handoff?.sequence != sequence) return
        handoff = null
        cover = null
    }

    /** This switch as the map on screen takes part in it. */
    fun mapPart(): DiscoveryMapHandoff? {
        val current = handoff ?: return null
        return DiscoveryMapHandoff(
            departure = DiscoveryDeparture(current.sequence, current.destination.coordinate, current.destination.zoom)
                .takeIf { current.stage == HandoffStage.DEPARTING },
            arrival = current.bridge?.let { DiscoveryArrival(current.sequence, it) }
                .takeIf { current.stage != HandoffStage.DEPARTING },
            onDeparted = ::departed,
            onArrived = ::arrived,
        )
    }
}

/**
 * The leaving map's last frame over the arriving map, fading once the new map is in place, and
 * the timers that keep a stalled switch from holding the map.
 */
@Composable
internal fun ProviderHandoffCover(controller: ProviderHandoffController, mapShowing: Boolean) {
    val handoff = controller.handoff
    // Each switch starts opaque; a previous switch's fade must not leak into its first frame.
    val alpha = remember(handoff?.sequence) { Animatable(1f) }
    LaunchedEffect(handoff?.sequence, handoff?.stage, mapShowing) {
        val current = handoff ?: return@LaunchedEffect
        if (!mapShowing) return@LaunchedEffect controller.abandon(current.sequence)
        when (current.stage) {
            HandoffStage.DEPARTING -> { delay(DEPARTURE_TIMEOUT_MILLIS); controller.abandon(current.sequence) }
            HandoffStage.COVERING -> { delay(ARRIVAL_TIMEOUT_MILLIS); controller.arrived(current.sequence) }
            HandoffStage.REVEALING -> {
                delay(COVER_HOLD_MILLIS)
                alpha.animateTo(0f, tween(COVER_FADE_MILLIS))
                controller.revealed(current.sequence)
            }
        }
    }
    val cover = controller.cover ?: return
    if (!mapShowing || handoff == null || handoff.stage == HandoffStage.DEPARTING) return
    val image = remember(cover) { cover.asImageBitmap() }
    Image(
        image, contentDescription = null, contentScale = ContentScale.FillBounds,
        modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }.testTag(TestTags.MAP_HANDOFF_COVER),
    )
}
