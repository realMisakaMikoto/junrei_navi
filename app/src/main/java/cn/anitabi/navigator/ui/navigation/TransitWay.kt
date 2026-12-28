package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.legAhead
import cn.anitabi.navigator.core.navigation.startComingLast
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.supportsBusArrivals
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy

/** Somebody else drives, by a timetable or not; all that is known of the ride may be that it is one. */
internal fun TourLeg.isRide(): Boolean = transit != null || mode == TravelMode.TRANSIT

/** The legs from [from] on that lead to the next chosen place, however many walks and rides that takes. */
internal fun TourPlan.legsToNextPlace(from: Int): List<TourLeg> {
    val ahead = legs.drop(from.coerceAtLeast(0))
    val arrival = ahead.indexOfFirst { it.destinationPointId != null }
    return if (arrival < 0) ahead else ahead.take(arrival + 1)
}

/**
 * The first of these legs, with those after it that only go on with the same walk. Routes come with
 * one leg for a walk; one in several legs would still be one walk for the user.
 */
internal fun List<TourLeg>.sameWalk(): List<TourLeg> {
    val first = firstOrNull() ?: return emptyList()
    return if (first.isRide()) take(1) else takeWhile { !it.isRide() && it.mode == first.mode }
}

/**
 * How far these walks and rides go together. Null where one that is no walk has no length: the walks
 * alone would pass for the whole way.
 */
internal fun List<TourLeg>.lengthIfKnown(): Double? =
    if (any { it.mode != TravelMode.WALK && it.distanceMeters <= 0.0 }) null else sumOf(TourLeg::distanceMeters)

/**
 * Where the walk or the taxi at the start of [part] leads: the station of the next ride, the place,
 * or at the end of a round trip its start. [part] is the way to the next place from there on.
 */
internal fun goalOf(plan: TourPlan, part: List<TourLeg>): String {
    val place = placeName(plan, part.last().destinationPointId) ?: GuidanceCopy.START
    val next = part.getOrNull(part.sameWalk().size) ?: return place
    if (part.first().mode == TravelMode.WALK && next.mode == TravelMode.DRIVE) return GuidanceCopy.PICK_UP
    // A taxi stops near the station or the place, and the last steps are on foot.
    val ride = part.firstOrNull(TourLeg::isRide) ?: return place
    return ride.transit?.departureStop ?: NavigationCopy.DEPARTURE_STOP
}

/**
 * The place the user is on the way to, with walks to stations and rides in between; at a place it
 * is the one after it. Null on the way back to the start. A trip that still waits for its route
 * goes on to the first place that is not reached yet, and one at the end of it to a start left out.
 */
internal fun headedForId(plan: TourPlan, state: NavigationRuntimeState): String? {
    if (plan.legs.isEmpty()) {
        return plan.orderedPoints.firstOrNull { it.id !in state.progress?.completedPointIds.orEmpty() }?.id
    }
    val way = legsAhead(plan, state)
    if (way.isNotEmpty()) return way.last().destinationPointId
    return state.progress?.let(plan::startComingLast)?.id ?: plan.legs.last().destinationPointId
}

/** The way to the next place from the leg under way on; at a place, or stopped at one, from the leg after it. */
private fun legsAhead(plan: TourPlan, state: NavigationRuntimeState): List<TourLeg> =
    plan.legsToNextPlace(state.progress?.let { plan.legAhead(it) } ?: 0)

internal fun headedForName(plan: TourPlan, state: NavigationRuntimeState): String? = placeName(plan, headedForId(plan, state))

/** The ride the card has the timetable of. */
internal data class CardRide(
    val details: TransitLegDetails,
    /** False while the user still walks to its station, and on a trip that was stopped. */
    val isUnderWay: Boolean,
)

/**
 * The ride under way, or the one the walk under way leads to. Null on the last walk to a place,
 * where the banner says all there is, and at a place, whose card says what comes next.
 */
internal fun cardRide(plan: TourPlan, state: NavigationRuntimeState): CardRide? {
    if (navigationKind(plan, state) != NavigationKind.TRANSIT || state.isTripOver) return null
    val ahead = legsAhead(plan, state)
    val ride = ahead.firstNotNullOfOrNull(TourLeg::transit) ?: return null
    return CardRide(ride, isUnderWay = state.isRunning && ahead.first().transit != null)
}

/**
 * The bus in China the user walks to or waits for. AMap and Baidu plan the way there and give no
 * times for it. Null once they sit in it.
 */
internal fun waitingBusLeg(plan: TourPlan, state: NavigationRuntimeState): TourLeg? {
    if (plan.mode != TravelMode.TRANSIT || !plan.mapProvider.supportsBusArrivals) return null
    if (!isGuided(state) || !isOnTheWay(plan, state)) return null
    if (state.isOnEarlierRide || state.boarding == Boarding.ABOARD || state.rideProgress?.onBoard == true) return null
    val ahead = legsAhead(plan, state)
    val bus = ahead.firstOrNull { it.mode != TravelMode.WALK || it.transit != null } ?: return null
    return bus.takeIf { it.provider.supportsBusArrivals && it.transit?.cancelled == false && it.vehicle() in BUSES }
}

/** A kind nobody knows counts as one: rails are always named, and a trolleybus once was not. */
private val BUSES = setOf(TransitVehicle.BUS, TransitVehicle.COACH, TransitVehicle.OTHER)

/** What the open card is about. Its list starts at the top again when this changes, and only then. */
internal data class CardPart(val placeId: String?, val ride: String?, val isRiding: Boolean)

/** The same ride planned again at another time is the same part: only its times are new. */
internal fun cardPart(plan: TourPlan, state: NavigationRuntimeState): CardPart {
    val ride = cardRide(plan, state)
    return CardPart(
        placeId = headedForId(plan, state),
        ride = ride?.details?.let { listOf(it.vehicleMode, it.line, it.departureStop, it.arrivalStop).joinToString("|") },
        isRiding = ride?.isUnderWay == true,
    )
}
