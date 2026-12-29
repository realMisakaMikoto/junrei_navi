package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode

/** Only for rides in Japan does any route service say how they are running. */
private const val FOLLOWED_ZONE = "Asia/Tokyo"

/** A ride can still get in this long after it was expected to, before anybody says that it is late. */
private const val STILL_UNDER_WAY_MILLIS = 5 * 60_000L

private val ON_THE_WAY = setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP)

/** A ride to ask about once more: the leg it is, and when it leaves by the timetable. */
internal data class RideToFollow(val legIndex: Int, val placesReached: Int, val plannedDepartureMillis: Long)

/**
 * The ride that is under way or the next one before the next place, from shortly before it leaves
 * until it is there. Null for one that nobody follows. The rides after a place are planned again there.
 */
internal fun TourPlan.rideToFollow(progress: NavigationProgress, nowEpochMillis: Long): RideToFollow? {
    if (mode != TravelMode.TRANSIT || externalMap != null || progress.state !in ON_THE_WAY) return null
    val first = if (progress.state == NavigationState.NAVIGATING) progress.legIndex else progress.legIndex + 1
    val offset = wayFrom(first).indexOfFirst { it.transit != null }.takeIf { it >= 0 } ?: return null
    val legIndex = first.coerceAtLeast(0) + offset
    val ride = legs[legIndex].transit?.takeIf { it.departureTimeZone == FOLLOWED_ZONE && !it.cancelled } ?: return null
    val departure = ride.plannedDepartureMillis() ?: return null
    val arrival = ride.arrivalTime?.let(::timetableMillisOrNull) ?: return null
    if (nowEpochMillis < departure - LiveLooks.BEFORE_DEPARTURE_MILLIS || nowEpochMillis > arrival + STILL_UNDER_WAY_MILLIS) return null
    return RideToFollow(legIndex, progress.completedPointIds.size, departure)
}

/** Null for a train that is only an example: nobody has to be on it. */
internal fun TransitLegDetails.plannedDepartureMillis(): Long? =
    (scheduledDepartureTime ?: departureTime)?.takeUnless { isExample }?.let(::timetableMillisOrNull)

/** Whoever leaves before this is on another train. A late one can make up time, but never leaves before the timetable says. */
internal fun TransitLegDetails.earliestDepartureMillis(): Long? =
    listOfNotNull(departureTime?.let(::timetableMillisOrNull), plannedDepartureMillis()).minOrNull()

/**
 * How often the ride ahead was asked about. Once is enough where nobody follows it; one that is
 * followed can be later every few minutes.
 */
internal data class LiveLooks(
    private val ride: RideToFollow? = null,
    private val count: Int = 0,
    private val lastAtMillis: Long = 0L,
    private val isFollowed: Boolean = true,
) {
    /** On board, where only the arrival can change, less often: so there is something left for all of a long ride. */
    fun isWorthOne(next: RideToFollow, nowEpochMillis: Long, isUnderWay: Boolean = false): Boolean {
        if (next != ride) return true
        val interval = if (isUnderWay) INTERVAL_UNDER_WAY_MILLIS else INTERVAL_MILLIS
        return isFollowed && count < MOST_FOR_A_RIDE && nowEpochMillis - lastAtMillis >= interval
    }

    /** The ride of [plan] that is worth a look now, or null. */
    fun rideToAskAbout(plan: TourPlan, progress: NavigationProgress, nowEpochMillis: Long): RideToFollow? =
        plan.rideToFollow(progress, nowEpochMillis)?.takeIf {
            isWorthOne(it, nowEpochMillis, isUnderWay = plan.legs[it.legIndex].transit?.hasLeft(nowEpochMillis) == true)
        }

    fun asked(next: RideToFollow, nowEpochMillis: Long): LiveLooks =
        LiveLooks(next, if (next == ride) count + 1 else 1, nowEpochMillis)

    /** What came of the last look: whether anybody knows more than the timetable. */
    fun answered(isFollowed: Boolean): LiveLooks = copy(isFollowed = isFollowed)

    companion object {
        const val BEFORE_DEPARTURE_MILLIS = 20 * 60_000L
        const val INTERVAL_MILLIS = 5 * 60_000L
        const val INTERVAL_UNDER_WAY_MILLIS = 10 * 60_000L

        /** Every look is a query, and all users share how many there are in a day. */
        const val MOST_FOR_A_RIDE = 10
    }
}

