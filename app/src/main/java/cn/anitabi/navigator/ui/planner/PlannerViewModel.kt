package cn.anitabi.navigator.ui.planner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.continueAfterVisitedStops
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.core.routing.planForExternalMap
import cn.anitabi.navigator.data.images.samePlanningPoints
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.data.repository.PlannerDraftProblem
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.data.repository.samePlanningInputs
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.navigation.showPlannedAnew
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private val planningClock = PlanningClock(clock, classify)
    private val replanner = SavedTripReplanner(planner, repository, locationProvider, planningClock)
    private var planningJob: Job? = null
    private var planningGeneration = 0L
    private var restoredTour: SavedTour? = null
    private var restoreGeneration = 0L
    private var restoringDraftId: String? = null
    private var appliedDraftRevision = -1L

    init {
        draftRepository?.let { drafts ->
            viewModelScope.launch { drafts.state.collect { state.value.draftId?.let { id -> keepsShowing(drafts, id) } } }
        }
    }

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

    /** The draft is on screen already and at most its names and pictures are new, so whatever runs may go on. */
    private fun keepsShowing(drafts: PlannerDraftRepository, draftId: String): Boolean {
        if (state.value.draftId != draftId || state.value.draftRecoveryError != null) return false
        val current = drafts.stateForUnchangedInputs(draftId, appliedDraftRevision) ?: return false
        appliedDraftRevision = current.revision
        mutableState.update { it.withLooksOf(current.draft?.selectedPoints.orEmpty()) }
        return true
    }

    private suspend fun readDraft(drafts: PlannerDraftRepository, draftId: String, isCurrent: () -> Boolean) {
        val loaded = drafts.awaitLoaded()
        if (!isCurrent()) return
        val captured = loaded.draft?.takeIf { it.draftId == draftId && it.selectedPoints.isNotEmpty() }
            ?: return showDraftProblem(loaded.problem ?: PlannerDraftProblem.MISSING)
        val saved = captured.sourceTourId?.let { repository.get(it) }
        if (!isCurrent()) return
        val draft = drafts.stateForUnchangedInputs(draftId, loaded.revision)?.draft?.openedFrom(saved)
            ?: return showDraftProblem(PlannerDraftProblem.MISSING)
        restoredTour = saved
        if (saved != null) drafts.update(draftId) { it.following(saved.storedTour) }
        appliedDraftRevision = drafts.state.value.revision
        mutableState.value = draft.toUiState(saved).withTransitProvider()
        if (saved != null) linkDraftTo(saved)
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
        val zone = planningClock.zoneOf(points)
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
            works = listOf(anime),
        )
    }

    /** Fills the planner with a saved trip whose places and settings stay as they are. Asks no service. */
    fun configureSaved(saved: SavedTour) {
        val filled = saved.toUiState(planningClock.zoneOf(saved.storedTour.selectedPoints), clock)
            .copy(restoredTourId = saved.storedTour.id, errorMessage = saved.replanObstacle())
        startOver(filled.withProgressOf(saved), saved.storedTour.selectedAnimes, saved)
        linkDraftTo(saved)
    }

    /**
     * Fills the planner with a saved trip, to be planned as soon as it is on screen, and returns the draft that
     * holds it. One that could not be stored is in memory all the same; the home screen says it was not kept.
     */
    suspend fun prepareReplan(saved: SavedTour): String? {
        draftRepository?.awaitLoaded() // Before that a draft cannot name its trip.
        configureSaved(saved)
        mutableState.update { it.copy(isReplanRequested = saved.replanObstacle() == null) }
        return keepDraft()
    }

    /** The places, order and settings of a finished trip for a new one; the old one stays a record. */
    suspend fun prepareAgain(saved: SavedTour): String? {
        val filled = saved.toUiStateAgain(planningClock.zoneOf(saved.storedTour.selectedPoints), clock)
        startOver(filled, saved.storedTour.selectedAnimes)
        return keepDraft()
    }

    /** Writes the draft. Null when another one took its place meanwhile: opened, it would be missing. */
    private suspend fun keepDraft(): String? {
        val id = state.value.draftId ?: return null
        draftRepository?.flush(id)
        return id.takeIf { state.value.draftId == it }
    }

    /** The draft comes first: a trip that gives none leaves the planner with what it had. */
    private fun startOver(filled: PlannerUiState, works: List<Anime>, saved: SavedTour? = null) {
        val next = filled.withTransitProvider()
        val draftId = draftRepository?.replace(next.newDraft(works, saved))
        restoreGeneration += 1
        restoringDraftId = null
        cancelPlanning()
        restoredTour = saved
        appliedDraftRevision = draftRepository?.state?.value?.revision ?: -1
        mutableState.value = next.copy(draftId = draftId)
    }

    // endregion
    // region The draft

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
        val stored = draftRepository?.awaitLoaded() ?: return null
        val draft = stored.draft ?: return null
        val isOnScreen = draft.draftId == inputs.draftId && draft.displayAnime == inputs.anime &&
            draft.selectedPoints.samePlanningPoints(inputs.selectedPoints)
        return stored.revision.takeIf { isOnScreen && inputs.toDraft(draft).withValidEndpointOrder().samePlanningInputs(draft) }
    }

    /**
     * Lets the draft name the trip made from it. The trip is stored by now, so a draft that can not
     * be written does not take the route away: the link is in memory, and the home screen tells it.
     */
    private suspend fun linkSavedGeneration(inputs: PlannerUiState, revision: Long?, tourId: String) {
        val drafts = draftRepository ?: return
        val id = inputs.draftId ?: return
        if (revision == null || !drafts.linkGeneratedTour(id, revision, tourId)) return
        appliedDraftRevision = drafts.state.value.revision
        drafts.flush(id)
    }

    /** The places of an opened trip are done with once it is walked, also on its old route. A finished one was walked before. */
    private fun linkDraftTo(saved: SavedTour) {
        if (!saved.currentProgress().isOver) linkDraftTo(saved.storedTour.id)
    }

    /** The places on the home screen are those of the trip on screen, and are done with once it is walked. */
    private fun linkDraftTo(tourId: String) {
        val id = state.value.draftId ?: return
        val drafts = draftRepository ?: return
        if (drafts.linkGeneratedTour(id, drafts.state.value.revision, tourId)) appliedDraftRevision = drafts.state.value.revision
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
        copy(startPointId = pointId, fixedEndPointId = fixedEnd, useCurrentLocation = false, manualOrigin = null)
    }

    fun setUseCurrentLocation() = edit { copy(useCurrentLocation = true, startPointId = null, manualOrigin = null) }

    fun setManualOrigin(place: PilgrimagePoint) = edit {
        if (isSavedTrip) this else copy(manualOrigin = place, useCurrentLocation = false, startPointId = null)
    }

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
            val start = current.manualOrigin?.coordinate ?: current.startPoint?.coordinate ?: locationProvider.currentLocation()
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
            keepNewTrip(plan, current, draftRevision, isCurrent)
        }
    }

    /**
     * Stores a trip planned from [inputs], lets their draft name it, and shows it. Taken back while it is
     * written it stays stored, so the rest is done all the same.
     */
    private suspend fun keepNewTrip(plan: TourPlan, inputs: PlannerUiState, draftRevision: Long?, isCurrent: () -> Boolean) {
        if (!isCurrent()) return
        withContext(NonCancellable) {
            val kept = storing { repository.saveGenerated(plan.withLooksOf(state.value.selectedPoints)) }
            showPlannedAnew(kept)
            // The route still on screen then is not the one the trip would be started with.
            if (!isCurrent()) mutableState.update { if (it.plan?.id == kept.id) it.withoutPlan() else it }
            linkSavedGeneration(inputs, draftRevision, kept.id)
            if (isCurrent()) mutableState.update { it.withPlan(kept).withLooksOf(it.selectedPoints) }
        }
    }

    private fun replan(held: SavedTour) {
        val obstacle = held.replanObstacle()
        if (obstacle != null) {
            mutableState.update { it.copy(isReplanRequested = false).withError(obstacle) }
            return
        }
        launchPlanning({ restoredTour?.forMapApp() }) { isCurrent ->
            // The trip held here may be old: a new route that is stopped just as it is stored stays stored.
            val saved = repository.get(held.storedTour.id)?.takeIf { it.replanObstacle() == null } ?: throw ConcurrentTourUpdateException()
            if (!isCurrent()) return@launchPlanning
            if (saved != held) follow(saved)
            val replanned = replanner.replan(saved, looks = { state.value.selectedPoints })
            if (isCurrent()) showSavedRoute(replanned)
        }
    }

    /** Shows the new route of a saved trip. The card lists every place, also those the route leaves behind. */
    private fun showSavedRoute(replanned: ReplannedTrip) {
        follow(replanned.saved)
        mutableState.update {
            it.withPlan(replanned.plan, replanned.notices).copy(draftOrder = it.draftOrder).withLooksOf(it.selectedPoints)
        }
    }

    /** Lets the planner and its draft say the same as the record of the trip. */
    private fun follow(saved: SavedTour) {
        val trip = saved.storedTour.toUnresolvedPlan().withLooksOf(state.value.selectedPoints)
        restoredTour = saved
        mutableState.update {
            it.copy(draftOrder = trip.orderedPoints, transitTimeMode = trip.chosenTimeMode()).withProgressOf(saved)
        }
        val id = state.value.draftId ?: return
        val drafts = draftRepository ?: return
        restoreGeneration += 1
        drafts.update(id) { it.following(saved.storedTour) }
        appliedDraftRevision = drafts.state.value.revision
        linkDraftTo(saved)
    }

    /** Takes the offered trip for a map app: it is saved and previewed like any other plan. */
    fun useExternalMap() {
        val current = state.value
        val plan = current.externalMapPlan ?: return
        if (current.isLoading || current.isRestoringDraft) return
        launchPlanning({ plan }) { isCurrent ->
            val saved = restoredTour ?: return@launchPlanning keepNewTrip(plan, current, matchingDraftRevision(current), isCurrent)
            val named = plan.withLooksOf(state.value.selectedPoints)
            val progress = named.continueAfterVisitedStops(saved.progressForMapApp())
            if (!storing { repository.saveReplannedIfCurrent(saved, named, progress) }) throw ConcurrentTourUpdateException()
            showPlannedAnew(named, progress)
            val kept = requireNotNull(repository.get(named.id))
            if (isCurrent()) showSavedRoute(ReplannedTrip(kept, named, notices = emptyList()))
        }
    }

    fun cancelPlanning() {
        planningGeneration += 1
        planningJob?.cancel()
        planningJob = null
        mutableState.update { it.copy(isReplanRequested = false).notLoading() }
    }

    fun moveDraft(fromIndex: Int, toIndex: Int) {
        if (state.value.isRestoringDraft || state.value.isSavedTrip) return
        mutableState.update { it.withPlaceMoved(fromIndex, toIndex) }
        persistDraftInputs()
        state.value.takeUnless { it.orderChanged }?.plan?.let { linkDraftTo(it.id) }
    }

    /** Plans the route anew in the order made by hand. A trip from here begins where the user is by now. */
    fun applyManualOrder() {
        val current = state.value
        if (current.isLoading || current.isSavedTrip) return
        var plan = current.plan?.copy(orderedPoints = current.draftOrder, isOrderByHand = true) ?: return
        launchPlanning({ plan.forExternalMap() }) { isCurrent ->
            val draftRevision = matchingDraftRevision(current)
            if (current.startsHere) plan = plan.copy(initialStart = locationProvider.currentLocation())
            keepNewTrip(planner.rebuild(planningClock.leavingNow(plan), plan.orderedPoints), current, draftRevision, isCurrent)
        }
    }

    /**
     * Once its trip was started or deleted a kept preview is over: opened anew, the planner is for another trip.
     * One that was ended before its first place is still ahead, along the way it has by now, or along the one
     * shown when the storage has kept none.
     */
    suspend fun dropPreviewOfStartedTrip() {
        val shown = state.value.plan ?: return
        val ahead = try {
            repository.get(shown.id)?.takeIf { repository.isUnstarted(shown.id) && it.plan.visitsLike(shown) }
                ?.let { if (it.routeNeedsRefresh) shown else it.plan }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null // The settings hold whatever became of the trip.
        }
        if (ahead == null) return clearPlan()
        mutableState.update { if (it.plan === shown) it.copy(plan = ahead.withLooksOf(it.selectedPoints)) else it }
    }

    fun clearPlan() = mutableState.update { if (it.isLoading) it else it.withoutPlan() }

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
                if (generation == planningGeneration) {
                    planningJob = null
                    mutableState.update { if (it.isLoading) it.notLoading() else it }
                }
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
