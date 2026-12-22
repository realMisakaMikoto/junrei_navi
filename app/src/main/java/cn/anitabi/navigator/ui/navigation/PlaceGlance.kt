package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import java.time.Instant

private const val MILLIS_PER_SECOND = 1_000.0

/** The large figures of the card: how far the next place is, and how long it takes to get there. */
internal data class PlaceGlance(
    val distanceMeters: Double,
    /** Null where nobody can tell, as on a ride without a timetable. */
    val secondsLeft: Double?,
    /** False where no timetable says when a ride on the way leaves: the time is then only the length of the way. */
    val isExact: Boolean = true,
)

/** When the user gets there, by the clock of the places; null where nobody can tell. */
internal fun PlaceGlance.arrival(clock: PlaceClock, now: Instant): String? =
    secondsLeft?.takeIf { isExact }?.let { clock.named(arrivalClock(it, clock.timeAt(now)), now) }

/**
 * On the road the leg under way ends at the next place. A transit trip has walks and rides in
 * between, and the banner tells about the one under way, so the card looks ahead to the place.
 * When the user gets there the timetable knows, the wait for the ride included.
 */
internal fun placeGlance(plan: TourPlan, state: NavigationRuntimeState, now: Instant): PlaceGlance? {
    val glance = navigationGlance(plan, state) ?: return null
    val way = plan.legsToNextPlace(activeLegIndex(plan, state))
    val rest = way.drop(way.sameWalk().size)
    val distance = glance.distanceMeters + rest.sumOf(TourLeg::distanceMeters)
    if (way.any(TourLeg::hasTimetable)) return PlaceGlance(distance, way.secondsByTimetable(now))
    val seconds = glance.secondsLeft?.plus(rest.sumOf(TourLeg::durationSeconds))
    return PlaceGlance(distance, seconds, isExact = way.none(TourLeg::isRide))
}

/**
 * True where the times of the ride on the card are by another clock than the phone's and nothing
 * above them says so. While the app leads, the header names it together with the arrival, as long
 * as it knows one; the header of a trip that waits has no times.
 */
internal fun rideNamesItsClock(plan: TourPlan, state: NavigationRuntimeState, clock: PlaceClock, now: Instant): Boolean {
    val headerSaysArrival = isGuided(state) && placeGlance(plan, state, now)?.arrival(clock, now) != null
    return clock.isElsewhere(now) && !headerSaysArrival
}

private fun TourLeg.hasTimetable(): Boolean = transit?.departureTime != null || transit?.arrivalTime != null

/**
 * From [now] to the end of these legs: the arrival of their last ride, and the walk after it. Null
 * when the next ride has left without the user or does not run, because then another one counts. A
 * ride that is late still has that walk after it.
 */
private fun List<TourLeg>.secondsByTimetable(now: Instant): Double? {
    val ahead = if (first().transit != null) drop(1) else this
    val departure = ahead.firstNotNullOfOrNull(TourLeg::transit)?.departureTime?.let(::timetableMillisOrNull)
    if (departure != null && departure < now.toEpochMilli() || any { it.transit?.cancelled == true }) return null
    val last = indexOfLast { it.transit != null }
    val arrival = this[last].transit?.arrivalTime?.let(::timetableMillisOrNull) ?: return null
    val riding = ((arrival - now.toEpochMilli()) / MILLIS_PER_SECOND).coerceAtLeast(0.0)
    return (riding + drop(last + 1).sumOf(TourLeg::durationSeconds)).takeIf { it > 0.0 }
}
