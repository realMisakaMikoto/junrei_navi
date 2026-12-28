package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode

/** A replan starting at the interchange keeps the vehicle that is carrying the user. */
internal data class ConnectionChange(
    val ride: TransitLegDetails,
    val origin: GeoPoint,
    val startMillis: Long,
    val keepRide: TourLeg? = null,
    val accessSeconds: Double = 0.0,
)

/** Only a sustained shortfall warrants replacing the route. A stale fix or a delay cancels the prediction. */
internal class ConnectionRisk {
    private var observed: Pair<Int, String?>? = null
    private var since = 0L
    private var last = 0L
    var warning = false
        private set

    fun check(plan: TourPlan, update: NavigationUpdate, now: Long): ConnectionChange? {
        val progress = update.progress
        val change = predict(plan, update, now)
        warning = change != null
        val key = change?.let { progress.legIndex to it.ride.departureTime }
        if (key != observed || now - last !in 0..30_000) since = now
        observed = key
        last = now
        return change?.takeIf { now - since >= 15_000 }
    }

    private fun predict(plan: TourPlan, update: NavigationUpdate, now: Long): ConnectionChange? {
        val progress = update.progress
        if (plan.mode != TravelMode.TRANSIT || progress.state != NavigationState.NAVIGATING ||
            update.hasOldTimes || update.isOnEarlierRide || progress.offRouteSinceEpochMillis != null ||
            update.boarding == Boarding.MISSED || update.isLocationLost
        ) return null
        val way = plan.wayFrom(progress.legIndex)
        val current = way.firstOrNull() ?: return null
        val ahead = way.drop(1)
        val ride = ahead.firstNotNullOfOrNull(TourLeg::transit) ?: return null
        val departure = ride.departureTime?.let(::timetableMillisOrNull) ?: return null
        if (ride.cancelled) return null
        val transfer = ahead.takeWhile { it.transit == null }.sumOf { it.durationSeconds }
        val change: ConnectionChange
        val seconds: Double
        if (current.transit != null) {
            if (update.boarding != Boarding.ABOARD || current.transit.cancelled) return null
            val arrival = current.transit.arrivalTime?.let(::timetableMillisOrNull) ?: return null
            if (arrival <= now) return null
            change = ConnectionChange(ride, current.to, arrival, current)
            seconds = transfer
        } else {
            if (current.mode != TravelMode.WALK || update.boarding == Boarding.ABOARD) return null
            val fix = update.currentLocation ?: return null
            if (locationFixQuality(update.currentLocationAccuracyMeters ?: return null) != LocationFixQuality.PRECISE) return null
            val position = update.routePosition ?: return null
            if (position.lengthMeters <= 0 || position.leftMeters < 50 || position.offsetMeters > 60) return null
            // Allow a faster walker than the planning estimate before declaring the ride unreachable.
            seconds = transfer + minOf(position.leftMeters / 2.0, current.durationSeconds * position.leftMeters / position.lengthMeters)
            change = ConnectionChange(ride, fix, now)
        }
        return change.copy(accessSeconds = seconds).takeIf { change.startMillis + seconds * 1000 > departure + 30_000 }
    }
}
