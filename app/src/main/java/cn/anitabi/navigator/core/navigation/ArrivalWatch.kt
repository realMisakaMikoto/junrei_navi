package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.isBetweenStations
import cn.anitabi.navigator.core.model.isStationName
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlin.math.hypot

/** What a leg leads to. A station is large, and nobody is seen exactly inside of it. */
internal enum class Goal {
    STATION_ON_FOOT,
    STOP_ON_FOOT,
    STATION_BY_RIDE,
    STOP_BY_RIDE,

    /** The end of a ride whose times say nothing: only the position can end it. */
    ANY_BY_RIDE_WITHOUT_TIMES,
    PLACE,

    /** A place of the trip that is a station itself. */
    STATION_AS_PLACE,
}

/** The end of the leg at [legIndex], [wayMeters] from where it begins, and when its ride gets there. */
internal data class LegEnd(
    val legIndex: Int,
    val goal: Goal,
    val at: GeoPoint,
    val wayMeters: Double,
    val arrivalMillis: Long? = null,
    /** Where the user was when the leg began. Being seen there says that the way is still ahead, however short it is. */
    val beginnings: List<GeoPoint> = emptyList(),
    /** By bicycle or car: standing still is a red light there, and no arrival. */
    val isOnWheels: Boolean = false,
)

/** [timesHold] says whether the timetable of a ride tells of the user, and [seenAt] where they were seen before the leg began. */
internal fun TourPlan.endOfLeg(legIndex: Int, timesHold: Boolean, seenAt: List<GeoPoint> = emptyList()): LegEnd? {
    val leg = legs.getOrNull(legIndex) ?: return null
    val ride = leg.transit
    val arrival = ride?.arrivalTime?.takeIf { timesHold }
    val nextRide = legs.getOrNull(legIndex + 1)?.transit?.takeIf { mode == TravelMode.TRANSIT && leg.destinationPointId == null }
    val goal = when {
        ride != null && arrival == null && leg.destinationPointId == null -> Goal.ANY_BY_RIDE_WITHOUT_TIMES
        ride != null -> if (ride.isBetweenStations) Goal.STATION_BY_RIDE else Goal.STOP_BY_RIDE
        nextRide != null -> if (nextRide.isBetweenStations) Goal.STATION_ON_FOOT else Goal.STOP_ON_FOOT
        isStation(leg.destinationPointId) -> Goal.STATION_AS_PLACE
        else -> Goal.PLACE
    }
    // Whoever has just got off at the station that is the place is there already.
    val isWhereTheRideEnds = goal == Goal.STATION_AS_PLACE && legs.getOrNull(legIndex - 1)?.transit != null
    return LegEnd(
        legIndex, goal, leg.to, TourOptimizer.haversineMeters(leg.from, leg.to), arrival?.let(::timetableMillisOrNull),
        beginnings = if (ride != null || isWhereTheRideEnds) emptyList() else seenAt + leg.from,
        isOnWheels = ride == null && leg.mode != TravelMode.WALK,
    )
}

/**
 * Whether somebody at [location] has this ride still ahead of them: nearer to its first station than to
 * its last, and not at that one. The walk to a station can end some way before it, and whoever then goes
 * elsewhere has not got anywhere by the time the ride arrives.
 */
internal fun TourLeg.isStillAhead(location: GeoPoint): Boolean {
    val metersToGo = TourOptimizer.haversineMeters(location, to)
    return metersToGo > NavigationEngine.STATION_RADIUS_METERS && TourOptimizer.haversineMeters(location, from) < metersToGo
}

/** Whether the place with this id is a station itself. */
internal fun TourPlan.isStation(pointId: String?): Boolean =
    pointId != null && selectedPoints.any { it.id == pointId && isStationName(it.name) }

/** What a position has to be like to count for an [ArrivalRule]. */
internal enum class Evidence {
    ANY,
    PRECISE,

    /** As exact, and every turn of the way is told already. */
    PRECISE_BEHIND_LAST_TURN,

    /** Only good enough to tell the station. Most often that is somebody under its roof. */
    ROUGH,

    /** So uncertain that the user can be at the place itself. */
    COVERS_PLACE,

    /** Whoever sent it stands still. */
    STANDING,

    /** The ride should be there by now, or in a moment. */
    ON_TIME,
}

/** The end of a leg is reached by whoever has stayed within [meters] of it for [millis]. */
internal data class ArrivalRule(val meters: Double, val millis: Long, val evidence: Evidence)

/**
 * How far the user is from having reached the end of the leg under way. Close by, one position tells it.
 * From further away it takes some time around there, because in and under a station a position is wrong
 * by a hundred metres and more. One position somewhere else in between is a stray one, and one that can
 * still be where the leg began says nothing.
 */
