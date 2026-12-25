package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlin.math.hypot

/**
 * What the positions say about the walks ahead while guidance is still on a leg before them, because
 * the user got off by an exit far from the station or came without the ride. A ride comes by a walk as
 * well, runs beside it and waits at the lights there. So nobody is on a walk before having gone along
 * it on foot for some seconds, and for longer when they were just seen riding.
 */
internal data class WalkWatch(
    private val walks: Map<Int, OnWalk> = emptyMap(),
    /** The positions of the last seconds, which tell how fast somebody goes. */
    private val lately: List<Seen> = emptyList(),
    private val rodeAtMillis: Long? = null,
) {
    /** After a precise position. [walksHere] are the walks ahead that come by there, if the user can be on one at all. */
    fun after(seen: Seen, walksHere: Set<Int>): WalkWatch {
        val last = lately.lastOrNull() ?: seen
        // A ride through a tunnel can have ended there long ago.
        if (seen.atMillis - last.atMillis > LOCATION_STALE_AFTER_MILLIS) return WalkWatch().after(seen, walksHere)

        val earlier = lately.lastOrNull { seen.atMillis - it.atMillis >= PACE_MILLIS }
        // Between tall buildings a single position lies far beside the way. How long none came at all does not matter.
        val kept = walks.filterValues { last.atMillis - it.lastAtMillis <= ASTRAY_MILLIS }
        val here = walksHere.associateWith { leg ->
            OnWalk(first = kept[leg]?.first?.takeIf(seen::isOnFootSince) ?: seen, lastAtMillis = seen.atMillis)
        }
        return WalkWatch(
            walks = kept + here,
            lately = lately.filter { seen.atMillis - it.atMillis <= 2 * PACE_MILLIS } + seen,
            rodeAtMillis = if (earlier == null || seen.isOnFootSince(earlier)) rodeAtMillis else seen.atMillis,
        )
    }

    /** Whether somebody was seen going faster than on foot in the last [millis] before [nowMillis]. */
    fun hasRidden(millis: Long, nowMillis: Long): Boolean = rodeAtMillis != null && nowMillis - rodeAtMillis < millis

    /** The last walk the user is on at [nowMillis], the moment of the newest position. */
    fun walkUnderWay(nowMillis: Long): Int? {
        val rodeAt = rodeAtMillis?.takeIf { hasRidden(JUST_RODE_MILLIS, nowMillis) }
        val needed = if (rodeAt == null) ON_FOOT_MILLIS else ON_FOOT_AFTER_RIDE_MILLIS
        return walks.filterValues { walk ->
            walk.lastAtMillis == nowMillis && nowMillis - maxOf(walk.first.atMillis, rodeAt ?: 0L) >= needed
        }.keys.maxOrNull()
    }

    /** Where the user was, when, and how far that can be off. */
    data class Seen(val coordinate: GeoPoint, val accuracyMeters: Double, val atMillis: Long) {
        /** Whether somebody on foot can have got here since [earlier]. Both positions can be off. */
        fun isOnFootSince(earlier: Seen): Boolean {
            val meters = TourOptimizer.haversineMeters(earlier.coordinate, coordinate) - hypot(earlier.accuracyMeters, accuracyMeters)
            return meters <= StationWatch.RUNNING_METERS_PER_SECOND * (atMillis - earlier.atMillis) / 1_000.0
        }
    }

    /** The first and the last time somebody was seen on a walk, on foot all the while. */
    data class OnWalk(val first: Seen, val lastAtMillis: Long)

    companion object {
        const val ON_FOOT_MILLIS = 15_000L

        /** Longer than most lights stay red. */
        const val ON_FOOT_AFTER_RIDE_MILLIS = 90_000L
        private const val JUST_RODE_MILLIS = 5 * 60_000L

        /** Over so long the way made is larger than what a position can be off. */
        private const val PACE_MILLIS = 10_000L
        private const val ASTRAY_MILLIS = 10_000L
    }
}
