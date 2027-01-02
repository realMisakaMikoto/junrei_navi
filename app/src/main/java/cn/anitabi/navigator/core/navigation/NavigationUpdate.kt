package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress

/** What guidance knows after a position or a tick of the clock. */
data class NavigationUpdate(
    val progress: NavigationProgress,
    val currentLocation: GeoPoint?,
    val target: GeoPoint?,
    val targetPointId: String?,
    val remainingDistanceMeters: Double,
    /** What the route says for now, with how far it is; blank where it has no words, as on a ride. */
    val instruction: String,
    val requestReroute: Boolean,
    /** Changes whenever the instruction is worth speaking again: a new step, or nearing its turn. */
    val announcementKey: String = "${progress.state}:${progress.legIndex}:${progress.stepIndex}",
    /** How exact [currentLocation] is; null when this update brings no position. */
    val currentLocationAccuracyMeters: Double? = null,
    /** The shown position has not been renewed for a while, so it may be old. */
    val isLocationStale: Boolean = false,
    /** No fix that at least tells the station has come for a while. On a ride a rougher one may still renew what is shown. */
    val isLocationLost: Boolean = isLocationStale,
    /** The turn ahead on a road leg; null on rides, at places and where the route has no steps. */
    val guidance: Guidance? = null,
    /** Where on the leg under way the user is; null before the first position that tells it. */
    val routePosition: RoutePosition? = null,
    /** The rides of the route are gone, or the user is on a later one than planned, so no clock moves the trip on. */
    val hasOldTimes: Boolean = false,
    /** The user is on a ride that left before the planned one, so that one's times tell nothing of them. */
    val isOnEarlierRide: Boolean = false,
    val boarding: Boarding = Boarding.UNKNOWN,
    /** With this position the user turned out to be on the next ride. */
    val hasBoarded: Boolean = false,
    /** A new fix disagrees with the pending turn. Do not reuse that turn while the position settles. */
    val confirmingPosition: Boolean = false,
)

/** A position and when it was known, on the clock the engine is driven by. */
data class TimedLocation(val coordinate: GeoPoint, val atEpochMillis: Long)
