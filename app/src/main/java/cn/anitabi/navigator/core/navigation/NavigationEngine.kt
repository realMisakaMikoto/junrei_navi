package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class NavigationEngine(
    private val plan: TourPlan,
    initialProgress: NavigationProgress = NavigationProgress(tourId = plan.id),
) {
    var progress: NavigationProgress = initialProgress
        private set

    /**
     * The last fix that at least told the station, and when it came. The next ride is judged from
     * it, and a transit route that is planned again may start there. Kept in memory only.
     */
    var lastUsableFix: TimedLocation? = null
        private set

    /** The last precise fix, so a timer tick keeps showing guidance measured from where the user is. */
    private var lastPreciseLocation: GeoPoint? = null

    /** Kept in memory only: a new engine starts out trusting the position for a while. */
    private val freshness = LocationFreshness()

    fun start(): NavigationUpdate {
        require(progress.state == NavigationState.PLANNED) { "Only a planned tour can be started" }
        progress = progress.copy(state = NavigationState.NAVIGATING)
        return snapshot()
    }

    /**
     * [accuracyMeters] says how far the fix is trusted. A precise one drives everything. One that
     * only tells the station moves the shown position and the decisions made at the size of a
     * station. A coarser one changes nothing. A caller that passes none is taken at its word.
     */
    fun onLocation(location: GeoPoint, nowEpochMillis: Long, accuracyMeters: Double = 0.0): NavigationUpdate {
        freshness.onTime(nowEpochMillis)
        val quality = locationFixQuality(accuracyMeters)
        if (quality == LocationFixQuality.UNUSABLE) return snapshot()
        freshness.onUsableFix(nowEpochMillis)
        lastUsableFix = TimedLocation(location, nowEpochMillis)
        val isPrecise = quality == LocationFixQuality.PRECISE
        if (isPrecise) lastPreciseLocation = location
        val shown = ShownFix(location, accuracyMeters)
        if (progress.state != NavigationState.NAVIGATING) return snapshot(shown)
        boardedLegIndex(location, nowEpochMillis)?.let { progress = progress.copy(legIndex = it, stepIndex = 0) }
        val leg = currentLeg() ?: return complete(shown)
        val requestReroute = isPrecise && followRoute(location, leg, nowEpochMillis)
        if (leg.isReachedAt(location, isPrecise)) {
            progress = progress.copy(state = NavigationState.ARRIVING, offRouteSinceEpochMillis = null)
        }
        return snapshot(shown, requestReroute)
    }

    /** Moves along the steps and keeps the off-route clock. True when the route should be planned again. */
    private fun followRoute(location: GeoPoint, leg: TourLeg, nowEpochMillis: Long): Boolean {
        progress = progress.copy(stepIndex = advancedStepIndex(location, leg, progress.stepIndex))
        val isOnRoute = plan.mode == TravelMode.TRANSIT ||
            leg.distanceFromPathMeters(location) <= plan.mode.offRouteThresholdMeters()
        if (isOnRoute) {
            progress = progress.copy(offRouteSinceEpochMillis = null)
            return false
        }
        val offRouteSince = progress.offRouteSinceEpochMillis ?: nowEpochMillis
        val sustained = nowEpochMillis - offRouteSince >= OFF_ROUTE_CONFIRMATION_MILLIS
        val cooledDown = progress.lastRerouteEpochMillis?.let {
            nowEpochMillis - it >= REROUTE_COOLDOWN_MILLIS
        } ?: true
        val requestReroute = sustained && cooledDown
        progress = progress.copy(
            offRouteSinceEpochMillis = offRouteSince,
            lastRerouteEpochMillis = if (requestReroute) nowEpochMillis else progress.lastRerouteEpochMillis,
        )
        return requestReroute
    }

    fun onTick(nowEpochMillis: Long): NavigationUpdate {
        freshness.onTime(nowEpochMillis)
        val leg = currentLeg()
        progress = when (progress.state) {
            NavigationState.NAVIGATING -> {
                val scheduledArrival = leg?.transit?.arrivalTime?.let(::timetableMillisOrNull)
                val hasArrived = scheduledArrival != null && nowEpochMillis >= scheduledArrival
                if (hasArrived || isNextRideLeaving(nowEpochMillis)) {
                    progress.copy(state = NavigationState.ARRIVING)
                } else {
                    progress
                }
            }
            NavigationState.ARRIVING -> {
                val pointId = leg?.destinationPointId
                if (pointId == null) {
                    progress.copy(state = NavigationState.NEXT_STOP)
                } else {
                    progress.copy(
                        state = NavigationState.DWELLING,
                        completedPointIds = progress.completedPointIds + pointId,
                        dwellingUntilEpochMillis = nowEpochMillis + plan.dwellMinutes * 60_000L,
                    )
                }
            }
            NavigationState.DWELLING -> {
                if (nowEpochMillis >= (progress.dwellingUntilEpochMillis ?: nowEpochMillis)) {
                    progress.copy(state = NavigationState.NEXT_STOP, dwellingUntilEpochMillis = null)
                } else {
                    progress
                }
            }
            NavigationState.NEXT_STOP -> {
                val nextLegIndex = progress.legIndex + 1
                if (nextLegIndex >= plan.legs.size) {
                    progress.copy(state = NavigationState.COMPLETED, legIndex = plan.legs.lastIndex.coerceAtLeast(0))
                } else {
                    progress.copy(
                        state = NavigationState.NAVIGATING,
                        legIndex = nextLegIndex,
                        stepIndex = 0,
                    )
                }
            }
            else -> progress
        }
        return snapshot()
    }

    fun manualArrival(): NavigationUpdate {
        if (progress.state == NavigationState.NAVIGATING) {
            progress = progress.copy(state = NavigationState.ARRIVING, offRouteSinceEpochMillis = null)
        }
        return snapshot()
    }

    /**
     * A ride with no timetable can only end by position, so it ends around its station, and a fix
     * that tells the station is enough for that. Every other leg ends up close, by a precise fix.
     */
    private fun TourLeg.isReachedAt(location: GeoPoint, isPrecise: Boolean): Boolean {
        val distance = TourOptimizer.haversineMeters(location, to)
        val endsAtItsStation = transit != null && transit.arrivalTime == null && destinationPointId == null
        return if (endsAtItsStation) {
            distance <= STATION_RADIUS_METERS
        } else {
            isPrecise && distance <= ARRIVAL_RADIUS_METERS
        }
    }

    /**
     * The later ride the user is already on, when guidance missed the change to it because GPS is
     * poor inside stations. A chosen place in between is never skipped.
     */
    private fun boardedLegIndex(location: GeoPoint, nowEpochMillis: Long): Int? {
        val current = currentLeg() ?: return null
        if (plan.mode != TravelMode.TRANSIT || current.distanceFromPathMeters(location) <= STATION_RADIUS_METERS) return null
        val nextStop = (progress.legIndex..plan.legs.lastIndex)
            .firstOrNull { plan.legs[it].destinationPointId != null }
            ?: plan.legs.lastIndex
        return (nextStop downTo progress.legIndex + 1).firstOrNull { plan.legs[it].isRiddenAt(location, nowEpochMillis) }
    }

    /** Without a departure time only its last station counts: a street can follow the whole line. */
    private fun TourLeg.isRiddenAt(location: GeoPoint, nowEpochMillis: Long): Boolean {
        val ride = transit ?: return false
        val departure = ride.departureTime?.let(::timetableMillisOrNull)
            ?: return TourOptimizer.haversineMeters(location, to) <= STATION_RADIUS_METERS
        return nowEpochMillis >= departure && distanceFromPathMeters(location) <= STATION_RADIUS_METERS
    }

    /**
     * The walk to a ride is over once the ride leaves, if the user was last seen at its station.
     * When no position has come for a while, as underground, the timetable is all there is, and
     * the walk is over when the ride leaves wherever the user was last seen.
     */
    private fun isNextRideLeaving(nowEpochMillis: Long): Boolean {
        val departure = plan.nextRideDepartureMillis(progress.legIndex) ?: return false
        if (nowEpochMillis < departure) return false
        if (freshness.isStale) return true
        val station = currentLeg()?.to ?: return false
        val location = lastUsableFix?.coordinate ?: return false
        return TourOptimizer.haversineMeters(location, station) <= STATION_RADIUS_METERS
    }

    private fun currentLeg(): TourLeg? = plan.legs.getOrNull(progress.legIndex)

    private fun advancedStepIndex(location: GeoPoint, leg: TourLeg, currentIndex: Int): Int {
        fun isAt(index: Int): Boolean = leg.steps[index].coordinate
            ?.let { TourOptimizer.haversineMeters(location, it) <= STEP_ADVANCE_RADIUS_METERS } == true

        var index = currentIndex.coerceIn(0, leg.steps.lastIndex.coerceAtLeast(0))
        // A transit trip is not planned again off route, so one missed turn must not hold the rest back.
        if (plan.mode == TravelMode.TRANSIT) {
            index = (index + 1..leg.steps.lastIndex).firstOrNull(::isAt) ?: index
        }
        while (index < leg.steps.lastIndex && isAt(index + 1)) index += 1
        return index
    }

    private fun complete(shown: ShownFix?): NavigationUpdate {
        progress = progress.copy(state = NavigationState.COMPLETED)
        return snapshot(shown)
    }

    /** [shown] is the fix this update puts on the map; without one the position stays where it was. */
    private fun snapshot(shown: ShownFix? = null, requestReroute: Boolean = false): NavigationUpdate {
        val leg = currentLeg()
        val position = lastPreciseLocation
        val remaining = if (leg == null) {
            0.0
        } else {
            val currentLegDistance = position?.let { TourOptimizer.haversineMeters(it, leg.to) }
                ?: leg.distanceMeters
            currentLegDistance + plan.legs.drop(progress.legIndex + 1).sumOf(TourLeg::distanceMeters)
        }
        val maneuver = leg?.let { upcomingManeuver(it, position) }
        val nearManeuver = maneuver?.distanceMeters?.let { it <= plan.mode.preannounceMeters() } == true
        return NavigationUpdate(
            progress = progress,
            currentLocation = shown?.coordinate,
            currentLocationAccuracyMeters = shown?.accuracyMeters,
            isLocationStale = freshness.isStale,
            target = leg?.to,
            targetPointId = leg?.destinationPointId,
            remainingDistanceMeters = remaining,
            instruction = maneuver?.text()
                ?: leg?.steps?.getOrNull(progress.stepIndex)?.instruction
                ?: leg?.transit?.let { transit ->
                    buildString {
                        append(transit.line ?: transit.vehicleMode)
                        transit.direction?.let { append(" · 开往 $it") }
                    }
                }
                ?: "继续前往下一站",
            requestReroute = requestReroute,
            announcementKey = "${progress.state}:${progress.legIndex}:${progress.stepIndex}" +
                if (nearManeuver) ":near" else "",
        )
    }

    /**
     * The turn to announce on a road leg. Google names a step by the maneuver at its start, so the
     * next step's text is the turn ahead, and on the last step the user is already making its turn;
     * AMap names a step by the maneuver at its end, so the current step's text is the turn ahead.
     * Transit legs are followed by stop, not by turn.
     */
    private fun upcomingManeuver(leg: TourLeg, position: GeoPoint?): Maneuver? {
        if (plan.mode == TravelMode.TRANSIT || progress.state != NavigationState.NAVIGATING) return null
        val current = leg.steps.getOrNull(progress.stepIndex) ?: return null
        val next = leg.steps.getOrNull(progress.stepIndex + 1)
        val (instruction, at) = when {
            leg.provider != MapProvider.GOOGLE -> current.instruction to (next?.coordinate ?: leg.to)
            next != null -> next.instruction to next.coordinate
            else -> current.instruction to null
        }
        return Maneuver(instruction, at?.let { target -> position?.let { TourOptimizer.haversineMeters(it, target) } })
    }

    /** A fix exact enough to be put on the map, with how exact it is. */
    private data class ShownFix(val coordinate: GeoPoint, val accuracyMeters: Double)

    private data class Maneuver(val instruction: String, val distanceMeters: Double?) {
        fun text(): String = distanceMeters
            ?.takeIf { it >= MIN_ANNOUNCED_DISTANCE_METERS }
            ?.let { "${formatGuidanceDistance(it)}后，$instruction" }
            ?: instruction
    }

    companion object {
        const val ARRIVAL_RADIUS_METERS = 35.0

        /** A station is large and GPS only returns at its exit. */
        const val STATION_RADIUS_METERS = 150.0
        const val STEP_ADVANCE_RADIUS_METERS = 30.0
        const val OFF_ROUTE_CONFIRMATION_MILLIS = 15_000L
        const val REROUTE_COOLDOWN_MILLIS = 60_000L
        private const val MIN_ANNOUNCED_DISTANCE_METERS = 20.0
    }
}

