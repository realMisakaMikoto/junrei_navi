package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer

/** A station-to-station chord is not the track. Never infer a detour from its middle alone. */
internal class TransitDeviation {
    private var previous: TourLeg? = null
    private var anchor: TimedLocation? = null
    private var stopped = false

    fun reset() {
        anchor = null
        stopped = false
    }

    fun isOffRoute(leg: TourLeg, offset: Double, fix: TimedLocation): Boolean {
        if (leg !== previous) {
            reset()
            previous = leg
        }
        val ride = leg.transit != null || leg.mode == TravelMode.TRANSIT
        val threshold = if (ride) 250.0 else leg.mode.offRouteThresholdMeters()
        if (!offset.isFinite() || offset <= threshold ||
            TourOptimizer.haversineMeters(fix.coordinate, leg.to) <= threshold ||
            TourOptimizer.haversineMeters(fix.coordinate, leg.from) <= threshold
        ) {
            reset()
            return false
        }
        if (!ride) return true
        // A sparse polyline only gives evidence if we are beyond the entire possible corridor.
        val span = TourOptimizer.haversineMeters(leg.from, leg.to)
        if (leg.geometry.size < 4 && offset < span.coerceAtLeast(500.0)) {
            reset()
            return false
        }
        val start = anchor
        if (start == null || TourOptimizer.haversineMeters(start.coordinate, fix.coordinate) > 35.0) {
            anchor = fix
            stopped = false
        } else {
            stopped = fix.atEpochMillis - start.atEpochMillis >= 30_000
        }
        return true
    }

    // While a vehicle is moving, its position is not a valid pedestrian origin.
    fun canStartHere(leg: TourLeg): Boolean = leg.transit == null && leg.mode != TravelMode.TRANSIT || stopped
}
