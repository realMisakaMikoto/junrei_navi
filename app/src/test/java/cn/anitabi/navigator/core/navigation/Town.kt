package cn.anitabi.navigator.core.navigation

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
import cn.anitabi.navigator.core.routing.TourOptimizer
import java.time.Instant

/** A made-up town in the sea of numbers only: its places in metres north and east of the first station. */
internal object Town {
    const val DEPARTURE = 1_797_000_000_000L
    const val ARRIVAL = DEPARTURE + 1_200_000L
    const val WALK_TO_IT = 0
    const val RIDE = 1
    const val LAST_WALK = 2
    const val METERS_PER_SECOND_ON_FOOT = 1.25
    private const val METERS_PER_DEGREE = 111_195.0

    val first = at(0, 0)
    val station = at(10_000, 0)

    /** AMap knows no times at all. */
    val withoutTimes = TransitLegDetails(vehicleMode = "SUBWAY")
    val withTimes = withoutTimes.copy(
        departureTime = Instant.ofEpochMilli(DEPARTURE).toString(),
        arrivalTime = Instant.ofEpochMilli(ARRIVAL).toString(),
    )

    fun at(north: Int, east: Int) = GeoPoint(north / METERS_PER_DEGREE, east / METERS_PER_DEGREE)

    fun GeoPoint.metres(): String = "${Math.round(latitude * METERS_PER_DEGREE)}, ${Math.round(longitude * METERS_PER_DEGREE)}"

    /**
     * A few steps to the first station, the [ride] to the other one, and [lastWay] to the place. Its
     * streets can have names, and other legs can come [between] the ride and that way.
     */
    fun trip(
        ride: TransitLegDetails,
        lastWay: List<GeoPoint>,
        streetNames: List<String> = emptyList(),
        between: List<TourLeg> = emptyList(),
    ): TourPlan {
        val goal = PilgrimagePoint("b", "b", lastWay.last())
        val streets = streetNames.mapIndexed { index, name -> RouteStep(name, 100.0, 80.0, coordinate = lastWay[index]) }
        return TourPlan(
            id = "tour",
            anime = Anime(1, "TEST_ONLY"),
            selectedPoints = listOf(goal),
            orderedPoints = listOf(goal),
            legs = listOf(
                leg(listOf(at(-20, 0), first)),
                leg(listOf(first, station)).copy(mode = TravelMode.TRANSIT, transit = ride),
            ) + between + leg(lastWay).copy(destinationPointId = goal.id, steps = streets),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 1.0,
            attribution = listOf("TEST_ONLY"),
            initialStart = at(-20, 0),
            dwellMinutes = 15,
        )
    }

    fun leg(way: List<GeoPoint>) = TourLeg(
        from = way.first(),
        to = way.last(),
        mode = TravelMode.WALK,
        geometry = way,
        steps = emptyList(),
        distanceMeters = way.zipWithNext(TourOptimizer::haversineMeters).sum(),
        durationSeconds = 1.0,
        source = "TEST_ONLY",
        destinationPointId = null,
    )
}

/** Guidance on the leg at [legIndex], as a rule some minutes after the ride has left, told every second where the user is. */
internal class GuidedInTown(
    private val trip: TourPlan,
    legIndex: Int,
    hasOldTimes: Boolean = false,
    startsAt: Long = Town.DEPARTURE + 150_000L,
) {
    var engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex, state = NavigationState.NAVIGATING), hasOldTimes)
        private set
    private var now = startsAt

    fun move(metersPerSecond: Double, vararg way: GeoPoint, roughEvery: Int = Int.MAX_VALUE): List<NavigationUpdate> =
        way.toList().zipWithNext { from, to ->
            val seconds = (TourOptimizer.haversineMeters(from, to) / metersPerSecond).toInt()
            (0..seconds).map { second ->
                seen(between(from, to, second.toDouble() / seconds), if (second % roughEvery == roughEvery - 1) 55.0 else 10.0)
            }
        }.flatten()

    /** What guidance says as soon as it knows of [place], before the next second begins. */
    fun seenAt(place: GeoPoint): NavigationUpdate = engine.onLocation(place, now, accuracyMeters = 10.0)

    fun stand(place: GeoPoint, seconds: Int, accuracyMeters: Double = 10.0) = repeat(seconds) { seen(place, accuracyMeters) }

    /** The phone says where it is only every [everySeconds]. */
    fun standSeldomSeen(place: GeoPoint, times: Int, everySeconds: Int) = repeat(times) {
        waitUntil(now + (everySeconds - 1) * 1_000L)
        seen(place, accuracyMeters = 10.0)
    }

    /** Another engine goes on, as after a change of the later places, and is asked at once how far the trip is. */
    fun changeLaterPlaces(): NavigationUpdate {
        val before = engine
        engine = NavigationEngine(trip, before.progress).also { it.takeOverFrom(before) }
        return engine.onTick(now)
    }

    /** The user ends the trip and goes on with it while the app still knows the route: a new engine starts from what is stored. */
    fun endAndContinue(): NavigationUpdate {
        engine = NavigationEngine(trip, trip.stoppedAt(engine.progress))
        return engine.start()
    }

    fun seen(place: GeoPoint, accuracyMeters: Double = 10.0): NavigationUpdate {
        engine.onLocation(place, now, accuracyMeters)
        now += 1_000L
        return engine.onTick(now)
    }

    fun waitUntil(millis: Long): NavigationUpdate {
        while (now < millis) {
            now += 1_000L
            engine.onTick(now)
        }
        return engine.onTick(now)
    }

    private fun between(from: GeoPoint, to: GeoPoint, share: Double) = GeoPoint(
        from.latitude + (to.latitude - from.latitude) * share,
        from.longitude + (to.longitude - from.longitude) * share,
    )
}