data class NavigationUpdate(
    val progress: NavigationProgress,
    val currentLocation: GeoPoint?,
    val target: GeoPoint?,
    val targetPointId: String?,
    val remainingDistanceMeters: Double,
    val instruction: String,
    val requestReroute: Boolean,
    /** Changes whenever the instruction is worth speaking again: a new step, or nearing its turn. */
    val announcementKey: String = "${progress.state}:${progress.legIndex}:${progress.stepIndex}",
    /** How exact [currentLocation] is; null when this update brings no position. */
    val currentLocationAccuracyMeters: Double? = null,
    /** No fix that at least tells the station has come for a while, so the shown position may be old. */
    val isLocationStale: Boolean = false,
)

/** A position and when it was known, on the clock the engine is driven by. */
data class TimedLocation(val coordinate: GeoPoint, val atEpochMillis: Long)

/** "350 米" or "1.2 公里", rounded the way a voice prompt reads it. */
internal fun formatGuidanceDistance(meters: Double): String {
    val roundedMeters = (meters / 10.0).roundToInt() * 10
    return if (roundedMeters < 1_000) {
        "${roundedMeters.coerceAtLeast(10)} 米"
    } else {
        "${(meters / 100.0).roundToInt() / 10.0} 公里"
    }
}

/** How far ahead of a turn it is announced a second time. */
private fun TravelMode.preannounceMeters(): Double = when (this) {
    TravelMode.DRIVE -> 200.0
    TravelMode.BIKE -> 80.0
    TravelMode.WALK -> 50.0
    TravelMode.TRANSIT -> 0.0
}

