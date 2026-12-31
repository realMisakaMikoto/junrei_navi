package cn.anitabi.navigator.ui.discovery.map

import android.animation.ValueAnimator
import cn.anitabi.navigator.core.model.GeoPoint

/** Whether camera moves may animate; injectable because CI turns system animations off. */
fun interface DiscoveryMotion {
    fun enabled(): Boolean

    companion object {
        /** Follows the system "remove animations" setting. */
        val System = DiscoveryMotion { ValueAnimator.areAnimatorsEnabled() }
    }
}

/**
 * Runs flight legs one after another. Each start or [cancel] begins a new generation, so a
 * late SDK callback from an older flight can neither continue nor finish it.
 */
internal class DiscoveryFlightRunner {
    private var generation = 0L
    var isFlying: Boolean = false
        private set

    fun start(
        legs: List<DiscoveryFlightLeg>,
        fly: (leg: DiscoveryFlightLeg, onFinish: () -> Unit, onCancel: () -> Unit) -> Unit,
        onArrived: () -> Unit,
        onInterrupted: () -> Unit,
    ) {
        val flight = ++generation
        isFlying = legs.isNotEmpty()
        if (legs.isEmpty()) return onArrived()
        fun runLeg(index: Int) {
            // Each SDK leg may settle only once, even if a cancel follows a finish.
            var settled = false
            val onFinish = {
                if (flight == generation && !settled) {
                    settled = true
                    if (index + 1 < legs.size) runLeg(index + 1) else { isFlying = false; onArrived() }
                }
            }
            val onCancel = {
                if (flight == generation && !settled) {
                    settled = true
                    // An interrupted flight is over: no later callback of it may fly on.
                    cancel()
                    onInterrupted()
                }
            }
            fly(legs[index], onFinish, onCancel)
        }
        runLeg(0)
    }

    fun cancel() {
        generation++
        isFlying = false
    }
}

/**
 * Plans the flight that ends with [target] at the centre of [content] and [zoom]. Empty when
 * motion is off or the projection cannot be measured; the caller then moves without animation.
 */
internal fun DiscoveryMapAdapter.planFlightTo(
    target: GeoPoint,
    zoom: Float,
    content: ScreenRect,
    width: Int,
    height: Int,
    motion: DiscoveryMotion,
): List<DiscoveryFlightLeg> {
    if (!motion.enabled()) return emptyList()
    val camera = camera()
    val worldPixels = measuredWorldPixelsAtZoomZero(camera.center, camera.zoom, projector()) ?: return emptyList()
    val end = if (centresOnContent) target
    else contentCentredCenter(target, zoom, camera.bearing, content, width, height, worldPixels)
    val viewport = minOf(content.right - content.left, content.bottom - content.top)
    return planDiscoveryFlight(
        DiscoveryFlightRequest(camera.center, camera.zoom, end, zoom, viewport, worldPixels, minZoom),
        motionEnabled = true,
    )
}