internal data class ArrivalWatch(
    private val end: LegEnd? = null,
    private val around: Map<ArrivalRule, Presence> = emptyMap(),
    /** Since when the user has been in one spot. */
    private val standing: Fix? = null,
    private val nowMillis: Long = 0L,
) {
    /** Where the user is seen, how far that can be off, and when. [hasTurnAhead] while the way still has one to tell. */
    data class Fix(val coordinate: GeoPoint, val accuracyMeters: Double, val atMillis: Long, val hasTurnAhead: Boolean = false) {
        val isPrecise: Boolean get() = locationFixQuality(accuracyMeters) == LocationFixQuality.PRECISE

        /** Whether somebody who stands still can have sent both. */
        fun isWhere(other: Fix): Boolean = TourOptimizer.haversineMeters(coordinate, other.coordinate) <=
            WAVERING_METERS + hypot(accuracyMeters, other.accuracyMeters)

        /** Far enough from [place] to have left it. Now and then a position is off by more than it says. */
        fun hasLeft(place: GeoPoint): Boolean =
            TourOptimizer.haversineMeters(coordinate, place) >= maxOf(WALKED_METERS, 2 * accuracyMeters)
    }

    val hasReached: Boolean get() = around.any { (rule, presence) -> presence.hasLasted(rule.millis, nowMillis) && holdsNow(rule) }

    /** After a position that at least tells the station, on the way to [end]. */
    fun after(end: LegEnd, fix: Fix): ArrivalWatch {
        if (end != this.end) return ArrivalWatch(end).after(end, fix)
        val meters = TourOptimizer.haversineMeters(fix.coordinate, end.at)
        val canHaveStayed = end.beginnings.all(fix::hasLeft) && !(end.isOnWheels && fix.hasTurnAhead)
        return copy(
            around = rulesOf(end).associateWith { rule ->
                val counts = meters <= rule.meters && rule.evidence.isGivenBy(fix, meters) && (rule.millis == 0L || canHaveStayed)
                (around[rule] ?: Presence()).after(fix, meters, counts)
            },
            standing = standing?.takeIf(fix::isWhere) ?: fix,
            nowMillis = fix.atMillis,
        )
    }

    private fun Evidence.isGivenBy(fix: Fix, meters: Double): Boolean = when (this) {
        Evidence.ANY, Evidence.STANDING, Evidence.ON_TIME -> true
        Evidence.PRECISE -> fix.isPrecise
        Evidence.PRECISE_BEHIND_LAST_TURN -> fix.isPrecise && !fix.hasTurnAhead
        Evidence.ROUGH -> !fix.isPrecise
        Evidence.COVERS_PLACE -> meters <= fix.accuracyMeters
    }

    /** What is true of the moment and not of the time spent around the station. */
    private fun holdsNow(rule: ArrivalRule): Boolean = when (rule.evidence) {
        Evidence.STANDING -> standing != null && nowMillis - standing.atMillis >= STANDING_MILLIS
        Evidence.ON_TIME -> end?.arrivalMillis != null && end.arrivalMillis - nowMillis <= EARLY_MILLIS
        else -> true
    }

    companion object {
        /** Somebody standing still is taken to move by so much, beyond what the positions say of themselves. */
        private const val WAVERING_METERS = 10.0
        private const val STANDING_MILLIS = 10_000L

        /** Whoever has not come so much further yet can still sit where the walk begins, and has it all ahead. */
        private const val WALKED_METERS = 50.0

        /** No train is so much earlier than its time. */
        private const val EARLY_MILLIS = 3 * 60_000L
    }
}

/**
 * Since when somebody has stayed around a place. Whoever still comes closer to it is on the way there, and
 * so is whoever walks on, even away from it, towards a turn they have not been told yet: the time begins
 * anew. One position elsewhere is a stray one and ends nothing.
 */
internal data class Presence(
    private val since: ArrivalWatch.Fix? = null,
    private val metersThen: Double = Double.POSITIVE_INFINITY,
    private val outsideSinceMillis: Long? = null,
) {
    /** After a [fix] that is [meters] from the place. [isInside] says whether it counts as being around there. */
    fun after(fix: ArrivalWatch.Fix, meters: Double, isInside: Boolean): Presence = when {
        isInside && (since == null || isOnTheWay(since, fix, meters)) -> Presence(fix, meters)
        isInside -> copy(outsideSinceMillis = null)
        since == null -> this
        outsideSinceMillis == null -> copy(outsideSinceMillis = fix.atMillis)
        fix.atMillis - outsideSinceMillis >= STRAY_MILLIS -> Presence()
        else -> this
    }

    private fun isOnTheWay(since: ArrivalWatch.Fix, fix: ArrivalWatch.Fix, meters: Double): Boolean =
        metersThen - meters > CLOSER_METERS || fix.hasTurnAhead && !fix.isWhere(since)

    /** Whether they are there at [nowMillis], the moment of the last position, and have stayed for [millis]. */
    fun hasLasted(millis: Long, nowMillis: Long): Boolean =
        since != null && outsideSinceMillis == null && nowMillis - since.atMillis >= millis

    private companion object {
        const val STRAY_MILLIS = 10_000L

        /** More than the positions of somebody who stays waver by, once there have been a few of them. */
        const val CLOSER_METERS = 20.0
    }
}

