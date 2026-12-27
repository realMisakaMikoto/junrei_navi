package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.namedAfterItsWorks
import cn.anitabi.navigator.core.model.placesInOrder
import cn.anitabi.navigator.core.navigation.LEG_BEHIND_STATES
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.isSameWayAs
import cn.anitabi.navigator.core.navigation.stageOf
import cn.anitabi.navigator.core.navigation.withNewsSince
import cn.anitabi.navigator.core.routing.ActiveTourEditException
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.editActiveTourFuture
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.navigation.wayAhead
import cn.anitabi.navigator.ui.planner.PlannerStorageException
import cn.anitabi.navigator.ui.planner.PlanningClock
import cn.anitabi.navigator.ui.planner.plannerFailureMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class ActiveTourEditUiState(
    val isOpen: Boolean = false,
    /** The trip this was opened for. It neither shows on another one nor changes it. */
    val tourId: String? = null,
    val futurePoints: List<PilgrimagePoint> = emptyList(),
    /** [futurePoints] as the route had them when the list was shown. What differs the user has done. */
    val shownPoints: List<PilgrimagePoint> = emptyList(),
    val availablePoints: List<PilgrimagePoint> = emptyList(),
    val lockedPointIds: Set<String> = emptySet(),
    val fixedEndPointId: String? = null,
    /** The number the first of [futurePoints] has on the map and on the card. */
    val firstNumber: Int = 1,
    /**
     * How far each of [availablePoints] lies from the way ahead, by its id; without an entry nobody
     * knows. Null until that is worked out and they are in their order.
     */
    val metersFromRoute: Map<String, Double>? = null,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
) {
    /** The user heads for the place the trip has to end at, so nothing can come after it any more. */
    val isEndAhead: Boolean get() = fixedEndPointId != null && fixedEndPointId in lockedPointIds

    val addablePoints: List<PilgrimagePoint>
        get() = if (isEndAhead) emptyList() else availablePoints.filter { candidate -> futurePoints.none { it.id == candidate.id } }
}

/** What the editor of the later places asks of the guidance that runs the trip. */
internal interface RunningGuidance {
    /** Lets it go on with [plan] as it was just saved. */
    suspend fun reload(plan: TourPlan): TourReloadResult

    /** The trip the app would come back to after a restart. */
    fun activeTourId(): String?

    fun stop(plan: TourPlan)
}

/**
 * The places after the one the user heads for, while the trip is under way: keeps what the user
 * does to the list, looks up the new way and hands it to the guidance. The user walks on in the
 * meantime, which changes nothing about the later places until another one is ahead or a new route
 * has them in another order.
 */
