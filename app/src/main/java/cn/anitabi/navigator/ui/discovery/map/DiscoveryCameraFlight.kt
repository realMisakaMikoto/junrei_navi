package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.abs
import kotlin.math.log2

/** One animated camera move: where to centre, at which zoom, over how long. */
internal data class DiscoveryFlightLeg(val center: GeoPoint, val zoom: Float, val durationMillis: Int)

/**
 * A camera flight from [start] to [end]. [viewportPixels] is the shorter side of the visible
 * content; [worldPixelsAtZoomZero] comes from the SDK's projection.
 */
internal data class DiscoveryFlightRequest(
    val start: GeoPoint,
    val startZoom: Float,
    val end: GeoPoint,
    val endZoom: Float,
    val viewportPixels: Float,
    val worldPixelsAtZoomZero: Double,
    val minZoom: Float,
)

internal const val FLIGHT_SHORT_MIN_MILLIS = 700
internal const val FLIGHT_SHORT_MAX_MILLIS = 1_000
internal const val FLIGHT_BRIDGE_OUT_MILLIS = 900
internal const val FLIGHT_BRIDGE_IN_MILLIS = 1_100

/** Zoom levels over which a short flight's duration grows from its minimum to its maximum. */
private const val SHORT_FLIGHT_ZOOM_RANGE = 6f
/** Both ends share the view at the bridge, with some margin round them. */
private const val BRIDGE_VIEW_FILL = .6f
/** A bridge barely wider than the lower end is not worth a second leg. */
private const val MIN_BRIDGE_ZOOM_OUT = .75f

/**
 * Plans a flight the way Google Maps moves to "my location": a single smooth move when both
 * ends fit on screen at the wider of the two zooms, otherwise out to a zoom that shows both
 * and back in. An empty plan means "move without animation", as when system animations are off.
 */
internal fun planDiscoveryFlight(request: DiscoveryFlightRequest, motionEnabled: Boolean): List<DiscoveryFlightLeg> {
    if (!motionEnabled || request.viewportPixels <= 0f || request.worldPixelsAtZoomZero <= 0.0) return emptyList()
    val distance = worldDistance(request.start, request.end)
    val lowZoom = minOf(request.startZoom, request.endZoom)
    val spanAtLowZoom = distance * worldPixels(request.worldPixelsAtZoomZero, lowZoom)
    val zoomChange = abs(request.endZoom - request.startZoom)
    val bridgeZoom = if (distance > 0.0) {
        log2(request.viewportPixels * BRIDGE_VIEW_FILL / (distance * request.worldPixelsAtZoomZero)).toFloat()
            .coerceIn(request.minZoom, lowZoom)
    } else lowZoom
    if (spanAtLowZoom <= request.viewportPixels || lowZoom - bridgeZoom < MIN_BRIDGE_ZOOM_OUT) {
        val stretch = maxOf(zoomChange / SHORT_FLIGHT_ZOOM_RANGE, (spanAtLowZoom / request.viewportPixels).toFloat())
        val duration = FLIGHT_SHORT_MIN_MILLIS +
            ((FLIGHT_SHORT_MAX_MILLIS - FLIGHT_SHORT_MIN_MILLIS) * stretch.coerceIn(0f, 1f)).toInt()
        return listOf(DiscoveryFlightLeg(request.end, request.endZoom, duration))
    }
    return listOf(
        DiscoveryFlightLeg(worldMidpoint(request.start, request.end), bridgeZoom, FLIGHT_BRIDGE_OUT_MILLIS),
        DiscoveryFlightLeg(request.end, request.endZoom, FLIGHT_BRIDGE_IN_MILLIS),
    )
}