/** The way into a large station begins this far from the point that stands for it on the map. */
private const val STATION_ENTRANCE_METERS = 60.0
internal const val WIDE_STATION_METERS = 300.0
private const val STOP_METERS = 100.0
private const val MAX_COVERED_METERS = 100.0

private const val AT_STATION_MILLIS = 90_000L
private const val NEAR_STATION_MILLIS = 150_000L
private const val RIDDEN_TO_STATION_MILLIS = 60_000L
private const val COVERED_MILLIS = 30_000L

/** Under a roof the positions stay rough. A single one among good ones tells nothing. */
private const val UNDER_ROOF_MILLIS = 15_000L

private val CLOSE_BY = ArrivalRule(NavigationEngine.ARRIVAL_RADIUS_METERS, 0L, Evidence.PRECISE)
private val COVERED = ArrivalRule(MAX_COVERED_METERS, COVERED_MILLIS, Evidence.COVERS_PLACE)

private fun rulesOf(end: LegEnd): List<ArrivalRule> {
    /** Around where the ride ends, and closer to that than to where it began. */
    fun riddenTo(meters: Double) = minOf(meters, end.wayMeters / 2)
    val station = NavigationEngine.STATION_RADIUS_METERS
    return when (end.goal) {
        Goal.STATION_ON_FOOT -> listOf(
            CLOSE_BY,
            ArrivalRule(STATION_ENTRANCE_METERS, 0L, Evidence.PRECISE_BEHIND_LAST_TURN),
            ArrivalRule(station, UNDER_ROOF_MILLIS, Evidence.ROUGH),
            ArrivalRule(station, AT_STATION_MILLIS, Evidence.ANY),
            ArrivalRule(WIDE_STATION_METERS, NEAR_STATION_MILLIS, Evidence.ANY),
        )
        Goal.STOP_ON_FOOT -> listOf(CLOSE_BY, ArrivalRule(STOP_METERS, AT_STATION_MILLIS, Evidence.ANY))
        Goal.STATION_BY_RIDE -> listOf(
            CLOSE_BY,
            ArrivalRule(riddenTo(station), 0L, Evidence.STANDING),
            ArrivalRule(riddenTo(WIDE_STATION_METERS), RIDDEN_TO_STATION_MILLIS, Evidence.ON_TIME),
        )
        Goal.STOP_BY_RIDE -> listOf(CLOSE_BY)
        Goal.ANY_BY_RIDE_WITHOUT_TIMES -> listOf(ArrivalRule(station, 0L, Evidence.ANY))
        Goal.PLACE -> listOf(CLOSE_BY, COVERED)
        Goal.STATION_AS_PLACE -> listOf(
            CLOSE_BY,
            COVERED,
            ArrivalRule(station, AT_STATION_MILLIS, Evidence.ANY),
            ArrivalRule(station, COVERED_MILLIS, Evidence.ROUGH),
        )
    }
}

/**
 * Whoever has been at the last station of a later ride for a while has got there some other way, and
 * goes on from there. [rideIndex] is that ride, and it is the only one that is watched.
 */
internal data class LaterStationWatch(private val rideIndex: Int? = null, private val presence: Presence = Presence()) {
    /** The ride that is behind the user as well by now. */
    fun rideBehind(nowMillis: Long): Int? = rideIndex?.takeIf { presence.hasLasted(AT_STATION_MILLIS, nowMillis) }

    /** After a position, where [rides] are the later ones before the next place. */
    fun after(fix: ArrivalWatch.Fix, rides: List<IndexedValue<RideEnds>>): LaterStationWatch {
        val here = rides.lastOrNull { (_, ride) -> ride.isAtEnd(fix.coordinate) }
        if (here == null) return copy(presence = presence.after(fix, Double.POSITIVE_INFINITY, isInside = false))
        val before = if (here.index == rideIndex) presence else Presence()
        val meters = TourOptimizer.haversineMeters(fix.coordinate, here.value.to)
        return LaterStationWatch(here.index, before.after(fix, meters, isInside = true))
    }

    /** The first and the last station of a ride. */
    data class RideEnds(val from: GeoPoint, val to: GeoPoint) {
        /** A short ride has both ends around the user; then they can still be waiting for it. */
        fun isAtEnd(location: GeoPoint): Boolean =
            TourOptimizer.haversineMeters(location, to) <= NavigationEngine.STATION_RADIUS_METERS &&
                TourOptimizer.haversineMeters(location, from) > NavigationEngine.STATION_RADIUS_METERS
    }
}

internal fun TourPlan.ridesIn(range: IntRange): List<IndexedValue<LaterStationWatch.RideEnds>> =
    legs.withIndex().filter { (index, leg) -> index in range && leg.transit != null }
        .map { (index, leg) -> IndexedValue(index, LaterStationWatch.RideEnds(leg.from, leg.to)) }
