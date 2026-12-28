package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import java.time.OffsetDateTime

/** A timetable time as epoch milliseconds; null when it is not a time with an offset. */
internal fun timetableMillisOrNull(value: String): Long? = runCatching {
    OffsetDateTime.parse(value).toInstant().toEpochMilli()
}.getOrNull()

/** Whether this ride has left by the timetable; false as well where that does not say when it leaves. */
internal fun TransitLegDetails.hasLeft(nowEpochMillis: Long): Boolean =
    departureTime?.let(::timetableMillisOrNull)?.let { it <= nowEpochMillis } == true

/** Whether this ride should be at its last station by now. A late one is still on its way there. */
internal fun TransitLegDetails.isDue(nowEpochMillis: Long): Boolean =
    arrivalTime?.let(::timetableMillisOrNull)?.let { it <= nowEpochMillis } == true

/**
 * This ride with no more times than still hold. With old times it has left without the user, and the
 * later one they wait for or sit in goes at others. One that can still be caught keeps its own.
 */
internal fun TransitLegDetails.withTimesThatHold(hasOldTimes: Boolean, nowEpochMillis: Long): TransitLegDetails =
    if (hasOldTimes && hasLeft(nowEpochMillis)) withoutTimes() else this

/** This ride where nobody knows when it leaves and when it gets there. */
internal fun TransitLegDetails.withoutTimes(): TransitLegDetails = copy(
    departureTime = null,
    arrivalTime = null,
    scheduledDepartureTime = null,
    scheduledArrivalTime = null,
    intermediateStops = intermediateStops.map { RideStop(it.name, coordinate = it.coordinate) },
    laterDepartures = emptyList(),
    realtime = false,
)

/**
 * When the ride after the leg at [legIndex] leaves, if that leg is a walk to a ride that has a
 * departure time. A walk to a chosen place is not one: it ends only where the place is, so the
 * timetable never skips a place.
 */
internal fun TourPlan.nextRideDepartureMillis(legIndex: Int): Long? {
    val walk = legs.getOrNull(legIndex) ?: return null
    if (mode != TravelMode.TRANSIT || walk.transit != null || walk.destinationPointId != null) return null
    return legs.getOrNull(legIndex + 1)?.transit?.departureTime?.let(::timetableMillisOrNull)
}

/**
 * True when the leg at [legIndex] can end with no position at all: a ride with an arrival time,
 * or a walk to a ride with a departure time.
 */
internal fun TourPlan.legEndsByTimetable(legIndex: Int): Boolean {
    val leg = legs.getOrNull(legIndex) ?: return false
    val hasArrivalTime = leg.transit?.arrivalTime?.let(::timetableMillisOrNull) != null
    return hasArrivalTime || nextRideDepartureMillis(legIndex) != null
}
