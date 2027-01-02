package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import kotlin.math.abs

internal data class DirectionCue(val id: String, val spoken: String, val immediate: Boolean)
internal data class DirectionReading(val guidance: Guidance, val cue: DirectionCue?)

private data class Corner(val meters: Double, val kind: TurnKind)

/** Separate the two phases of a manoeuvre even if the provider describes them in the same words. */
internal class DirectionWatch {
    private var leg: TourLeg? = null
    private var index = -1
    private var corners = emptyList<Corner>()
    private var next = 0
    private var warned = -1
    private var seenMeters: Double? = null
    private var shown: DirectionReading? = null

    fun controls(plan: TourPlan, update: NavigationUpdate): Boolean =
        corners.isNotEmpty() && index == update.progress.legIndex && leg === plan.legs.getOrNull(index) &&
            update.progress.state == NavigationState.NAVIGATING

    fun reset() {
        leg = null
        shown = null
        next = 0
        warned = -1
        seenMeters = null
    }

    fun update(plan: TourPlan, update: NavigationUpdate): DirectionReading? {
        val progress = update.progress
        val active = plan.legs.getOrNull(progress.legIndex)
        if (active == null || active.transit != null || active.mode == TravelMode.TRANSIT ||
            progress.state != NavigationState.NAVIGATING || progress.isPaused || update.requestReroute) return null
        if (update.confirmingPosition) {
            shown = null
            return null
        }
        if (index != progress.legIndex || active !== leg) {
            val samePath = index == progress.legIndex && active.geometry == leg?.geometry && active.steps == leg?.steps
            if (!samePath) {
                reset()
                index = progress.legIndex
                corners = active.corners(plan, index)
            }
            leg = active
        }
        if (update.isLocationLost || update.isLocationStale || progress.offRouteSinceEpochMillis != null) return null
        val position = update.routePosition ?: return null
        if (position.offsetMeters > minOf(45.0, active.mode.offRouteThresholdMeters())) return null
        if (update.currentLocation == null || (update.currentLocationAccuracyMeters ?: 0.0) > PRECISE_FIX_ACCURACY_METERS) {
            return shown?.copy(cue = null)
        }
        val along = position.alongMeters
        val last = seenMeters
        seenMeters = along
        val here = when (active.mode) {
            TravelMode.DRIVE -> 32.0
            TravelMode.BIKE -> 15.0
            else -> 8.0
        }
        // On resumption, or after a large location gap, do not read out missed instructions.
        while (next < corners.size && corners[next].meters < along - here) next++
        val corner = corners.getOrNull(next) ?: return null.also { shown = null }
        val distance = (corner.meters - along).coerceAtLeast(0.0)
        val announceAt = active.mode.preannounceMeters()
        val then = corners.getOrNull(next + 1)?.takeIf { it.meters - corner.meters <= announceAt * .70 }
        val words = GuidanceCopy.turn(corner.kind)
        val id = "change:$index:$next"
        val guide = Guidance(corner.kind, words, distance, then?.kind)
        val nearing = distance <= here && (last == null || along + here >= last)
        val cue = when {
            nearing -> {
                next++
                DirectionCue("$id:now", "现在$words", immediate = true)
            }
            distance <= announceAt && warned < next -> {
                warned = if (then == null) next else next + 1
                val follow = then?.let { "，随后" + GuidanceCopy.turn(it.kind) }.orEmpty()
                DirectionCue("$id:ahead", "前方" + CommonCopy.distance(distance) + words + follow, immediate = false)
            }
            else -> null
        }
        return DirectionReading(guide, cue).also { shown = it }
    }
}

private fun TourLeg.corners(plan: TourPlan, index: Int): List<Corner> {
    val line = routeLine()
    val explicit = mutableListOf<Corner>()
    if (steps.isNotEmpty()) {
        val starts = line.startsOfSteps(steps)
        steps.forEachIndexed { i, step ->
            val kind = step.turn ?: return@forEachIndexed
            if (kind == TurnKind.ARRIVE || kind == TurnKind.STRAIGHT) return@forEachIndexed
            val at = if (provider == MapProvider.GOOGLE) starts[i] else starts.getOrNull(i + 1) ?: line.lengthMeters
            if (at >= 1 && at <= line.lengthMeters) explicit += Corner(at, kind)
        }
    }
    if (mode == TravelMode.WALK) {
        // A detailed pedestrian shape often survives when a transit provider only says “walk”.
        // Require long, unambiguous arms on both sides. Never use the phone's compass or a stop name.
        val points = line.points
        var along = 0.0
        for (i in 1 until points.size) {
            along += TourOptimizer.haversineMeters(points[i - 1], points[i])
            val middle = points[i]
            val before = points.arm(i, -1) ?: continue
            val after = points.arm(i, 1) ?: if (i == points.lastIndex) {
                plan.legs.getOrNull(index + 1)?.takeIf {
                    it.mode == TravelMode.WALK && it.transit == null && destinationPointId == null &&
                        TourOptimizer.haversineMeters(middle, it.from) < 6
                }?.geometry?.arm(0, 1)
            } else null
            if (after == null) continue
            val change = (bearingBetween(middle, after) - bearingBetween(before, middle) + 540f) % 360 - 180f
            if (abs(change) !in 48f..140f || explicit.any { abs(it.meters - along) < 12 }) continue
            val kind = if (change > 0) TurnKind.RIGHT else TurnKind.LEFT
            explicit += Corner(along, kind)
        }
    }
    return explicit.sortedBy(Corner::meters)
}

private fun List<GeoPoint>.arm(at: Int, step: Int): GeoPoint? {
    val origin = getOrNull(at) ?: return null
    var i = at + step
    repeat(12) {
        val other = getOrNull(i) ?: return null
        if (TourOptimizer.haversineMeters(origin, other) >= 10) return other
        i += step
    }
    return null
}
