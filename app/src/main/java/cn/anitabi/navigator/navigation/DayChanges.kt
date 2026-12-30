package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.navigation.afterRouteRefresh
import cn.anitabi.navigator.core.navigation.LEG_BEHIND_STATES
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.stageOf
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.editActiveTourFuture
import cn.anitabi.navigator.core.routing.formatTransitDepartureTime
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.repository.TourRepository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal val NavigationRuntimeState.remainingPlaces: List<PilgrimagePoint>
    get() {
        val p = progress ?: return emptyList()
        val route = plan ?: return emptyList()
        val ids = route.legs.drop(p.legIndex.coerceAtLeast(0)).mapNotNullTo(hashSetOf()) { it.destinationPointId }
        return route.orderedPoints.filter { it.id in ids && it.id !in p.completedPointIds }
    }

internal fun TourPlan.fixedStop() = schedule?.returnPointId ?: orderedPoints.lastOrNull()?.id.takeIf { endPolicy == EndPolicy.FIXED }

internal val NavigationRuntimeState.lockCurrentTarget: Boolean
    get() = rideProgress?.onBoard == true || plan?.externalMap != null && progress?.state !in LEG_BEHIND_STATES

internal fun NavigationRuntimeState.optionalStop(): PilgrimagePoint? {
    val route = plan ?: return null
    val rules = route.schedule?.rules ?: return null
    return remainingPlaces.asReversed().firstOrNull { it.id != route.fixedStop() && rules[it.id]?.required == false }
}

/** Read the remaining journey once, including only the unspent part of the current stay. */
internal fun NavigationRuntimeState.finishAt(now: Instant): Instant? {
    val route = plan ?: return null
    val step = progress ?: return null
    if (route.externalMap != null || hasOldTimes || isRerouting || isLocationLost || isLocationStale ||
        step.isPaused || step.isOver || route.legs.isEmpty()) return null
    val between = step.state in LEG_BEHIND_STATES
    var cursor = now
    if (step.state == NavigationState.DWELLING) {
        step.dwellingUntilEpochMillis?.let { cursor = maxOf(now, Instant.ofEpochMilli(it)) }
    }
    val start = (step.legIndex + if (between) 1 else 0).coerceAtLeast(0)
    for (index in start..route.legs.lastIndex) {
        val part = route.legs[index]
        val aboard = index == step.legIndex && rideProgress?.onBoard == true
        if (part.mode == TravelMode.TRANSIT) {
            val ride = part.transit ?: return null
            if (ride.cancelled || ride.isExample || aboard && isOnEarlierRide) return null
            fun time(s: String?) = runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
            val to = time(ride.arrivalTime) ?: return null
            val from = time(ride.departureTime) ?: return null
            if ((!aboard && from < cursor) || to < cursor || to < from) return null
            cursor = to
        } else {
            val position = routePosition?.takeIf { !between && index == step.legIndex && it.lengthMeters > 0 }
            val left = if (position != null) 1.0 - (position.alongMeters / position.lengthMeters).coerceIn(0.0, 1.0) else 1.0
            cursor = cursor.plusSeconds((part.durationSeconds * left).roundToLong())
        }
        part.destinationPointId?.let { cursor = cursor.plusSeconds(route.stayAt(it) * 60L) }
    }
    return cursor
}

internal data class DayChange(
    val ordered: List<String>,
    val skip: Set<String> = emptySet(),
    val move: Map<String, String> = emptyMap(),
    val extra: Int = 0,
) {
    val removed get() = skip + move.keys
    val kept get() = ordered.filterNot { it in removed }

    fun movable(fixed: Set<String>) = kept.filterNot { it in fixed }

    /** Leave the current ride, the return stop and any skipped rows in their original slots. */
    fun reorder(from: Int, to: Int, fixed: Set<String>): DayChange {
        val moving = movable(fixed).toMutableList()
        if (from == to || from !in moving.indices || to !in moving.indices) return this
        moving.add(to, moving.removeAt(from))
        val locked = fixed + removed
        val next = moving.iterator()
        return copy(ordered = ordered.map { if (it in locked) it else next.next() })
    }

    fun canMove(trip: Journey, dayId: String, now: Instant): Boolean {
        val source = trip.days.find { it.id == dayId } ?: return false
        return move.values.all { id ->
            trip.days.any { it.id == id && it.date > source.date && !it.isPast(now) }
        }
    }

    fun applyTo(trip: Journey, dayId: String, currentId: String?, now: Instant): Journey {
        require(canMove(trip, dayId, now))
        require(trip.days.any { it.id == dayId } && move.values.none { it == dayId })
        val assigned = move.entries.fold(trip) { result, (point, other) ->
            val stop = result.days.find { it.id == dayId }?.next?.find { it.scene.id == point }
                ?: throw IllegalStateException("行程已变化")
            result.moveStop(stop.id, other).also { check(it !== result) }
        }
        return assigned.edit(dayId) { day ->
            val updated = day.stops.map {
                when {
                    it.scene.id in skip && it.status == StopStatus.PLANNED -> it.copy(status = StopStatus.SKIPPED)
                    it.scene.id == currentId -> it.copy(minutes = (it.minutes + extra).coerceAtMost(999))
                    else -> it
                }
            }
            val ahead = updated.filter { it.scene.id in kept }.sortedBy { kept.indexOf(it.scene.id) }
            day.copy(stops = updated.filterNot { it.scene.id in kept } + ahead)
        }
    }
}

