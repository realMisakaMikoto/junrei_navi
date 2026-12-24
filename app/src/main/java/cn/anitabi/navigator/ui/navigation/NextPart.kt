package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.startComingLast
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.planner.times
import java.time.Instant

/** What comes after the place the user is at. */
internal data class NextStop(
    /** Null when the trip leads back to where it began. */
    val name: String?,
    /** How the user gets there. A part of a transit trip without a ride in it is walked, or taken by taxi. */
    val mode: TravelMode,
    /** Null with a ride on the way, where the line and its departure tell more. */
    val meters: Double?,
    val seconds: Double?,
    /** The first ride on the way there. */
    val ride: NextRide? = null,
)

/** A ride ahead, and what it takes to get to its station. */
internal data class NextRide(
    val details: TransitLegDetails,
    val secondsBefore: Double = 0.0,
    val before: TransitVehicle = TransitVehicle.WALK,
)

internal fun nextStop(plan: TourPlan, state: NavigationRuntimeState): NextStop? {
    val way = plan.legsToNextPlace((state.progress?.legIndex ?: 0) + 1).ifEmpty { return startAsNextStop(plan, state) }
    val mode = if (plan.mode == TravelMode.TRANSIT) way.modeOnATransitTrip() else plan.mode
    val hasFigures = mode != TravelMode.TRANSIT
    return NextStop(
        name = placeName(plan, way.last().destinationPointId),
        mode = mode,
        meters = way.sumOf(TourLeg::distanceMeters).takeIf { hasFigures && it > 0.0 },
        seconds = way.sumOf(TourLeg::durationSeconds).takeIf { hasFigures && it > 0.0 },
        ride = way.firstRide(),
    )
}

/** After the last place there can still be a start that was left out. The way there is looked up when they go on. */
private fun startAsNextStop(plan: TourPlan, state: NavigationRuntimeState): NextStop? =
    state.progress?.let(plan::startComingLast)?.let { start ->
        NextStop(name = placeName(plan, start.id), mode = plan.mode, meters = null, seconds = null)
    }

private fun List<TourLeg>.modeOnATransitTrip(): TravelMode = when {
    any(TourLeg::isRide) -> TravelMode.TRANSIT
    any { it.mode == TravelMode.DRIVE } -> TravelMode.DRIVE
    else -> TravelMode.WALK
}

private fun List<TourLeg>.firstRide(): NextRide? {
    val before = takeWhile { !it.isRide() }
    val ride = getOrNull(before.size)?.transit ?: return null
    val isByTaxi = before.any { it.mode == TravelMode.DRIVE }
    return NextRide(ride, before.sumOf(TourLeg::durationSeconds), if (isByTaxi) TransitVehicle.TAXI else TransitVehicle.WALK)
}

/**
 * The way to the next place in one line: how long and how far on foot or on the road; for a ride
 * its line, where to get on and when it leaves.
 */
internal fun wayToNext(plan: TourPlan, next: NextStop, clock: PlaceClock, now: Instant): String {
    val ride = next.ride
    val parts = if (ride == null) {
        listOf(
            if (plan.mode == TravelMode.TRANSIT && next.mode == TravelMode.DRIVE) TransitVehicle.TAXI.word else modeLabel(next.mode),
            next.seconds?.let { CommonCopy.duration(minutesLeft(it)) },
            next.meters?.let(CommonCopy::distance),
        )
    } else {
        listOf(
            ride.secondsBefore.takeIf { it > 0.0 }?.let { "${ride.before.word} ${CommonCopy.duration(minutesLeft(it))}" },
            ride.details.rideInWords(),
            ride.details.departureStop?.let(NavigationCopy::boardAt),
            departureInReach(ride, now)?.let { clock.named(GuidanceCopy.departs(it), now) },
        )
    }
    return parts.filterNotNull().joinToString(" · ")
}

/**
 * When the planned ride leaves, as long as someone who sets off [now] still gets it. The route is
 * planned again when the user leaves the place, so a departure they can not make says nothing.
 */
private fun departureInReach(ride: NextRide, now: Instant): String? {
    val details = ride.details.takeUnless { it.cancelled } ?: return null
    val departure = details.departureTime?.let(::timetableMillisOrNull)?.let(Instant::ofEpochMilli) ?: return null
    if (now.plusSeconds(ride.secondsBefore.toLong()) > departure) return null
    return details.times(now).departure
}
