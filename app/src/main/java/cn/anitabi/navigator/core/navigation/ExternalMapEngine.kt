package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.routing.TourOptimizer

/** Where a trip in a map app stands, and how sure we are that the user reached the current stop. */
data class ExternalTripState(
    val progress: NavigationProgress,
    val targetDistanceMeters: Double? = null,
    val arrival: ArrivalEvidence = ArrivalEvidence(),
)

/** Time spent near the stop. Times are elapsed realtime, so a changed clock does not count. */
data class ArrivalEvidence(
    val nearMillis: Long = 0L,
    val lastNearAtMillis: Long? = null,
    val lastGoodFixAtMillis: Long? = null,
)

data class ExternalTripFix(
    val coordinate: GeoPoint,
    val accuracyMeters: Double,
    val elapsedRealtimeMillis: Long,
)

/**
 * The steps of a trip whose legs a map app guides. The map app does not say when the user arrived,
 * so this watches how close they are, and the user confirms each arrival and starts each leg.
 * Every function returns the next state; nothing changes until the caller keeps it.
 */
class ExternalMapEngine(private val plan: TourPlan) {
    init {
        requireNotNull(plan.externalMap) { "This trip is guided in the app" }
        require(plan.dwellMinutes >= 0) { "Dwell time cannot be negative" }
    }

    fun start(state: ExternalTripState): ExternalTripState {
        val progress = state.progress
        if (progress.state != NavigationState.PLANNED) return state
        return ExternalTripState(
            if (plan.legs.isEmpty()) {
                progress.copy(state = NavigationState.COMPLETED)
            } else {
                progress.copy(
                    state = NavigationState.NAVIGATING,
                    legIndex = progress.legIndex.coerceIn(plan.legs.indices),
                    stepIndex = 0,
                )
            },
        )
    }

    fun onLocation(state: ExternalTripState, fix: ExternalTripFix): ExternalTripState {
        val target = plan.legs.getOrNull(state.progress.legIndex)?.to
        if (!state.progress.isMoving || target == null) return state
        val distance = TourOptimizer.haversineMeters(fix.coordinate, target)
        val isUsable = locationFixQuality(fix.accuracyMeters) != LocationFixQuality.UNUSABLE
        val measured = if (isUsable) state.copy(targetDistanceMeters = distance) else state
        if (state.progress.state != NavigationState.NAVIGATING) return measured

        val arrival = state.arrival.withoutStaleFixes(fix.elapsedRealtimeMillis).after(fix, distance)
        val arrived = arrival.nearMillis >= ARRIVAL_CONFIRMATION_MILLIS
        return measured.copy(
            arrival = arrival,
            progress = if (arrived) state.progress.copy(state = NavigationState.ARRIVING) else state.progress,
        )
    }

    fun onTick(state: ExternalTripState, nowEpochMillis: Long, nowElapsedRealtimeMillis: Long): ExternalTripState {
        if (!state.progress.isMoving) return state
        return when (state.progress.state) {
            NavigationState.NAVIGATING -> state.copy(arrival = state.arrival.withoutStaleFixes(nowElapsedRealtimeMillis))
            NavigationState.DWELLING -> {
                val deadline = state.progress.dwellingUntilEpochMillis
                if (deadline != null && nowEpochMillis >= deadline) afterDwelling(state) else state
            }
            else -> state
        }
    }

    /** True while nothing suggests that the user is there, so confirming needs a second question. */
    fun isArrivalEarly(state: ExternalTripState): Boolean =
        !state.progress.isPaused && state.progress.state == NavigationState.NAVIGATING