internal data class ChangePreview(
    val before: NavigationRuntimeState,
    val plan: TourPlan,
    val progress: NavigationProgress,
    val from: Journey?,
    val to: Journey?,
    val at: Instant,
    val finish: Instant?,
    val change: DayChange,
) {
    fun current(state: NavigationRuntimeState, journal: Journal, now: Instant): Boolean {
        val old = before.plan ?: return false
        val stage = before.progress?.let(old::stageOf) ?: return false
        if (now < at || now > at.plusSeconds(60) || state.plan != old || !state.isRunning || state.isRerouting ||
            state.isLocationStale != before.isLocationStale || state.isLocationLost != before.isLocationLost ||
            state.isOnEarlierRide != before.isOnEarlierRide || state.hasOldTimes != before.hasOldTimes ||
            state.connectionNotice != before.connectionNotice || state.rideKey != before.rideKey ||
            state.lockCurrentTarget != before.lockCurrentTarget ||
            state.progress?.let(old::stageOf) != stage || state.progress.legIndex != before.progress.legIndex
        ) return false
        if (from != null) {
            val day = old.schedule?.dayId ?: return false
            if (journal.journey(day) != from || !change.canMove(from, day, now)) return false
        }
        val here = state.currentLocation
        if (here != null && before.currentLocation != null && TourOptimizer.haversineMeters(here, before.currentLocation) > 65) return false
        if (finish != null) {
            val refreshed = state.showing(plan, progress).finishAt(now) ?: return false
            if (kotlin.math.abs(refreshed.epochSecond - finish.epochSecond) > 60) return false
            val deadline = plan.schedule?.deadline
            if (deadline != null && (finish > deadline) != (refreshed > deadline)) return false
        }
        return true
    }
}

private fun NavigationRuntimeState.showing(result: TourPlan, step: NavigationProgress) = copy(
    plan = result, progress = step,
    routePosition = routePosition.takeIf { result.legs === plan?.legs },
)

