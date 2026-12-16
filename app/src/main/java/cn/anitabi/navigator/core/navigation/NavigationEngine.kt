package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import java.time.OffsetDateTime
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

    /** The last GPS fix, so a timer tick keeps showing guidance measured from where the user is. */
    private var lastLocation: GeoPoint? = null

    fun start(): NavigationUpdate {
        require(progress.state == NavigationState.PLANNED) { "Only a planned tour can be started" }
        progress = progress.copy(state = NavigationState.NAVIGATING)
        return snapshot(location = null)
    }

    fun onLocation(location: GeoPoint, nowEpochMillis: Long): NavigationUpdate {
        lastLocation = location
        if (progress.state != NavigationState.NAVIGATING) return snapshot(location)
        boardedLegIndex(location, nowEpochMillis)?.let { progress = progress.copy(legIndex = it, stepIndex = 0) }
        val leg = currentLeg() ?: return complete(location)
        progress = progress.copy(stepIndex = advancedStepIndex(location, leg, progress.stepIndex))
        val distanceToDestination = TourOptimizer.haversineMeters(location, leg.to)
        val offRouteDistance = leg.distanceFromPathMeters(location)
        var requestReroute = false

        progress = if (plan.mode == TravelMode.TRANSIT || offRouteDistance <= plan.mode.offRouteThresholdMeters()) {
            progress.copy(offRouteSinceEpochMillis = null)
        } else {
            val offRouteSince = progress.offRouteSinceEpochMillis ?: nowEpochMillis
            val sustained = nowEpochMillis - offRouteSince >= OFF_ROUTE_CONFIRMATION_MILLIS
            val cooledDown = progress.lastRerouteEpochMillis?.let {
                nowEpochMillis - it >= REROUTE_COOLDOWN_MILLIS
            } ?: true
            if (sustained && cooledDown) {
                requestReroute = true
                progress.copy(
                    offRouteSinceEpochMillis = offRouteSince,
                    lastRerouteEpochMillis = nowEpochMillis,
                )
            } else {
                progress.copy(offRouteSinceEpochMillis = offRouteSince)
            }
        }

        if (distanceToDestination <= leg.arrivalRadiusMeters()) {
            progress = progress.copy(state = NavigationState.ARRIVING, offRouteSinceEpochMillis = null)
        }
        return snapshot(location, requestReroute)
    }

    fun onTick(nowEpochMillis: Long): NavigationUpdate {
        val leg = currentLeg()
        progress = when (progress.state) {
            NavigationState.NAVIGATING -> {
                val scheduledArrival = leg?.transit?.arrivalTime?.let(::parseEpochMillisOrNull)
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
        return snapshot(location = null)
    }

    fun manualArrival(): NavigationUpdate {
        if (progress.state == NavigationState.NAVIGATING) {
            progress = progress.copy(state = NavigationState.ARRIVING, offRouteSinceEpochMillis = null)
        }
        return snapshot(location = null)
    }

    /** A ride with no timetable can only end by position, so it ends around its station. */
    private fun TourLeg.arrivalRadiusMeters(): Double =
        if (transit != null && transit.arrivalTime == null && destinationPointId == null) {
            STATION_RADIUS_METERS
        } else {
            ARRIVAL_RADIUS_METERS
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
        val departure = ride.departureTime?.let(::parseEpochMillisOrNull)
            ?: return TourOptimizer.haversineMeters(location, to) <= STATION_RADIUS_METERS
        return nowEpochMillis >= departure && distanceFromPathMeters(location) <= STATION_RADIUS_METERS
    }

    /** The walk to a ride is over once the ride leaves and the user was last seen at its station. */
    private fun isNextRideLeaving(nowEpochMillis: Long): Boolean {
        val walk = currentLeg() ?: return false
        if (plan.mode != TravelMode.TRANSIT || walk.transit != null || walk.destinationPointId != null) return false
        val departure = plan.legs.getOrNull(progress.legIndex + 1)?.transit?.departureTime
            ?.let(::parseEpochMillisOrNull)
            ?: return false
        val location = lastLocation ?: return false
        return nowEpochMillis >= departure && TourOptimizer.haversineMeters(location, walk.to) <= STATION_RADIUS_METERS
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

    private fun complete(location: GeoPoint?): NavigationUpdate {
        progress = progress.copy(state = NavigationState.COMPLETED)
        return snapshot(location)
    }

    private fun snapshot(location: GeoPoint?, requestReroute: Boolean = false): NavigationUpdate {
        val leg = currentLeg()
        val position = location ?: lastLocation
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
            currentLocation = location,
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

        private fun parseEpochMillisOrNull(value: String): Long? = runCatching {
            OffsetDateTime.parse(value).toInstant().toEpochMilli()
        }.getOrNull()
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
)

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