    fun confirmArrival(state: ExternalTripState, nowEpochMillis: Long): ExternalTripState {
        val progress = state.progress
        if (progress.isPaused || progress.state !in setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING)) return state
        // Back at the start of a round trip there is nothing to look at and no leg after it.
        val reachedPointId = plan.legs.getOrNull(progress.legIndex)?.destinationPointId
            ?: return ExternalTripState(progress.copy(state = NavigationState.COMPLETED, dwellingUntilEpochMillis = null))
        val staying = ExternalTripState(
            progress.copy(
                completedPointIds = progress.completedPointIds + reachedPointId,
                state = NavigationState.DWELLING,
                dwellingUntilEpochMillis = nowEpochMillis + plan.stayAt(reachedPointId) * MILLIS_PER_MINUTE,
            ),
        )
        // Whoever confirms an arrival is told at once whether the trip is over with it.
        return if (plan.stayAt(reachedPointId) == 0) afterDwelling(staying) else staying
    }

    /** Leaves the current stop, also before its dwell time is over. */
    fun startNextLeg(state: ExternalTripState): ExternalTripState {
        val progress = state.progress
        if (progress.isPaused || progress.state !in LEG_BEHIND_STATES) return state
        val nextLegIndex = progress.legIndex + 1
        return ExternalTripState(
            if (nextLegIndex in plan.legs.indices) {
                progress.copy(
                    legIndex = nextLegIndex,
                    stepIndex = 0,
                    state = NavigationState.NAVIGATING,
                    dwellingUntilEpochMillis = null,
                )
            } else {
                progress.copy(state = NavigationState.COMPLETED, dwellingUntilEpochMillis = null)
            },
        )
    }

    fun pause(state: ExternalTripState, nowEpochMillis: Long): ExternalTripState {
        if (!state.progress.isMoving || state.progress.state == NavigationState.PLANNED) return state
        return state.copy(
            progress = state.progress.copy(isPaused = true, pausedAtEpochMillis = nowEpochMillis),
            arrival = ArrivalEvidence(),
        )
    }

    /** The dwell time goes on where it stopped when the trip was paused. */
    fun resume(state: ExternalTripState, nowEpochMillis: Long): ExternalTripState {
        val progress = state.progress
        if (!progress.isPaused) return state
        val pausedMillis = (nowEpochMillis - (progress.pausedAtEpochMillis ?: nowEpochMillis)).coerceAtLeast(0L)
        return state.copy(
            progress = progress.copy(
                isPaused = false,
                pausedAtEpochMillis = null,
                dwellingUntilEpochMillis = progress.dwellingUntilEpochMillis?.plus(pausedMillis),
            ),
            arrival = ArrivalEvidence(),
        )
    }

    /**
     * Stops the trip as one guided in the app is stopped: it is planned as before, keeps the places
     * already reached and goes on with the next one when it is started again. With no leg left it is over.
     */
    fun end(state: ExternalTripState): ExternalTripState {
        val progress = state.progress
        if (progress.isOver) return state
        val nextLegIndex = if (progress.state in LEG_BEHIND_STATES) progress.legIndex + 1 else progress.legIndex
        val hasLegLeft = nextLegIndex in plan.legs.indices
        return ExternalTripState(
            progress.copy(
                state = if (hasLegLeft) NavigationState.PLANNED else NavigationState.COMPLETED,
                legIndex = if (hasLegLeft) nextLegIndex else progress.legIndex,
                stepIndex = 0,
                isPaused = false,
                pausedAtEpochMillis = null,
                dwellingUntilEpochMillis = null,
            ),
        )
    }

    private fun afterDwelling(state: ExternalTripState): ExternalTripState = ExternalTripState(
        state.progress.copy(
            state = if (state.progress.legIndex < plan.legs.lastIndex) NavigationState.NEXT_STOP else NavigationState.COMPLETED,
            dwellingUntilEpochMillis = null,
        ),
    )

    companion object {
        const val MAX_FIX_ACCURACY_METERS = 50.0
        const val ARRIVAL_RADIUS_METERS = 80.0
        const val ARRIVAL_RESET_RADIUS_METERS = 120.0
        const val ARRIVAL_CONFIRMATION_MILLIS = 15_000L
        const val MAX_FIX_GAP_MILLIS = 5_000L
        private const val MILLIS_PER_MINUTE = 60_000L
    }
}

/** Finished or ended; nothing about the trip changes any more. */
val NavigationState.isOver: Boolean
    get() = this == NavigationState.COMPLETED || this == NavigationState.ENDED

val NavigationProgress.isOver: Boolean get() = state.isOver

private val NavigationProgress.isMoving: Boolean
    get() = !isPaused && !isOver

/** A gap between good fixes means the user may have been anywhere, so the count starts again. */
private fun ArrivalEvidence.withoutStaleFixes(nowElapsedRealtimeMillis: Long): ArrivalEvidence =
    if (lastGoodFixAtMillis != null && nowElapsedRealtimeMillis - lastGoodFixAtMillis > ExternalMapEngine.MAX_FIX_GAP_MILLIS) {
        ArrivalEvidence()
    } else {
        this
    }

/** Between the two radii the count waits: a fix that jumps out for a moment does not undo it. */
private fun ArrivalEvidence.after(fix: ExternalTripFix, distanceMeters: Double): ArrivalEvidence {
    val now = fix.elapsedRealtimeMillis
    return when {
        fix.accuracyMeters > ExternalMapEngine.MAX_FIX_ACCURACY_METERS -> copy(lastNearAtMillis = null)
        distanceMeters <= ExternalMapEngine.ARRIVAL_RADIUS_METERS -> ArrivalEvidence(
            nearMillis = nearMillis + (lastNearAtMillis?.let { (now - it).coerceAtLeast(0L) } ?: 0L),
            lastNearAtMillis = now,
            lastGoodFixAtMillis = now,
        )
        distanceMeters <= ExternalMapEngine.ARRIVAL_RESET_RADIUS_METERS ->
            copy(lastNearAtMillis = null, lastGoodFixAtMillis = now)
        else -> ArrivalEvidence(lastGoodFixAtMillis = now)
    }
}