internal class LaterStopsEditor(
    private val repository: TourRepository,
    private val planner: TourPlanner,
    private val guidance: RunningGuidance,
    private val clock: PlanningClock,
    private val measuring: CoroutineDispatcher = Dispatchers.Default,
    private val isOffline: () -> Boolean = { false },
) {
    private val mutableState = MutableStateFlow(ActiveTourEditUiState())
    val state: StateFlow<ActiveTourEditUiState> = mutableState.asStateFlow()

    /** Shows the list at once. The places to add follow as soon as they are in their order. */
    suspend fun open(availablePoints: List<PilgrimagePoint>) {
        val runtime = NavigationRuntime.state.value
        val opened = laterStops(runtime, availablePoints) ?: return
        mutableState.value = opened
        val ordered = withContext(measuring) { opened.nearestFirst(runtime) }
        // Only for the places it was worked out for: the list may be closed by now, or a newer one.
        mutableState.update { current ->
            if (current.availablePoints !== opened.availablePoints) return@update current
            current.copy(availablePoints = ordered.availablePoints, metersFromRoute = ordered.metersFromRoute)
        }
    }

    fun close() {
        mutableState.value = ActiveTourEditUiState()
    }

    fun add(pointId: String) = change { current ->
        val point = current.addablePoints.firstOrNull { it.id == pointId } ?: return@change current
        val end = current.futurePoints.indexOfFirst { it.id == current.fixedEndPointId }
        val index = if (end >= 0) end else current.futurePoints.size
        val before = current.futurePoints.take(index)
        current.copy(futurePoints = before + point + current.futurePoints.drop(index), errorMessage = null)
    }

    fun remove(pointId: String) = change { current ->
        if (pointId == current.fixedEndPointId) return@change current
        current.copy(futurePoints = current.futurePoints.filterNot { it.id == pointId }, errorMessage = null)
    }

    fun move(index: Int, delta: Int) = change { current ->
        val moved = current.futurePoints.getOrNull(index) ?: return@change current
        val passed = current.futurePoints.getOrNull(index + delta) ?: return@change current
        if (current.fixedEndPointId == moved.id || current.fixedEndPointId == passed.id) return@change current
        val others = current.futurePoints - moved
        val target = index + delta
        current.copy(futurePoints = others.take(target) + moved + others.drop(target), errorMessage = null)
    }

    /** What is being saved stays as it was sent; a change to it now would be lost without a word. */
    private fun change(edit: (ActiveTourEditUiState) -> ActiveTourEditUiState) =
        mutableState.update { if (it.isSaving) it else edit(it) }

    suspend fun save() {
        val draft = state.value
        if (!draft.isOpen || draft.isSaving) return
        val runtime = NavigationRuntime.state.value
        val plan = runtime.plan?.takeIf { it.id == draft.tourId }
        val progress = runtime.progress
        if (plan == null || progress == null) {
            mutableState.update { it.copy(errorMessage = NavigationMessageCopy.EDIT_CLOSED) }
            return
        }
        mutableState.update { it.copy(isSaving = true, errorMessage = null) }
        try {
            requireUpToDate(draft, runtime)
            commit(plan, progress, draft.futurePoints)
            endSaving(draft) { ActiveTourEditUiState() }
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: ActiveTourEditException) {
            val upToDate = onWhatIsAheadNow(draft)
            endSaving(draft) { upToDate ?: it.copy(isSaving = false, errorMessage = NavigationMessageCopy.EDIT_CLOSED) }
        } catch (exception: Exception) {
            endSaving(draft) { it.copy(isSaving = false, errorMessage = plannerFailureMessage(exception, isOffline())) }
        }
    }

    /**
     * The list leaves out the places reached and the one ahead. If a new route has put another one
     * first since it was shown, the place guidance headed for comes later now, and saving the list
     * would take it out of the trip although the user never did. The other way round, a place they
     * took out that is ahead by now would stay without a word. And an order they never touched
     * would be kept as their own, against the better one of the new route.
     */
    private fun requireUpToDate(draft: ActiveTourEditUiState, runtime: NavigationRuntimeState) {
        val now = laterStops(runtime, draft.availablePoints)
        if (now?.lockedPointIds == draft.lockedPointIds && draft.carriedOverTo(now) == draft.futurePoints) return
        throw ActiveTourEditException("The trip has changed since the list was shown")
    }

    /**
     * Keeps what the user did to the places that are still ahead, so that saving again is all there
     * is to do. Null when no try can help: the trip is over, or its chosen end is the next place.
     */
    private suspend fun onWhatIsAheadNow(draft: ActiveTourEditUiState): ActiveTourEditUiState? {
        val runtime = NavigationRuntime.state.value
        val ahead = laterStops(runtime, draft.availablePoints)?.takeIf { it.tourId == draft.tourId && !it.isEndAhead } ?: return null
        return withContext(measuring) { ahead.nearestFirst(runtime) }.copy(
            futurePoints = draft.carriedOverTo(ahead),
            errorMessage = NavigationMessageCopy.EDIT_REFUSED,
        )
    }

    /**
     * Only for the list that was [sent]: it may have been closed in the meantime, and another one be
     * open by now or even being saved.
     */
    private fun endSaving(sent: ActiveTourEditUiState, result: (ActiveTourEditUiState) -> ActiveTourEditUiState) =
        mutableState.update { if (it.isSaving && it.futurePoints === sent.futurePoints) result(it) else it }

    private suspend fun commit(plan: TourPlan, askedAt: NavigationProgress, later: List<PilgrimagePoint>) {
        val edited = editActiveTourFuture(plan, askedAt, later, planner, clock.nowAt(plan.selectedPoints)).plan
            .namedAfterItsWorks(before = plan)
        if (edited == plan) return
        val now = NavigationRuntime.state.value
        val progress = now.progress?.takeIf { now.plan?.isSameWayAs(plan) == true && plan.stageOf(it) == plan.stageOf(askedAt) }
        val current = now.plan
        if (progress == null || current == null) {
            throw ActiveTourEditException("The trip went on while the way to its later places was looked up")
        }
        // The next train may be known to be late by now, which has nothing to do with the later places.
        val upToDate = edited.withNewsSince(plan, current)
        if (!store(current, upToDate, progress)) {
            throw ActiveTourEditException("The trip went on while its later places were saved")
        }
        if (now.isRunning) {
            handOver(current, upToDate, progress)
        } else {
            NavigationRuntime.update {
                it.copy(plan = upToDate, progress = progress, isRunning = false, isRerouting = false).withMessage(null)
            }
        }
    }

    private suspend fun store(plan: TourPlan, edited: TourPlan, progress: NavigationProgress): Boolean = try {
        repository.saveActiveEditIfCurrent(plan, progress, edited, progress)
    } catch (exception: CancellationException) {
        throw exception
    } catch (exception: Exception) {
        throw PlannerStorageException(exception)
    }

    /** Guidance that did not answer may still run the old way; it must not go on beside the saved one. */
    private suspend fun handOver(plan: TourPlan, edited: TourPlan, progress: NavigationProgress) {
        val result = guidance.reload(edited)
        val runtime = NavigationRuntime.state.value
        val isOnNewWay = runtime.isRunning && runtime.plan?.id == edited.id && runtime.plan != plan
        if (result == TourReloadResult.RELOADED && isOnNewWay) return
        val persisted = persistedTrip(edited.id)
        if (hasEndedAsEdited(edited, persisted)) return
        if (!activeEditPlanStillPersisted(edited, persisted)) {
            throw ActiveTourEditException("The trip went on before guidance took over its later places")
        }
        // Another command has the trip now, or it is still being loaded: either goes on with what was saved.
        if (result == TourReloadResult.SUPERSEDED || result == TourReloadResult.TIMED_OUT) return
        if (shouldStopAfterReloadFailure(edited, progress, plan, progress, persisted, runtime, guidance.activeTourId())) {
            guidance.stop(edited)
            NavigationRuntime.set(
                NavigationRuntimeState(
                    plan = edited,
                    progress = progress,
                    errorMessage = NavigationMessageCopy.EDIT_SAVED_STOPPED,
                ).withPositionOf(runtime),
            )
        }
    }

    /** Null also when it cannot be read: then nobody can promise that the change was kept. */
    private suspend fun persistedTrip(id: String): SavedTour? = try {
        repository.get(id)
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        null
    }
}

