package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode

/** What a new route is asked for, see [TransitRefreshPolicy.occasion]. */
data class RefreshOccasion(
    val placesReached: Int,
    val legIndex: Int,
    val departureTime: String? = null,
    val isGone: Boolean = false,
    val isCancelled: Boolean = false,
)

object TransitRefreshPolicy {
    const val MISSED_CONNECTION_GRACE_MILLIS = 2 * 60_000L

    /** How long a ride can still be seen at its station after it has left, as when it stops at the next lights. */
    const val LEAVING_STATION_MILLIS = 60_000L

    /** A fix older than this no longer says where a new route should start. */
    const val ORIGIN_FIX_MAX_AGE_MILLIS = 60_000L

    /** Every look is a paid query, and whoever lets more rides go by than this is staying for a while. */
    const val MAX_LOOKS_BETWEEN_PLACES = 4

    /** In these states the user has finished the current leg, so they are at its end. */
    private val LEG_FINISHED_STATES = setOf(
        NavigationState.ARRIVING,
        NavigationState.DWELLING,
        NavigationState.NEXT_STOP,
    )

    /** The new route begins on the way: asked for at a place it would end the stay there. */
    private val ON_THE_WAY_STATES = setOf(
        NavigationState.NAVIGATING,
        NavigationState.ARRIVING,
        NavigationState.NEXT_STOP,
    )

    /** Whether the user can ask for new times just now. */
    fun canBeAskedFor(plan: TourPlan, state: NavigationState?): Boolean =
        plan.mode == TravelMode.TRANSIT && state in ON_THE_WAY_STATES

    fun shouldRefresh(
        plan: TourPlan,
        progress: NavigationProgress,
        targetPointId: String?,
        nowEpochMillis: Long = System.currentTimeMillis(),
        boarding: Boarding = Boarding.UNKNOWN,
    ): Boolean {
        // After the last place only the start can be left, and the trip is taken up again to get there.
        if (plan.mode != TravelMode.TRANSIT || plan.isRouteUsedUp(progress)) return false
        val currentLeg = plan.legs.getOrNull(progress.legIndex)
        // A stay reopened after the app was closed has no leg to its place, and the way on from
        // there was planned when it was reopened, not for when it ends.
        val completedPilgrimageStop = progress.state == NavigationState.NEXT_STOP &&
            (targetPointId != null || progress.legIndex < 0) && boarding != Boarding.ABOARD
        val cancelledLeg = progress.state == NavigationState.NAVIGATING && currentLeg?.transit?.cancelled == true
        val nextTransit = plan.legs.getOrNull(progress.legIndex + 1)?.transit
        val missedConnection = progress.state == NavigationState.NEXT_STOP &&
            targetPointId == null &&
            nextTransit?.vehicleMode != "WALK" &&
            isPast(nextTransit?.departureTime, nowEpochMillis)
        val missedRide = progress.state == NavigationState.NAVIGATING &&
            currentLeg?.transit != null &&
            boarding == Boarding.MISSED
        return completedPilgrimageStop || cancelledLeg || missedConnection || missedRide
    }

    /**
     * What [shouldRefresh] asks for a new route for, so that it asks once: the place just left, the
     * ride that was missed or the one that is cancelled. The next route numbers its legs from the
     * start again, so rides that were missed are told apart by when they left. Cancelled ones are
     * not: on a closed line every new route can bring another, and each would ask for the next. A
     * ride that could still be caught at the end of a stay is asked for again when it is missed.
     */
    fun occasion(plan: TourPlan, progress: NavigationProgress, nowEpochMillis: Long = System.currentTimeMillis()): RefreshOccasion {
        val isUnderWay = progress.state == NavigationState.NAVIGATING
        val legIndex = if (isUnderWay) progress.legIndex else progress.legIndex + 1
        val ride = plan.legs.getOrNull(legIndex)?.transit
        val occasion = RefreshOccasion(progress.completedPointIds.size, legIndex)
        if (isUnderWay && ride?.cancelled == true) return occasion.copy(isCancelled = true)
        return occasion.copy(departureTime = ride?.departureTime, isGone = isPast(ride?.departureTime, nowEpochMillis))
    }

    /** Whether to look for a new route at [occasion], after those that one was [asked] for already. */
    fun isWorthALook(occasion: RefreshOccasion, asked: Set<RefreshOccasion>): Boolean =
        occasion !in asked && asked.count { it.placesReached == occasion.placesReached } < MAX_LOOKS_BETWEEN_PLACES

    /** Whether somebody last seen at the station of [ride] at [lastThereAtMillis] was there too long after it to be on it. */
    internal fun isMissed(ride: TourLeg, lastThereAtMillis: Long?): Boolean =
        lastThereAtMillis != null && isPast(ride.transit?.departureTime, lastThereAtMillis - LEAVING_STATION_MILLIS)

    /**
     * Whether a trip that was stopped on the way and goes on at [progress] needs another ride than
     * it was planned with: the one it was stopped on has got there by now, or the one ahead has left.
     * What comes after the next place does not count, because that is planned again after the stay.
     */
    fun isRideGone(plan: TourPlan, progress: NavigationProgress, nowEpochMillis: Long): Boolean {
        if (plan.mode != TravelMode.TRANSIT) return false
        val way = plan.wayFrom(plan.legToGoOnWith(progress))
        val ride = way.firstNotNullOfOrNull(TourLeg::transit) ?: return false
        return isPast(if (way.first().transit != null) ride.arrivalTime else ride.departureTime, nowEpochMillis)
    }

