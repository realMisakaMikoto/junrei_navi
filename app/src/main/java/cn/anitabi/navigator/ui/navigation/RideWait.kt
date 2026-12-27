package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.withTimesThatHold
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.planner.withDay
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter

/** From the entrance of a station to the platform, and to find it. */
private val WAY_TO_PLATFORM: Duration = Duration.ofMinutes(5)

/** A shorter wait belongs to every ride and explains nothing. */
private val LEAST_WAIT: Duration = Duration.ofMinutes(10)

/** Further ahead the clock says more than a number of minutes. */
private const val COUNTED_MINUTES = 60L

/** The ride the user is on the way to, or waits for. */
internal data class RideWait(
    val ride: TransitLegDetails,
    val departure: Instant,
    /** The last moment to set out for it; null for whoever is there, or has no time left to lose. */
    val latestStart: Instant?,
    /** How much of the time to the next place is spent waiting for rides, as far as their times are known. */
    val waiting: Duration,
) {
    val waitingWorthTelling: Duration? get() = waiting.takeIf { it >= LEAST_WAIT }
}

/**
 * What the large time on the card does not say by itself: most of the hours to the next place can be
 * spent waiting for the first train of the day. Null once that ride has left or nobody knows when it does.
 */
internal fun rideWait(plan: TourPlan, state: NavigationRuntimeState, now: Instant): RideWait? {
    if (!isGuided(state) || !isOnTheWay(plan, state)) return null
    val way = plan.legsToNextPlace(activeLegIndex(plan, state))
    val before = way.takeWhile { !it.isRide() }
    val ride = way.getOrNull(before.size)?.transit?.takeUnless { it.cancelled } ?: return null
    if (before.isEmpty() && (state.isOnEarlierRide || state.boarding == Boarding.ABOARD)) return null
    val departure = momentOf(ride.withTimesThatHold(state, now).departureTime)?.takeIf { it > now } ?: return null
    val wayThere = secondsOf(plan, state, before)
    val latestStart = departure.minus(wayThere).minus(WAY_TO_PLATFORM)
    val spare = Duration.between(now, departure).minus(wayThere).coerceAtLeast(Duration.ZERO)
    return RideWait(
        ride,
        departure,
        latestStart.takeIf { before.isNotEmpty() && it > now },
        waiting = way.drop(before.size).waitsBetweenRides().fold(spare, Duration::plus),
    )
}

/** When the ride leaves, and when to set out for it at the latest, by the clock of the places. */
internal fun RideWait.inWords(clock: PlaceClock, now: Instant): String {
    val leaves = clock.timeAt(departure)
    val departs = GuidanceCopy.departs(leaves.format(CLOCK_TIME).withDay(leaves, now))
    // The day stands before the departure already, and is said again only where it is another one.
    val latest = latestStart?.let(clock::timeAt)?.let { it.format(CLOCK_TIME).withDay(it, now, usual = leaves.toLocalDate()) }
    val minutes = Duration.between(now, departure).toMinutes().takeIf { it < COUNTED_MINUTES }
    return listOfNotNull(departs, minutes?.let(NavigationCopy::leavesIn), latest?.let(NavigationCopy::setOutBy)).joinToString("，")
}

private val CLOCK_TIME = DateTimeFormatter.ofPattern("HH:mm")

/** How long the walk or taxi under way and what follows it take to the station. */
private fun secondsOf(plan: TourPlan, state: NavigationRuntimeState, before: List<TourLeg>): Duration {
    val underWay = navigationGlance(plan, state)?.secondsLeft.takeIf { before.isNotEmpty() }
    val further = if (underWay == null) before else before.drop(before.sameWalk().size)
    return Duration.ofSeconds(((underWay ?: 0.0) + further.sumOf(TourLeg::durationSeconds)).toLong())
}

/** The waits at the stations where these legs, which begin with a ride, change to another one. */
private fun List<TourLeg>.waitsBetweenRides(): List<Duration> {
    val rides = indices.filter { this[it].transit != null }
    return rides.zipWithNext().mapNotNull { (from, to) ->
        val arrival = momentOf(this[from].transit?.arrivalTime) ?: return@mapNotNull null
        val departure = momentOf(this[to].transit?.departureTime) ?: return@mapNotNull null
        val onFoot = subList(from + 1, to).sumOf(TourLeg::durationSeconds).toLong()
        Duration.between(arrival, departure).minusSeconds(onFoot).takeUnless(Duration::isNegative)
    }
}

private fun momentOf(time: String?): Instant? = time?.let(::timetableMillisOrNull)?.let(Instant::ofEpochMilli)
