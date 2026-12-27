package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.max

/** Underground a position comes from the cells and the Wi-Fi of the stations, and is off by some hundred metres. */
const val RIDE_FIX_ACCURACY_METERS = 500.0

/**
 * Where on the line of the ride at [legIndex] the user was last seen, also by positions too rough for
 * anything else. A ride only goes along its line, so a rough position still tells how far it has come.
 * It is for showing only: no arrival, no change of trains and no new route may follow from it.
 */
internal data class RideSight(
    val legIndex: Int,
    val position: RoutePosition,
    val accuracyMeters: Double,
    val atMillis: Long,
    /** The last position lay clearly behind [position]. A second one in a row is believed. */
    private val isDoubted: Boolean = false,
) {
    /** After a fix at [location]; null when it can not come from this ride. */
    fun after(line: RouteLine, location: GeoPoint, accuracyMeters: Double, nowMillis: Long): RideSight? {
        val next = sightOn(legIndex, line, location, accuracyMeters, nowMillis, position.alongMeters) ?: return null
        val gained = next.position.alongMeters - position.alongMeters
        val wavering = accuracyMeters + this.accuracyMeters
        val seconds = max(0.0, (nowMillis - atMillis) / 1_000.0)
        if (gained > wavering + LocationFusion.MAX_SPEED_METERS_PER_SECOND * seconds) return null
        if (gained >= 0) return next
        val isClearlyBehind = -gained > wavering
        if (isClearlyBehind && isDoubted) return next
        // No ride goes back: the position wavers. It is still heard of, so what is shown is not old.
        return copy(atMillis = nowMillis, isDoubted = isClearlyBehind)
    }
}

/** Where a fix puts somebody on [line]; null when it is too rough, or too far beside the line to come from there. */
internal fun sightOn(
    legIndex: Int,
    line: RouteLine,
    location: GeoPoint,
    accuracyMeters: Double,
    nowMillis: Long,
    aroundMeters: Double? = null,
): RideSight? {
    if (!(accuracyMeters in 0.0..RIDE_FIX_ACCURACY_METERS)) return null
    val position = line.locate(location, aroundMeters) ?: return null
    if (position.offsetMeters > max(accuracyMeters, STATION_FIX_ACCURACY_METERS)) return null
    return RideSight(legIndex, position, accuracyMeters, nowMillis)
}
