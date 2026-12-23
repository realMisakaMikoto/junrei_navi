package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.routing.TourOptimizer

/** Every leg of a test trip runs this far north from where the one before it ends: about 220 metres. */
private const val LEG_DEGREES = 0.002
private const val START_LATITUDE = 35.0
private const val LONGITUDE = 139.0

private fun northOfStart(legs: Double) = GeoPoint(START_LATITUDE + legs * LEG_DEGREES, LONGITUDE)

internal fun walkLeg(vararg words: String, to: String? = null) = bareLeg(TravelMode.WALK, words.toList(), to)

internal fun taxiLeg(vararg words: String, to: String? = null) = bareLeg(TravelMode.DRIVE, words.toList(), to)

internal fun rideLeg(ride: TransitLegDetails?, to: String? = null) = bareLeg(TravelMode.TRANSIT, emptyList(), to).copy(transit = ride)

internal fun ride(line: String? = null, direction: String? = null, from: String? = null, to: String? = null) = TransitLegDetails(
    vehicleMode = "SUBWAY",
    line = line,
    direction = direction,
    departureStop = from,
    arrivalStop = to,
)

/** A trip of [legs], whose places are called what their legs say they lead to. */
internal fun testTrip(mode: TravelMode, vararg legs: TourLeg): TourPlan {
    val laid = legs.mapIndexed { index, leg -> leg.laidAt(index) }
    val places = laid.mapNotNull { leg -> leg.destinationPointId?.let { PilgrimagePoint(it, it, leg.to) } }
    return TourPlan(
        id = "trip",
        anime = Anime(1, "作品"),
        selectedPoints = places,
        orderedPoints = places,
        legs = laid,
        mode = mode,
        objective = RouteObjective.FASTEST,
        endPolicy = if (laid.lastOrNull()?.destinationPointId == null) EndPolicy.RETURN_TO_START else EndPolicy.OPEN,
        estimatedDurationSeconds = laid.sumOf(TourLeg::durationSeconds),
        attribution = emptyList(),
        initialStart = northOfStart(0.0),
    )
}

/** What guidance knows when the trip is at [legIndex] in [state]. */
internal fun TourPlan.updateAt(
    legIndex: Int,
    state: NavigationState,
    stepIndex: Int = 0,
    reached: Set<String> = emptySet(),
    instruction: String = "",
): NavigationUpdate = NavigationUpdate(
    progress = NavigationProgress(id, legIndex, stepIndex, completedPointIds = reached, state = state),
    currentLocation = null,
    target = null,
    targetPointId = legs.getOrNull(legIndex)?.destinationPointId,
    remainingDistanceMeters = 0.0,
    instruction = instruction,
    requestReroute = false,
)

private fun bareLeg(mode: TravelMode, words: List<String>, to: String?) = TourLeg(
    from = northOfStart(0.0),
    to = northOfStart(1.0),
    mode = mode,
    geometry = emptyList(),
    steps = words.map { RouteStep(it, distanceMeters = 0.0, durationSeconds = 0.0) },
    distanceMeters = 0.0,
    durationSeconds = 180.0,
    source = "TEST_ONLY",
    destinationPointId = to,
)

private fun TourLeg.laidAt(index: Int): TourLeg {
    val from = northOfStart(index.toDouble())
    val to = northOfStart(index + 1.0)
    val length = TourOptimizer.haversineMeters(from, to)
    return copy(
        from = from,
        to = to,
        geometry = listOf(from, to),
        distanceMeters = length,
        steps = steps.mapIndexed { step, it ->
            it.copy(distanceMeters = length / steps.size, coordinate = northOfStart(index + step.toDouble() / steps.size))
        },
    )
}