private fun TravelMode.offRouteThresholdMeters(): Double = when (this) {
    TravelMode.DRIVE -> 100.0
    TravelMode.BIKE, TravelMode.WALK -> 60.0
    TravelMode.TRANSIT -> Double.POSITIVE_INFINITY
}

private fun TourLeg.distanceFromPathMeters(location: GeoPoint): Double =
    distanceToGeometryMeters(location, geometry.ifEmpty { listOf(from, to) })

private fun distanceToGeometryMeters(point: GeoPoint, geometry: List<GeoPoint>): Double {
    if (geometry.isEmpty()) return Double.POSITIVE_INFINITY
    if (geometry.size == 1) return TourOptimizer.haversineMeters(point, geometry.single())
    return geometry.zipWithNext().minOf { (start, end) -> distanceToSegmentMeters(point, start, end) }
}

private fun distanceToSegmentMeters(point: GeoPoint, start: GeoPoint, end: GeoPoint): Double {
    val referenceLatitude = Math.toRadians(point.latitude)
    fun GeoPoint.localX(): Double = Math.toRadians(longitude - point.longitude) * cos(referenceLatitude) * EARTH_RADIUS
    fun GeoPoint.localY(): Double = Math.toRadians(latitude - point.latitude) * EARTH_RADIUS
    val startX = start.localX()
    val startY = start.localY()
    val endX = end.localX()
    val endY = end.localY()
    val deltaX = endX - startX
    val deltaY = endY - startY
    val lengthSquared = deltaX * deltaX + deltaY * deltaY
    if (lengthSquared == 0.0) return sqrt(startX * startX + startY * startY)
    val projection = max(0.0, min(1.0, -(startX * deltaX + startY * deltaY) / lengthSquared))
    val nearestX = startX + projection * deltaX
    val nearestY = startY + projection * deltaY
    return sqrt(nearestX * nearestX + nearestY * nearestY)
}

private const val EARTH_RADIUS = 6_371_000.0
