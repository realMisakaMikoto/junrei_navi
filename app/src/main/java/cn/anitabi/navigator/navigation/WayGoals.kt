package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.TransitCopy

/** Somebody else drives; all that is known of the ride may be that it is one. */
internal val TourLeg.isRide: Boolean get() = transit != null || mode == TravelMode.TRANSIT

/** The place's own name, without the work it belongs to; null for an id that is no place of the trip. */
internal fun TourPlan.placeName(id: String?): String? =
    id?.let { selectedPoints.firstOrNull { point -> point.id == it } }?.let { placeNameOf(it.name).name }

/** The place that [way] leads to; without one it goes back to the start. */
internal fun TourPlan.goalOf(way: List<TourLeg>): String = placeName(way.lastOrNull()?.destinationPointId) ?: GuidanceCopy.START

/**
 * Where the walk or the taxi at the beginning of [way] ends: at the station of the next ride, at
 * the place, or at the start. A walk to a taxi ends where that waits. A taxi stops near the station
 * or the place, and the last steps to it are on foot.
 */
internal fun TourPlan.walkGoalOf(way: List<TourLeg>): String {
    val first = way.firstOrNull() ?: return GuidanceCopy.START
    val next = way.firstOrNull { it.isRide || it.mode != first.mode } ?: return goalOf(way)
    if (first.mode == TravelMode.WALK && next.mode == TravelMode.DRIVE) return NavigationMessageCopy.PICK_UP
    val ride = way.firstOrNull(TourLeg::isRide) ?: return goalOf(way)
    return ride.transit?.departureStop?.takeIf(String::isNotBlank) ?: NavigationCopy.DEPARTURE_STOP
}

/** Use only gates belonging to the rides directly adjacent to this walk, never across a visit. */
internal fun TourPlan.walkGates(index: Int): List<String> {
    if (legs.getOrNull(index)?.mode != TravelMode.WALK || mode != TravelMode.TRANSIT) return emptyList()
    var from = index - 1
    while (from >= 0 && legs[from].mode == TravelMode.WALK && legs[from].destinationPointId == null) from--
    val exit = legs.getOrNull(from)?.takeIf { it.destinationPointId == null }?.transit?.arrivalExit
    var to = index
    while (to < legs.size && legs[to].mode == TravelMode.WALK && legs[to].destinationPointId == null) to++
    val entrance = legs.getOrNull(to)?.transit?.departureEntrance
    return listOfNotNull(
        exit?.takeIf(String::isNotBlank)?.let(TransitCopy::exit),
        entrance?.takeIf(String::isNotBlank)?.let(TransitCopy::entrance),
    )
}