/** What can be changed in the trip on screen, or null while it is not under way or no place is ahead. */
internal fun laterStops(runtime: NavigationRuntimeState, availablePoints: List<PilgrimagePoint>): ActiveTourEditUiState? {
    val plan = runtime.plan ?: return null
    val progress = runtime.progress?.takeUnless { it.isOver || it.state == NavigationState.PLANNED } ?: return null
    val isBetweenLegs = progress.legIndex == -1 && progress.state in LEG_BEHIND_STATES
    val ahead = if (isBetweenLegs) {
        -1
    } else {
        val target = plan.legs.drop(progress.legIndex.coerceAtLeast(0)).firstNotNullOfOrNull { it.destinationPointId }
        plan.orderedPoints.indexOfFirst { it.id == target }.takeIf { it >= 0 } ?: return null
    }
    val locked = plan.orderedPoints.take(ahead + 1).mapTo(mutableSetOf()) { it.id } + progress.completedPointIds
    val later = plan.orderedPoints.drop(ahead + 1)
    return ActiveTourEditUiState(
        isOpen = true,
        tourId = plan.id,
        futurePoints = later,
        shownPoints = later,
        // The trip's own come first: a place taken out must come back as the one the trip has.
        availablePoints = (plan.selectedPoints + availablePoints).distinctBy(PilgrimagePoint::id).filterNot { it.id in locked },
        lockedPointIds = locked,
        fixedEndPointId = plan.orderedPoints.lastOrNull()?.id?.takeIf { plan.endPolicy == EndPolicy.FIXED },
        firstNumber = plan.placesInOrder(progress.completedPointIds).size - later.size + 1,
    )
}

