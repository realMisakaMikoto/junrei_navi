package cn.anitabi.navigator.ui.planner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.continueAfterVisitedStops
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.withVisitedStopsFirst
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.region.localZoneOf
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.formatTransitDepartureTime
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.core.routing.planForExternalMap
import cn.anitabi.navigator.data.images.samePlanningPoints
import cn.anitabi.navigator.data.repository.PlannerDraftProblem
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.data.repository.PlannerDraftState
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class PlannerViewModel(
    private val planner: TourPlanner,
    private val repository: TourRepository,
    private val locationProvider: CurrentLocationProvider,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val draftRepository: PlannerDraftRepository? = null,
    private val classify: (GeoPoint) -> TerritoryRegion? = { null },
    private val isOffline: () -> Boolean = { false },
) : ViewModel() {
    private val mutableState = MutableStateFlow(PlannerUiState())
    val state: StateFlow<PlannerUiState> = mutableState.asStateFlow()
    private val replanner = SavedTripReplanner(planner, repository, locationProvider, clock)
    private var planningJob: Job? = null
    private var planningGeneration = 0L
    private var restoredTour: SavedTour? = null
    private var restoreGeneration = 0L
    private var restoringDraftId: String? = null
    private var appliedDraftRevision = -1L

    // region Opening the planner

    fun restoreDraft(draftId: String) {
        if (restoringDraftId == draftId) return
        val drafts = draftRepository ?: run { showDraftProblem(PlannerDraftProblem.MISSING); return }
        if (keepsShowing(drafts, draftId)) return
        cancelPlanning()
        val generation = ++restoreGeneration
        restoringDraftId = draftId
        mutableState.value = PlannerUiState(isRestoringDraft = true)
        viewModelScope.launch {
            try {
                readDraft(drafts, draftId) { generation == restoreGeneration }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == restoreGeneration) showDraftProblem(PlannerDraftProblem.CORRUPT)
            } finally {
                if (generation == restoreGeneration) restoringDraftId = null
            }
        }
    }

    /** The draft is on screen already and at most its pictures are new, so whatever runs may go on. */
    private fun keepsShowing(drafts: PlannerDraftRepository, draftId: String): Boolean {
        if (state.value.draftId != draftId || state.value.draftRecoveryError != null) return false
        val current = drafts.stateForUnchangedInputs(draftId, appliedDraftRevision) ?: return false
        appliedDraftRevision = current.revision
        val places = current.draft?.selectedPoints.orEmpty()
        val byId = places.associateBy(PilgrimagePoint::id)
        mutableState.update { shown ->
            shown.copy(selectedPoints = places, draftOrder = shown.draftOrder.map { byId[it.id] ?: it })
        }
        return true
    }

    private suspend fun readDraft(drafts: PlannerDraftRepository, draftId: String, isCurrent: () -> Boolean) {
        val loaded = drafts.awaitLoaded()
        if (!isCurrent()) return
        val captured = loaded.draft?.takeIf { it.draftId == draftId && it.selectedPoints.isNotEmpty() }
            ?: return showDraftProblem(loaded.problem ?: PlannerDraftProblem.MISSING)
        val saved = captured.sourceTourId?.let { repository.get(it) }
        if (!isCurrent()) return
        val owned = drafts.stateForUnchangedInputs(draftId, loaded.revision)
        val draft = owned?.draft
        val isTripUnchanged = draft != null && if (saved == null) draft.sourceTourId == null else draft.matchesSavedInputs(saved)
        if (draft == null || !isTripUnchanged) return showDraftProblem(PlannerDraftProblem.MISSING)
        restoredTour = saved
        appliedDraftRevision = owned.revision
        mutableState.value = draft.toUiState(saved).withTransitProvider()
    }

    private fun PlannerDraft.toUiState(saved: SavedTour?): PlannerUiState {
        val pointsById = selectedPoints.associateBy(PilgrimagePoint::id)
        val progress = saved?.currentProgress()
        return PlannerUiState(
            draftId = draftId,
            anime = displayAnime,
            selectedPoints = selectedPoints,
            mode = mode,
            objective = objective,
            endPolicy = endPolicy,
            startPointId = startPointId,
            useCurrentLocation = useCurrentLocation,
            fixedEndPointId = fixedEndPointId,
            dwellMinutesInput = dwellMinutesInput,
            transitTimeMode = transitTimeMode,
            transitDate = LocalDate.parse(transitDate),
            transitTime = LocalTime.parse(transitTime),
            transitZoneId = transitZoneId,
            transitRoutingPreference = transitRoutingPreference,
            transitTravelModes = transitTravelModes,
            draftOrder = manualOrderPointIds.map(pointsById::getValue),
            manualOrderRequested = manualOrderRequested,
            restoredTourId = sourceTourId,
            restoredNavigationState = progress?.state,
            completedPointIds = progress?.completedPointIds.orEmpty(),
            errorMessage = saved?.replanObstacle(),
        )
    }

    private fun showDraftProblem(problem: PlannerDraftProblem) {
        restoredTour = null
        val message = when (problem) {
            PlannerDraftProblem.CORRUPT -> DraftCopy.CORRUPT
            PlannerDraftProblem.UNSUPPORTED -> DraftCopy.UNSUPPORTED
            PlannerDraftProblem.WRITE_FAILED -> DraftCopy.UNREADABLE
            PlannerDraftProblem.MISSING -> DraftCopy.MISSING
        }
        mutableState.value = PlannerUiState(draftRecoveryError = message, errorMessage = message)
    }

    fun configure(anime: Anime, points: List<PilgrimagePoint>) {
        require(points.isNotEmpty())
        val zone = zoneOf(points)
        val now = ZonedDateTime.now(clock.withZone(zone)).withSecond(0).withNano(0)
        startOver(
            PlannerUiState(
                anime = anime,
                selectedPoints = points,
                startPointId = points.first().id,
                fixedEndPointId = points.last().id,
                transitDate = now.toLocalDate(),
                transitTime = now.toLocalTime(),
                transitZoneId = zone.id,
            ),
            selectedAnimes = listOf(anime),
        )
    }

    /** Fills the planner with a saved trip whose places and settings stay as they are. Asks no service. */
    fun configureSaved(saved: SavedTour) {
        val progress = saved.currentProgress()
        val filled = saved.toUiState(zoneOf(saved.storedTour.selectedPoints), clock).copy(
            restoredTourId = saved.storedTour.id,
            restoredNavigationState = progress.state,
            completedPointIds = progress.completedPointIds,
            errorMessage = saved.replanObstacle(),
        )
        startOver(filled, saved.storedTour.selectedAnimes, saved)
    }

    /**
     * Fills the planner with a saved trip and returns the draft that holds it. A draft that could
     * not be stored is still in memory and still planned; the home screen says it was not kept.
     */
    suspend fun prepareSavedDraft(saved: SavedTour): String? {
        configureSaved(saved)
        return keepDraft()
    }

    /** As [prepareSavedDraft], and asks for the route as soon as the planner is on screen. */
    suspend fun prepareReplan(saved: SavedTour): String? {
        configureSaved(saved)
        mutableState.update { it.copy(isReplanRequested = saved.replanObstacle() == null) }
        return keepDraft()
    }

    /** The places, order and settings of a finished trip for a new one; the old one stays a record. */
    suspend fun prepareAgain(saved: SavedTour): String? {
        val filled = saved.toUiStateAgain(zoneOf(saved.storedTour.selectedPoints), clock)
        startOver(filled, saved.storedTour.selectedAnimes)
        return keepDraft()
    }

    private suspend fun keepDraft(): String? {
        val id = state.value.draftId ?: return null
        draftRepository?.flush(id)
        return id
    }

    suspend fun flushDraft(): String? {
        val id = state.value.draftId ?: return null
        if (draftRepository?.flush(id) == true) return id
        mutableState.update { it.withError(DraftCopy.SAVE_FAILED, PlannerProblem.SAVE) }
        return null
    }

    private fun startOver(filled: PlannerUiState, selectedAnimes: List<Anime>, saved: SavedTour? = null) {
        restoreGeneration += 1
        restoringDraftId = null
        cancelPlanning()
        restoredTour = saved
        mutableState.value = filled.withTransitProvider()
        persistNewDraft(selectedAnimes)
    }

    /** The clock the places keep, so that a chosen time is the time there. */
    private fun zoneOf(points: List<PilgrimagePoint>): ZoneId =
        localZoneOf(points.map(PilgrimagePoint::coordinate), classify) ?: clock.zone

    // endregion
    // region The draft

    private fun persistNewDraft(selectedAnimes: List<Anime>) {
        val drafts = draftRepository ?: return
        val current = state.value
        val anime = current.anime ?: return
        val draft = current.toDraft(
            PlannerDraft(
                draftId = UUID.randomUUID().toString(),
                selectedAnimes = selectedAnimes,
                displayAnime = anime,
                selectedPoints = current.selectedPoints,
                transitDate = current.transitDate.toString(),
                transitTime = current.transitTime.toString(),
                transitZoneId = current.transitZoneId,
                sourceTourId = current.restoredTourId,
                savedStart = restoredTour?.storedTour?.start,
            ),
        )
        drafts.replace(draft)
        appliedDraftRevision = drafts.state.value.revision
        mutableState.update { it.copy(draftId = draft.draftId) }
    }

    private fun persistDraftInputs() {
        restoreGeneration += 1
        val id = state.value.draftId ?: return
        draftRepository?.update(id) { state.value.toDraft(it).withValidEndpointOrder() }
        draftRepository?.state?.value?.draft?.takeIf { it.draftId == id }?.let { draft ->
            if (state.value.manualOrderRequested) {
                val points = state.value.selectedPoints.associateBy(PilgrimagePoint::id)
                mutableState.update { it.copy(draftOrder = draft.manualOrderPointIds.map(points::getValue)) }
            }
        }
        appliedDraftRevision = draftRepository?.state?.value?.revision ?: -1
    }

    private suspend fun matchingDraftRevision(inputs: PlannerUiState): Long? {
        val stored: PlannerDraftState = draftRepository?.awaitLoaded() ?: return null
        val draft = stored.draft ?: return null
        if (draft.draftId != inputs.draftId || draft.displayAnime != inputs.anime || !draft.selectedPoints.samePlanningPoints(inputs.selectedPoints)) return null
        return stored.revision.takeIf { inputs.toDraft(draft).withValidEndpointOrder() == draft }
    }

    private suspend fun linkSavedGeneration(inputs: PlannerUiState, revision: Long?, tourId: String) {
        val drafts = draftRepository ?: return
        val id = inputs.draftId ?: return
        if (revision == null || !drafts.linkGeneratedTour(id, revision, tourId)) return
        if (!drafts.flush(id)) throw PlannerStorageException(IllegalStateException("The draft could not be linked to its trip"))
        appliedDraftRevision = drafts.state.value.revision
    }

    // endregion
    // region Settings

    /** One change to the settings. A route or a failure found for the old ones goes with it. */
    private fun edit(change: PlannerUiState.() -> PlannerUiState) {
        if (state.value.isRestoringDraft) return
        mutableState.update { it.withInputs(change) }
        persistDraftInputs()
    }

    fun setMode(mode: TravelMode) {
        if (state.value.isRestoringDraft) return
        mutableState.update { current ->
            current.withInputs { copy(mode = mode) }.takeUnless { current.isLoading }?.withTransitProvider()?.let {
                val regionError = it.transitRegionError
                if (mode == TravelMode.TRANSIT && regionError != null) it.withError(regionError) else it
            } ?: current
        }
        persistDraftInputs()
    }

    fun setObjective(objective: RouteObjective) = edit { copy(objective = objective) }

    fun setEndPolicy(policy: EndPolicy) = edit { copy(endPolicy = policy) }

    fun setStartPoint(pointId: String) = edit {
        val order = draftOrder.ifEmpty { selectedPoints }
        val fixedEnd = if (fixedEndPointId == pointId) order.lastOrNull { it.id != pointId }?.id else fixedEndPointId
        copy(startPointId = pointId, fixedEndPointId = fixedEnd, useCurrentLocation = false)
    }

    fun setUseCurrentLocation() = edit { copy(useCurrentLocation = true, startPointId = null) }

    /** One edit: ending somewhere, but not yet where, would move the place that happened to be the end before. */
    fun setFixedEndPoint(pointId: String) = edit { copy(endPolicy = EndPolicy.FIXED, fixedEndPointId = pointId) }

    /** Lets the app put the places in order again after the user had done so. */
    fun setAutomaticOrder() = edit { copy(manualOrderRequested = false, draftOrder = emptyList(), orderChanged = false) }

    fun setTransitSchedule(mode: TransitTimeMode, date: LocalDate, time: LocalTime) =
        edit { copy(transitTimeMode = mode, transitDate = date, transitTime = time) }

    fun setTransitRoutingPreference(preference: TransitRoutingPreference) =
        edit { copy(transitRoutingPreference = preference) }

    fun toggleTransitTravelMode(mode: TransitTravelMode) =
        edit { copy(transitTravelModes = toggledTransitTravelModes(transitTravelModes, mode)) }

    fun setDwellMinutes(value: String) = edit { copy(dwellMinutesInput = value.filter(Char::isDigit).take(3)) }

    /** Who plans transit here decides which of its settings exist, so it is known before they are shown. */
    private fun PlannerUiState.withTransitProvider(): PlannerUiState {
        if (mode != TravelMode.TRANSIT || transitProvider != null || transitRegionError != null || selectedPoints.isEmpty()) return this
        val answer = runCatching { planner.transitProvider(selectedPoints) }
        return copy(transitProvider = answer.getOrNull(), transitRegionError = answer.exceptionOrNull()?.let(::plannerFailureMessage))
    }

    // endregion
    // region Permissions

    fun locationPermissionDenied() {
        mutableState.update {
            it.copy(isReplanRequested = false).withError(RouteErrorCopy.NEED_LOCATION, PlannerProblem.START_LOCATION)
        }
    }

    fun navigationPermissionDenied(message: String) {
        mutableState.update { it.withError(message, PlannerProblem.NAVIGATION) }
    }

    /** The user came back from the system settings with what the message asked for. */
    fun problemSolved(problem: PlannerProblem) {
        mutableState.update { if (it.errorMessage != null && it.problem == problem) it.withoutRouteError() else it }
    }

    /** The settings page that was to help does not open on this phone; the card says so and stays. */
    fun systemSettingsUnavailable() {
        mutableState.update { it.withError(SettingsCopy.OPEN_FAILED, it.problem) }
    }

    // endregion
    // region Planning

    fun generate() {
        val current = state.value
        if (current.isLoading || current.isRestoringDraft) return
        restoredTour?.let { return replan(it) }
        val anime = current.anime
        val obstacle = when {
            current.draftRecoveryError != null -> current.draftRecoveryError
            anime == null || current.selectedPoints.isEmpty() -> DraftCopy.MISSING
            current.mode == TravelMode.TRANSIT -> current.transitRegionError
            else -> null
        }
        if (anime == null || obstacle != null) {
            mutableState.update { it.withError(obstacle ?: DraftCopy.MISSING) }
            return
        }
        var externalMapPlan: () -> TourPlan? = { null }
        launchPlanning({ externalMapPlan() }) { isCurrent ->
            val draftRevision = matchingDraftRevision(current)
            val start = current.startPoint?.coordinate ?: locationProvider.currentLocation()
            val plan = if (current.mode == TravelMode.TRANSIT) {
                val provider = planner.routeProvider(current.mode, start, current.selectedPoints)
                if (isCurrent()) mutableState.update { it.copy(transitProvider = provider) }
                val request = current.transitRequest(anime, start, clock)
                externalMapPlan = { planner.planForExternalMap(request) }
                planner.planTransit(request) { completed, total ->
                    if (isCurrent()) mutableState.update { it.copy(plannedTransitSegments = completed, totalTransitSegments = total) }
                }
            } else {
                val request = current.roadRequest(anime, start)
                externalMapPlan = { planner.planForExternalMap(request) }
                planner.planRoad(request)
            }
            if (!isCurrent()) return@launchPlanning
            val kept = store { repository.saveGenerated(plan) }
            if (!isCurrent()) return@launchPlanning
            linkSavedGeneration(current, draftRevision, kept.id)
            if (isCurrent()) mutableState.update { it.withPlan(kept) }
        }
    }

    private fun replan(saved: SavedTour) {
        val obstacle = saved.replanObstacle()
        if (obstacle != null) {
            mutableState.update { it.copy(isReplanRequested = false).withError(obstacle) }
            return
        }
        val progress = saved.currentProgress()
        val offer = { saved.withoutRoute().takeUnless { progress.isOver }?.withVisitedStopsFirst(progress)?.forExternalMap() }
        launchPlanning(offer) { isCurrent ->
            val replanned = replanner.replan(saved)
            if (isCurrent()) showSavedRoute(replanned)
        }
    }

    /** Shows the new route of a saved trip and lets the draft say the same as the record. */
    private fun showSavedRoute(replanned: ReplannedTrip) {
        val saved = replanned.saved
        val progress = saved.currentProgress()
        restoredTour = saved
        mutableState.update {
            it.withPlan(replanned.plan, replanned.notices).copy(
                draftOrder = saved.storedTour.toUnresolvedPlan().orderedPoints,
                completedPointIds = progress.completedPointIds,
                restoredNavigationState = progress.state,
                transitTimeMode = replanned.plan.transitTimeMode,
            )
        }
        val id = state.value.draftId ?: return
        val drafts = draftRepository ?: return
        restoreGeneration += 1
        drafts.update(id) { it.following(saved.storedTour) }
        // The places on the home screen are those of this trip now, and are done with once it is walked.
        if (!progress.isOver) drafts.linkGeneratedTour(id, drafts.state.value.revision, saved.storedTour.id)
        appliedDraftRevision = drafts.state.value.revision
    }

    /** Takes the offered trip for a map app: it is saved and previewed like any other plan. */
    fun useExternalMap() {
        val current = state.value
        val plan = current.externalMapPlan ?: return
        if (current.isLoading || current.isRestoringDraft) return
        launchPlanning({ plan }) { isCurrent ->
            val saved = restoredTour
            if (saved == null) {
                val draftRevision = matchingDraftRevision(current)
                val kept = store { repository.saveGenerated(plan) }
                linkSavedGeneration(current, draftRevision, kept.id)
                if (isCurrent()) mutableState.update { it.withPlan(kept) }
            } else {
                store { repository.save(plan, plan.continueAfterVisitedStops(saved.currentProgress())) }
                val kept = requireNotNull(repository.get(plan.id))
                if (isCurrent()) showSavedRoute(ReplannedTrip(kept, plan, notices = emptyList()))
            }
        }
    }

    fun cancelPlanning() {
        planningGeneration += 1
        planningJob?.cancel()
        planningJob = null
        mutableState.update { it.copy(isReplanRequested = false).notLoading() }
    }

    fun moveDraft(fromIndex: Int, toIndex: Int) {
        if (state.value.isRestoringDraft) return
        mutableState.update { current ->
            if (current.isLoading || current.isSavedTrip || !current.canMove(fromIndex, toIndex)) return@update current
            val order = current.draftOrder.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
            current.copy(draftOrder = order.toList(), orderChanged = true, manualOrderRequested = true).withoutRouteError()
        }
        persistDraftInputs()
    }

    fun applyManualOrder() {
        val current = state.value
        if (current.isLoading || current.isSavedTrip) return
        val plan = current.plan?.copy(isOrderByHand = true) ?: return
        launchPlanning({ plan.copy(orderedPoints = current.draftOrder).forExternalMap() }) { isCurrent ->
            val draftRevision = matchingDraftRevision(current)
            val updated = planner.rebuild(plan.leavingNow(clock), current.draftOrder)
            if (!isCurrent()) return@launchPlanning
            store { repository.save(updated) }
            if (!isCurrent()) return@launchPlanning
            linkSavedGeneration(current, draftRevision, updated.id)
            if (isCurrent()) mutableState.update { it.withPlan(updated) }
        }
    }

    fun clearPlan() {
        mutableState.update {
            if (it.isLoading) it
            else it.copy(
                plan = null,
                draftOrder = if (it.manualOrderRequested) it.draftOrder else emptyList(),
                orderChanged = false,
                notices = emptyList(),
            ).withoutRouteError()
        }
    }

    /**
     * Runs one planning request. Another request, an edit or closing the page outdates it: [block]
     * asks its argument before it stores or shows anything.
     */
    private fun launchPlanning(externalMapPlan: () -> TourPlan?, block: suspend (isCurrent: () -> Boolean) -> Unit) {
        planningJob?.cancel()
        val generation = ++planningGeneration
        mutableState.update {
            it.copy(
                isLoading = true,
                isReplanRequested = false,
                plannedTransitSegments = 0,
                totalTransitSegments = if (it.mode == TravelMode.TRANSIT && !it.isSavedTrip) it.transitSegmentCount() else 0,
            ).withoutRouteError()
        }
        planningJob = viewModelScope.launch {
            try {
                block { generation == planningGeneration }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                if (generation == planningGeneration) showFailure(exception, externalMapPlan)
            } finally {
                if (generation == planningGeneration) planningJob = null
            }
        }
    }

    private fun showFailure(failure: Exception, externalMapPlan: () -> TourPlan?) {
        // Only an extra way out, so a trip that cannot be offered must not hide the failure itself.
        val offer = if (isExternalMapFailure(failure)) runCatching(externalMapPlan).getOrNull() else null
        mutableState.update {
            it.notLoading().withError(plannerFailureMessage(failure, isOffline()), plannerProblem(failure)).copy(
                unavailableRouteSegment = unavailableRouteSegmentDetails(failure, it),
                externalMapPlan = offer,
            )
        }
    }

    /** Tells a full or broken storage from a route that could not be found. */
    private suspend fun <T> store(write: suspend () -> T): T {
        try {
            return write()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            throw PlannerStorageException(failure)
        }
    }

    // endregion

    class Factory(
        private val planner: TourPlanner,
        private val repository: TourRepository,
        private val locationProvider: CurrentLocationProvider,
        private val draftRepository: PlannerDraftRepository,
        private val classify: (GeoPoint) -> TerritoryRegion?,
        private val isOffline: () -> Boolean,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = PlannerViewModel(
            planner, repository, locationProvider,
            draftRepository = draftRepository, classify = classify, isOffline = isOffline,
        ) as T
    }
}

/** A route that leaves now is planned for the moment it is asked for, not for when it first was. */
private fun TourPlan.leavingNow(clock: Clock): TourPlan =
    if (mode != TravelMode.TRANSIT || transitTimeMode != TransitTimeMode.NOW) this
    else copy(departureTime = formatTransitDepartureTime(currentTransitPlanningTime(clock).toOffsetDateTime()))
