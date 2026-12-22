package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState

/** A made-up trip from a start to two stops, for the tests of the navigation screen. */
internal object NavigationFixtures {
    val start = PilgrimagePoint("start", "Start", GeoPoint(1.0, 1.0))
    val a = PilgrimagePoint("a", "Stop A", GeoPoint(1.1, 1.1))
    val b = PilgrimagePoint("b", "Stop B", GeoPoint(1.2, 1.2))

    fun running(plan: TourPlan, state: NavigationState, legIndex: Int = 0) = NavigationRuntimeState(
        plan = plan,
        progress = NavigationProgress(tourId = plan.id, legIndex = legIndex, state = state),
        instruction = "",
        isRunning = true,
    )

    fun leg(from: PilgrimagePoint, to: PilgrimagePoint, destination: String?) = TourLeg(
        from = from.coordinate,
        to = to.coordinate,
        mode = TravelMode.WALK,
        geometry = listOf(from.coordinate, to.coordinate),
        steps = emptyList(),
        distanceMeters = 1.0,
        durationSeconds = 1.0,
        source = "test",
        destinationPointId = destination,
    )

    fun plan(
        legs: List<TourLeg> = listOf(leg(start, a, a.id), leg(a, b, b.id)),
        mode: TravelMode = TravelMode.WALK,
        provider: MapProvider = MapProvider.GOOGLE,
    ) = TourPlan(
        id = "tour",
        anime = Anime(1L, "Anime"),
        selectedPoints = listOf(start, a, b),
        orderedPoints = listOf(start, a, b),
        legs = legs.map { it.copy(mode = mode) },
        mode = mode,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 1.0,
        attribution = emptyList(),
        mapProvider = provider,
    )

    /** A piece of a transit trip; [to] is the place it ends at, and most pieces end at none. */
    fun walk(meters: Double = 1.0, seconds: Double = 1.0, to: PilgrimagePoint? = null) =
        leg(start, to ?: a, to?.id).copy(distanceMeters = meters, durationSeconds = seconds)

    fun taxi(meters: Double = 1.0, seconds: Double = 1.0, to: PilgrimagePoint? = null) =
        walk(meters, seconds, to).copy(mode = TravelMode.DRIVE)

    fun ride(details: TransitLegDetails?, meters: Double = 1.0, seconds: Double = 1.0) =
        walk(meters, seconds).copy(mode = TravelMode.TRANSIT, transit = details)

    /** A transit trip; each of its [legs] keeps how it is travelled. */
    fun transitPlan(vararg legs: TourLeg) = plan(mode = TravelMode.TRANSIT).copy(legs = legs.toList())
}