    /**
     * Whether the next ride has left without the user, who asked for a new route at [askedAt] and got
     * none. From there on the timetable of [plan] is about people on that ride. Whoever asked during a
     * ride is on it, however late it is, or guidance has given its times up by itself.
     */
    fun hasMissedRide(plan: TourPlan, askedAt: NavigationProgress, nowEpochMillis: Long): Boolean {
        val isAtEndOfLeg = askedAt.state in LEG_FINISHED_STATES
        val way = plan.wayFrom(if (isAtEndOfLeg) askedAt.legIndex + 1 else askedAt.legIndex)
        val isOnRide = !isAtEndOfLeg && way.firstOrNull()?.transit != null
        return !isOnRide && isPast(way.firstNotNullOfOrNull(TourLeg::transit)?.departureTime, nowEpochMillis)
    }

    /** Whether [timetableTime] is so long ago that a ride that is late at times can no longer be meant. */
    private fun isPast(timetableTime: String?, nowEpochMillis: Long): Boolean =
        timetableTime?.let(::timetableMillisOrNull)?.let { nowEpochMillis - it > MISSED_CONNECTION_GRACE_MILLIS } == true

    /**
     * Where a transit route that is planned again starts. [lastUsableFix] is the last fix that at
     * least told the station; one from the last minute is where the user is. Without one the plan
     * says where they must be: at the end of a leg they finished, or at the start of the leg they
     * are on, which for a ride is the station it leaves from. An older fix is not used, because
     * underground it is where the user went in.
     */
    fun origin(
        leg: TourLeg?,
        state: NavigationState,
        lastUsableFix: TimedLocation?,
        nowEpochMillis: Long,
    ): GeoPoint? {
        val recentFix = lastUsableFix?.takeIf { nowEpochMillis - it.atEpochMillis in 0..ORIGIN_FIX_MAX_AGE_MILLIS }
        if (recentFix != null) return recentFix.coordinate
        leg ?: return null
        return if (state in LEG_FINISHED_STATES) leg.to else leg.from
    }

    /**
     * Where the rest of [plan] is planned again from for a trip that is at [progress]. A stay
     * reopened after the app was closed has no leg of its own; the plan starts where it takes place.
     */
    fun origin(
        plan: TourPlan,
        progress: NavigationProgress,
        lastUsableFix: TimedLocation?,
        nowEpochMillis: Long,
    ): GeoPoint? = origin(plan.legs.getOrNull(progress.legIndex), progress.state, lastUsableFix, nowEpochMillis)
        ?: plan.legs.firstOrNull()?.from?.takeIf { progress.legIndex < 0 }

    /**
     * Whether a route planned again for [askedAt] still fits guidance that has since reached
     * [current]. Every route planned again is checked here, the one after leaving a road route
     * included. One planned at the end of a leg covers everything after that leg, so it still fits
     * while the user is at that end or has only started the next leg: guidance leaves a finished
     * leg a second after reaching it, sooner than any route comes back. Once a place is completed
     * or guidance is past the start of the next leg, the route would lead back, so it does not
     * fit. One planned while a leg is under way fits as long as the user is on that leg.
     */
    fun stillApplies(askedAt: NavigationProgress, current: NavigationProgress): Boolean {
        if (askedAt.state !in LEG_FINISHED_STATES) return current.isOnTheWayOf(askedAt)
        val stillAtEnd = current.legIndex == askedAt.legIndex && current.state in LEG_FINISHED_STATES
        val startedNextLeg = current.legIndex == askedAt.legIndex + 1 && current.state == NavigationState.NAVIGATING
        return (stillAtEnd || startedNextLeg) && current.apartFromLegPosition() == askedAt.apartFromLegPosition()
    }

    /**
     * Whether the user has walked to the station since [askedAt], and the ride of the old route had
     * left too long before for them to be on it: what the new route has is the ride they wait for.
     */
    fun isWaitingForNewRide(plan: TourPlan, askedAt: NavigationProgress, current: NavigationProgress, nowEpochMillis: Long): Boolean {
        val walk = askedAt.legIndex + 1
        val isAtStation = current.legIndex == walk && current.state in LEG_FINISHED_STATES ||
            current.legIndex == walk + 1 && current.state == NavigationState.NAVIGATING
        if (askedAt.state !in LEG_FINISHED_STATES || !isAtStation) return false
        val departure = plan.nextRideDepartureMillis(walk) ?: return false
        return nowEpochMillis - departure > MISSED_CONNECTION_GRACE_MILLIS &&
            current.apartFromLegPosition() == askedAt.apartFromLegPosition()
    }

    /**
     * Still on the leg of [askedAt], and still off its route if they were. Someone back on the
     * route does not need another. A turn made meanwhile does not matter: walking to a station
     * goes past several while a new route is on its way. Nor does the first position at the start.
     */
    private fun NavigationProgress.isOnTheWayOf(askedAt: NavigationProgress): Boolean {
        val isOffRoute = offRouteSinceEpochMillis != null
        val wasOffRoute = askedAt.offRouteSinceEpochMillis != null
        return isOffRoute == wasOffRoute && askedAt == copy(
            stepIndex = askedAt.stepIndex,
            offRouteSinceEpochMillis = askedAt.offRouteSinceEpochMillis,
            isStartUnseen = askedAt.isStartUnseen,
        )
    }

    /** Everything but where on the trip guidance is: completed places and the rest must not change. */
    private fun NavigationProgress.apartFromLegPosition(): NavigationProgress = copy(
        legIndex = 0,
        stepIndex = 0,
        state = NavigationState.PLANNED,
        dwellingUntilEpochMillis = null,
        isStartUnseen = false,
    )
}
