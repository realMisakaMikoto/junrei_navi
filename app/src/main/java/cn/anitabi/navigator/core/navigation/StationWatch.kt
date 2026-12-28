package cn.anitabi.navigator.core.navigation

import kotlin.math.min

/** What the positions say about the user and the next ride, or the one guidance is on. */
enum class Boarding {
    UNKNOWN,

    /** They are still at its station, longer after its time than a ride is late. */
    MISSED,

    /** They have got away from its station faster than on foot. */
    ABOARD,
}

/**
 * What the positions say about the user and the station a ride leaves from. The timetable is left
 * out, because rides are late and people take another one. Nobody on foot gets further away than
 * [reachMeters], which grows from where the user was closest to the station. Whoever is beyond that
 * and still gains on it is on a ride; a position that is wrong for a while gains nothing.
 */
internal data class StationWatch(
    /** When the user was last seen at the station. */
    val lastThereAtMillis: Long? = null,
    /** Since when a ride has been taking them away from it. */
    val leftAtMillis: Long? = null,
    private val isFarAway: Boolean = false,
    private val wasNear: Boolean = false,
    private val reachMeters: Double = Double.POSITIVE_INFINITY,
    private val reachAtMillis: Long = 0L,
    /** The smallest lead on somebody on foot since the user got beyond their reach. */
    private val leastLead: Lead? = null,
) {
    val hasLeft: Boolean get() = leftAtMillis != null

    /** The traveller has explicitly boarded. A poor fix near the entrance must not undo that. */
    fun confirmed(nowMillis: Long) = copy(
        leftAtMillis = leftAtMillis ?: nowMillis,
        lastThereAtMillis = null,
        isFarAway = true,
    )

    /** After a precise fix [distanceMeters] away from the station. [isAlongRide] says that the ride comes past there. */
    fun seenAt(distanceMeters: Double, accuracyMeters: Double, isAlongRide: Boolean, nowMillis: Long): StationWatch {
        if (isFarAway) return this
        val pace = if (hasLeft) WALKING_METERS_PER_SECOND else RUNNING_METERS_PER_SECOND
        val reach = reachMeters + pace * (nowMillis - reachAtMillis).coerceAtLeast(0L) / 1_000.0
        val lead = distanceMeters - accuracyMeters - reach
        if (lead <= 0.0) return withinReach(distanceMeters, reach, nowMillis)
        val least = leastLead?.takeIf { it.meters <= lead } ?: Lead(lead, nowMillis)
        val isGaining = lead - least.meters >= GAINED_METERS && nowMillis - least.atMillis >= GAINING_MILLIS
        val isOnRide = hasLeft || wasNear && isAlongRide && isGaining
        return copy(
            leftAtMillis = if (isOnRide) leftAtMillis ?: nowMillis else null,
            isFarAway = isOnRide && distanceMeters > FAR_METERS,
            reachMeters = reach,
            reachAtMillis = nowMillis,
            leastLead = least,
        )
    }

    /** After a fix that only tells the station: it can not say how fast somebody gets away from there. */
    fun seenRoughlyAt(distanceMeters: Double, nowMillis: Long): StationWatch =
        if (hasLeft) this else copy(lastThereAtMillis = thereAt(distanceMeters, nowMillis))

    /** Nobody needs a ride to be here, so what looked like one was a position gone astray. */
    private fun withinReach(distanceMeters: Double, reach: Double, nowMillis: Long) = StationWatch(
        lastThereAtMillis = thereAt(distanceMeters, nowMillis),
        wasNear = wasNear || distanceMeters <= NEAR_METERS,
        reachMeters = min(reach, distanceMeters),
        reachAtMillis = nowMillis,
    )

    private fun thereAt(distanceMeters: Double, nowMillis: Long): Long? =
        if (distanceMeters <= NavigationEngine.STATION_RADIUS_METERS) nowMillis else lastThereAtMillis

    data class Lead(val meters: Double, val atMillis: Long)

    companion object {
        /** As fast as somebody gets away from a station without a ride. */
        const val RUNNING_METERS_PER_SECOND = 3.0

        /** A ride that stops at every light keeps ahead of this, and a position gone astray does not for long. */
        private const val WALKING_METERS_PER_SECOND = 1.0

        private const val GAINED_METERS = 15.0
        private const val GAINING_MILLIS = 5_000L

        /** The way into a large station can begin this far from it. Whoever was never so close did not board there. */
        private const val NEAR_METERS = 300.0

        /** Whoever has got this far stays on the ride, also when its line comes back past its first station. */
        private const val FAR_METERS = 500.0
    }
}