/** A preview never updates the service, journal, selected route or saved trip. */
internal suspend fun planChange(
    state: NavigationRuntimeState, book: Journal, change: DayChange, planner: TourPlanner, now: Instant,
): ChangePreview {
    val before = requireNotNull(state.plan)
    val previous = requireNotNull(state.progress)
    require(state.isRunning && !state.isRerouting && !previous.isPaused && !previous.isOver)
    val ahead = state.remainingPlaces
    require(change.ordered.size == ahead.size && change.ordered.toSet() == ahead.map { it.id }.toSet())
    require(change.removed.all { it in change.ordered } && change.skip.intersect(change.move.keys).isEmpty())
    val end = before.fixedStop()
    require(end == null || end !in change.ordered || end == change.kept.lastOrNull())
    require(change.extra in 0..999 && (change.extra == 0 || previous.state == NavigationState.DWELLING))
    val stay = if (previous.state == NavigationState.DWELLING) {
        before.legs.getOrNull(previous.legIndex)?.destinationPointId ?: previous.completedPointIds.lastOrNull()
    } else null
    val policy = before.schedule
    val from = policy?.dayId?.let(book::journey)
    require(change.move.isEmpty() || from != null)
    val to = if (from != null) change.applyTo(from, policy.dayId, stay, now) else null
    val until = if (change.extra > 0) maxOf(previous.dwellingUntilEpochMillis ?: 0L, now.toEpochMilli()) + 60_000L * change.extra
        else previous.dwellingUntilEpochMillis
    val leaving = maxOf(now, Instant.ofEpochMilli(until ?: 0))
    val zone = policy?.zone?.let(ZoneId::of) ?: ZoneId.systemDefault()
    val whenLeaving = formatTransitDepartureTime(leaving.atZone(zone).toOffsetDateTime())
    val steps = change.kept.map { id -> ahead.first { it.id == id } }
    val changed = change.kept != ahead.map { it.id }
    val result: TourPlan
    val progress: NavigationProgress
    if (!changed && (before.mode != TravelMode.TRANSIT || before.externalMap != null || steps.isEmpty())) {
        result = before
        progress = previous.copy(dwellingUntilEpochMillis = until)
    } else if (before.externalMap != null) {
        // The external map owns the road directions. Only our list and the stay timer can change.
        if (state.lockCurrentTarget) require(steps.firstOrNull()?.id == ahead.firstOrNull()?.id)
        val prefix = before.orderedPoints.filter { it.id in previous.completedPointIds }
        val retained = before.selectedPoints.filterNot { it.id in change.removed }
        require(retained.isNotEmpty())
        result = before.copy(orderedPoints = prefix + steps, selectedPoints = retained, isOrderByHand = true)
            .forExternalMap(before.externalMap)
        progress = previous.copy(dwellingUntilEpochMillis = until)
    } else if (state.rideProgress?.onBoard == true) {
        // Never ask for a transit origin in the middle of a moving train.
        require(steps.firstOrNull()?.id == ahead.firstOrNull()?.id)
        result = editActiveTourFuture(before, previous, steps.drop(1), planner, whenLeaving).plan
        progress = previous
    } else {
        val here = state.currentLocation?.takeUnless { state.isLocationLost || state.isLocationStale }
            ?: before.legs.getOrNull(previous.legIndex)?.to?.takeIf { previous.state == NavigationState.DWELLING }
            ?: throw IllegalStateException("等待定位")
        val remaining = before.copy(
            orderedPoints = steps,
            selectedPoints = before.selectedPoints.filterNot { it.id in change.removed },
            isOrderByHand = true,
        )
        require(remaining.selectedPoints.isNotEmpty())
        result = planner.replanRemaining(remaining, here, previous.completedPointIds, whenLeaving, keepOrder = true)
        progress = previous.copy(dwellingUntilEpochMillis = until).afterRouteRefresh(result.legs.isNotEmpty())
    }
    val revised = if (policy == null || change.removed.isEmpty()) result else result.copy(
        schedule = policy.copy(
            movedCount = policy.movedCount + change.move.size,
            skippedCount = policy.skippedCount + change.skip.size,
        ),
    )
    val displayed = state.showing(revised, progress)
    return ChangePreview(state, revised, progress, from, to, now, displayed.finishAt(now), change)
}

/** Persist the two views of a day together before asking the running service to take over. */
internal suspend fun applyChange(
    preview: ChangePreview,
    repository: TourRepository,
    store: JournalStore,
    guidance: RunningGuidance,
    now: () -> Instant = Instant::now,
): Boolean {
    val snapshot = NavigationRuntime.state.value
    val original = snapshot.plan ?: return false
    val stage = snapshot.progress ?: return false
    if (!preview.current(snapshot, store.state.value, now())) return false
    val updated = if (preview.progress == preview.before.progress) stage else preview.progress
    return withContext(NonCancellable) {
        val committed = repository.saveActiveEditIfCurrent(original, stage, preview.plan, updated) {
            if (preview.to == null || preview.to == preview.from) {
                preview.current(NavigationRuntime.state.value, store.state.value, now())
            } else {
                var saved = false
                store.update { latest ->
                    if (preview.current(NavigationRuntime.state.value, latest, now())) {
                        saved = true
                        latest.save(preview.to)
                    } else latest
                } && saved
            }
        }
        if (!committed) return@withContext false
        val runtime = NavigationRuntime.state.value
        // A different trip may have taken over while the files were being written.
        if (!runtime.isRunning || runtime.plan?.id != original.id || guidance.activeTourId()?.let { it != original.id } == true) {
            return@withContext true
        }
        repository.noteRuntimeProgress(updated)
        val result = runCatching { guidance.reload(preview.plan) }.getOrDefault(TourReloadResult.FAILED)
        if (result == TourReloadResult.FAILED && NavigationRuntime.state.value.plan == original &&
            guidance.activeTourId()?.let { it != original.id } != true
        ) {
            guidance.stop(original)
            NavigationRuntime.update { current ->
                if (current.plan != original) current else NavigationRuntimeState(
                    isRunning = false, plan = preview.plan, progress = updated, errorMessage = "调整已保存，请继续导航。",
                ).withPositionOf(current)
            }
        }
        true
    }
}