/**
 * This list for the later places of [now], with what the user did to it. A place it left out because
 * it was ahead then comes before the others. An order they never touched is the one of the new route.
 */
private fun ActiveTourEditUiState.carriedOverTo(now: ActiveTourEditUiState): List<PilgrimagePoint> {
    val aheadBefore = now.futurePoints.filter { it.id in lockedPointIds }
    val places = aheadBefore + futurePoints.filterNot { it.id in now.lockedPointIds }
    val isOrderTheirs = futurePoints != futurePoints.inOrderOf(shownPoints, fixedEndPointId)
    return if (isOrderTheirs) places else places.inOrderOf(now.shownPoints, now.fixedEndPointId)
}

/** The places in the order of [route]. Those added to it follow as they are, and a chosen end stays last. */
private fun List<PilgrimagePoint>.inOrderOf(route: List<PilgrimagePoint>, endId: String?): List<PilgrimagePoint> {
    val positions = route.withIndex().associate { (index, place) -> place.id to index }
    return sortedWith(compareBy({ it.id == endId }, { positions[it.id] ?: route.size }))
}

/**
 * The places to add in the order of how near they lie to the way ahead. A work can have a thousand
 * of them and the way ten thousand corners, which would hold up the screen for a moment.
 */
private fun ActiveTourEditUiState.nearestFirst(runtime: NavigationRuntimeState): ActiveTourEditUiState {
    val way = wayAhead(runtime.plan ?: return this, runtime)
    val meters = availablePoints
        .mapNotNull { place -> way.metersTo(place.coordinate)?.let { place.id to it } }
        .toMap()
    return copy(availablePoints = availablePoints.sortedBy { meters[it.id] ?: Double.POSITIVE_INFINITY }, metersFromRoute = meters)
}

/** True when guidance still runs the trip as it was before [requestedPlan] was saved, at the stage it was saved for. */
internal fun shouldStopAfterReloadFailure(
    requestedPlan: TourPlan,
    requestedProgress: NavigationProgress,
    expectedRuntimePlan: TourPlan,
    expectedRuntimeProgress: NavigationProgress,
    latestPersisted: SavedTour?,
    runtime: NavigationRuntimeState,
    activeTourId: String?,
): Boolean {
    val persisted = latestPersisted?.progress ?: return false
    val running = runtime.progress ?: return false
    return activeTourId == requestedPlan.id &&
        latestPersisted.plan == requestedPlan &&
        requestedPlan.stageOf(persisted) == requestedPlan.stageOf(requestedProgress) &&
        runtime.plan == expectedRuntimePlan &&
        expectedRuntimePlan.stageOf(running) == expectedRuntimePlan.stageOf(expectedRuntimeProgress)
}

/** With no place left ahead there is nothing to guide to, so the trip has ended, and the change is in it. */
internal fun hasEndedAsEdited(requestedPlan: TourPlan, latestPersisted: SavedTour?): Boolean {
    val progress = latestPersisted?.progress?.takeIf { it.isOver } ?: return false
    fun placesOf(plan: TourPlan) = plan.placesInOrder(progress.completedPointIds).map(PilgrimagePoint::id)
    return placesOf(latestPersisted.plan) == placesOf(requestedPlan)
}

internal fun activeEditPlanStillPersisted(
    requestedPlan: TourPlan,
    latestPersisted: SavedTour?,
): Boolean = latestPersisted?.plan == requestedPlan