/**
 * This plan with what [fresh], a new answer for the way from the leg at [legIndex] on, says about
 * its rides. Route geometry stays. Maps notices belong only to the returned departure.
 */
internal fun TourPlan.withNewsOf(fresh: List<TourLeg>, legIndex: Int): TourPlan {
    val rides = fresh.mapNotNull(TourLeg::transit)
    val way = legIndex until legIndex + wayFrom(legIndex).size
    return copy(
        legs = legs.mapIndexed { index, leg ->
            val ride = leg.transit
            if (index !in way || ride == null) leg else leg.copy(transit = ride.withNewsOf(rides))
        },
    )
}

/** The same train has new times. Another one of the line only tells what is wrong on the line. */
private fun TransitLegDetails.withNewsOf(rides: List<TransitLegDetails>): TransitLegDetails {
    val sameWay = rides.filter { it.line == line && it.departureStop == departureStop && it.arrivalStop == arrivalStop }
    val planned = plannedDepartureMillis()
    val same = sameWay.firstOrNull { planned != null && it.plannedDepartureMillis() == planned }
        ?: return copy(notices = (sameWay.firstOrNull()?.notices ?: notices).filterNot { it.fromGoogleMaps || it.unverifiedLegacyWarning })
    // Nobody knows for the moment where it is. It is no more on time for that than it was before.
    if (realtime && !same.realtime && !same.cancelled) return copy(notices = same.notices, laterDepartures = same.laterDepartures)
    return copy(
        departureTime = same.departureTime,
        arrivalTime = same.arrivalTime,
        scheduledDepartureTime = same.scheduledDepartureTime,
        scheduledArrivalTime = same.scheduledArrivalTime,
        realtime = same.realtime,
        cancelled = same.cancelled,
        departurePlatform = same.departurePlatform ?: departurePlatform,
        arrivalPlatform = same.arrivalPlatform ?: arrivalPlatform,
        intermediateStops = same.intermediateStops.ifEmpty { intermediateStops },
        notices = same.notices,
        laterDepartures = same.laterDepartures,
    )
}

/** Whether both lead the same way by the same rides, whatever is known by now about how those run. */
internal fun TourPlan.isSameWayAs(other: TourPlan): Boolean =
    this == other || copy(legs = legs.withoutNews()) == other.copy(legs = other.legs.withoutNews())

/** These legs without all that [withNewsOf] can change. A ride is still told from the next one of its line. */
internal fun List<TourLeg>.withoutNews(): List<TourLeg> = map { leg -> leg.copy(transit = leg.transit?.withoutNews()) }

private fun TransitLegDetails.withoutNews() = copy(
    departureTime = plannedDepartureMillis()?.toString(),
    arrivalTime = null,
    scheduledDepartureTime = null,
    scheduledArrivalTime = null,
    realtime = false,
    cancelled = false,
    departurePlatform = null,
    arrivalPlatform = null,
    intermediateStops = emptyList(),
    notices = emptyList(),
    laterDepartures = emptyList(),
)

/** This plan, made from [asked], with what [now], the same way a little later, knows about the legs both still have. */
internal fun TourPlan.withNewsSince(asked: TourPlan, now: TourPlan): TourPlan =
    copy(legs = legs.mapIndexed { index, leg -> if (leg == asked.legs.getOrNull(index)) now.legs[index] else leg })
