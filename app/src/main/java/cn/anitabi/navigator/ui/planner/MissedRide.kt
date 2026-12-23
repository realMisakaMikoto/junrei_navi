package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import java.time.Instant

/**
 * The first ride of this route when it has left by [now]: guidance would lead to a train that is
 * gone. Only a ride with a time of its own can be missed. AMap names none, and what it gives as the
 * departure of the whole trip is the moment it was asked for.
 */
internal fun TourPlan.missedRide(now: Instant): TransitLegDetails? {
    val (ride, departure) = legs.firstNotNullOfOrNull { leg ->
        val ride = leg.transit
        ride?.departureTime?.let(::timetableMillisOrNull)?.let { ride to it }
    } ?: return null
    return ride.takeIf { departure < now.toEpochMilli() }
}

/**
 * Lets the trip leave now instead of at the time that was chosen, which would only find the ride
 * that has left once more. A saved trip keeps its settings here; planning it again sees to its time.
 */
internal fun PlannerViewModel.leaveNow() {
    val current = state.value
    if (current.isSavedTrip || current.transitTimeMode == TransitTimeMode.NOW) return
    clearPlan()
    setTransitSchedule(TransitTimeMode.NOW, current.transitDate, current.transitTime)
}
