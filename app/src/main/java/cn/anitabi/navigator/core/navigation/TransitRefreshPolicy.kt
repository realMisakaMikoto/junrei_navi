package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode

object TransitRefreshPolicy {
    const val MISSED_CONNECTION_GRACE_MILLIS = 2 * 60_000L

    /** A fix older than this no longer says where a new route should start. */
    const val ORIGIN_FIX_MAX_AGE_MILLIS = 60_000L

    /** In these states the user has finished the current leg, so they are at its end. */
    private val LEG_FINISHED_STATES = setOf(
        NavigationState.ARRIVING,
        NavigationState.DWELLING,
        NavigationState.NEXT_STOP,
    )

    fun shouldRefresh(
        plan: TourPlan,
        progress: NavigationProgress,
        targetPointId: String?,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (plan.mode != TravelMode.TRANSIT) return false
        val currentLeg = plan.legs.getOrNull(progress.legIndex)
        val completedPilgrimageStop = progress.state == NavigationState.NEXT_STOP && targetPointId != null
        val cancelledLeg = progress.state == NavigationState.NAVIGATING && currentLeg?.transit?.cancelled == true
        val nextTransit = plan.legs.getOrNull(progress.legIndex + 1)?.transit
        val missedConnection = progress.state == NavigationState.NEXT_STOP &&
            targetPointId == null &&
            nextTransit?.vehicleMode != "WALK" &&
            nextTransit?.departureTime
                ?.let(::timetableMillisOrNull)
                ?.let { departure -> nowEpochMillis - departure > MISSED_CONNECTION_GRACE_MILLIS } == true
        return completedPilgrimageStop || cancelledLeg || missedConnection
    }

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
     * Whether a route planned again for [askedAt] still fits guidance that has since reached
     * [current]. Every route planned again is checked here, the one after leaving a road route
     * included. One planned at the end of a leg covers everything after that leg, so it still fits
     * while the user is at that end or has only started the next leg: guidance leaves a finished
     * leg a second after reaching it, sooner than any route comes back. Once a place is completed
     * or guidance is past the start of the next leg, the route would lead back, so it does not
     * fit. One planned while a leg is under way fits only as long as nothing has changed.
     */
    fun stillApplies(askedAt: NavigationProgress, current: NavigationProgress): Boolean {
        if (current == askedAt) return true
        if (askedAt.state !in LEG_FINISHED_STATES) return false
        val stillAtEnd = current.legIndex == askedAt.legIndex && current.state in LEG_FINISHED_STATES
        val startedNextLeg = current.legIndex == askedAt.legIndex + 1 && current.state == NavigationState.NAVIGATING
        return (stillAtEnd || startedNextLeg) && current.apartFromLegPosition() == askedAt.apartFromLegPosition()
    }

    /** Everything but where on the trip guidance is: completed places and the rest must not change. */
    private fun NavigationProgress.apartFromLegPosition(): NavigationProgress = copy(
        legIndex = 0,
        stepIndex = 0,
        state = NavigationState.PLANNED,
        dwellingUntilEpochMillis = null,
    )
}
