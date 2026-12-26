package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.WIDE_STATION_METERS
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.withTimesThatHold
import java.time.Instant

/**
 * Whether the user goes on foot at this point of the trip. Whoever waits for a ride still looks for the
 * platform with the phone in the hand, so they are on foot until they are seen on the way with it, or
 * until nobody sees them any more and it has left.
 */
internal fun isOnFoot(plan: TourPlan, state: NavigationRuntimeState, now: Instant): Boolean {
    val leg = plan.legs.getOrNull(activeLegIndex(plan, state)) ?: return plan.mode == TravelMode.WALK
    val ride = leg.transit ?: return leg.mode == TravelMode.WALK
    if (state.boarding != Boarding.UNKNOWN) return state.boarding == Boarding.MISSED
    val isAroundItsStation = state.currentLocation?.let { TourOptimizer.haversineMeters(it, leg.from) <= WIDE_STATION_METERS } == true
    if (!state.isLocationStale) return isAroundItsStation
    val departure = ride.withTimesThatHold(state, now).departureTime?.let(::timetableMillisOrNull)
    return isAroundItsStation && departure != null && now.toEpochMilli() < departure
}
