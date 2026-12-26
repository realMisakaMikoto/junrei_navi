package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer

/** How far ahead of a turn it is announced a second time. */
internal fun TravelMode.preannounceMeters(): Double = when (this) {
    TravelMode.DRIVE -> 200.0
    TravelMode.BIKE -> 80.0
    TravelMode.WALK -> 50.0
    TravelMode.TRANSIT -> 0.0
}

/** Further than anyone goes to find the angle of a scene, or with a car to find a place to park. */
internal fun TravelMode.leaveRadiusMeters(): Double = when (this) {
    TravelMode.DRIVE -> 500.0
    TravelMode.BIKE, TravelMode.WALK, TravelMode.TRANSIT -> 80.0
}

/** In a station somebody still walks about at the place, and their position jumps further than elsewhere. */
private const val LEAVE_STATION_METERS = 200.0

/** How far somebody goes from the place with this id before they have left it. */
internal fun TourPlan.leaveRadiusMeters(pointId: String?): Double =
    if (isStation(pointId)) maxOf(LEAVE_STATION_METERS, mode.leaveRadiusMeters()) else mode.leaveRadiusMeters()

internal fun TravelMode.leaveConfirmationMillis(): Long = when (this) {
    TravelMode.DRIVE -> 30_000L
    TravelMode.BIKE, TravelMode.WALK, TravelMode.TRANSIT -> 10_000L
}

internal fun TravelMode.offRouteThresholdMeters(): Double = when (this) {
    TravelMode.DRIVE -> 100.0
    TravelMode.BIKE, TravelMode.WALK -> 60.0
    TravelMode.TRANSIT -> Double.POSITIVE_INFINITY
}

/**
 * Whether nobody seen at [from] can have been at [to] so soon after. Satellites jump for some seconds: after
 * longer than that the new position is believed, as when somebody comes up from the underground.
 */
internal fun TravelMode.hasGoneAstray(from: TimedLocation, to: TimedLocation): Boolean {
    val seconds = (to.atEpochMillis - from.atEpochMillis) / 1_000.0
    if (seconds !in 0.0..STRAY_SECONDS) return false
    return TourOptimizer.haversineMeters(from.coordinate, to.coordinate) > WAVERING_METERS + fastestMetersPerSecond() * seconds
}

private const val STRAY_SECONDS = 20.0

/** Two positions of somebody who stands still are that far apart at times. */
private const val WAVERING_METERS = 30.0

/** As fast as anybody gets on: running, on a bike, on a motorway, on a train. */
private fun TravelMode.fastestMetersPerSecond(): Double = when (this) {
    TravelMode.WALK -> 5.0
    TravelMode.BIKE -> 12.0
    TravelMode.DRIVE -> 40.0
    TravelMode.TRANSIT -> LocationFusion.MAX_SPEED_METERS_PER_SECOND
}
