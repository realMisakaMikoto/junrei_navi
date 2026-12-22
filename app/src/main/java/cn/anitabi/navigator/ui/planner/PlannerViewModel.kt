package cn.anitabi.navigator.ui.planner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.continueAfterVisitedStops
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.withVisitedStopsFirst
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.routing.NoRouteException
import cn.anitabi.navigator.core.routing.MixedTransitRegionException
import cn.anitabi.navigator.core.routing.REGION_DATA_ERROR_MESSAGE
import cn.anitabi.navigator.core.routing.RoadPlanRequest
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.TransitPlanRequest
import cn.anitabi.navigator.core.routing.TransitRideUnavailableException
import cn.anitabi.navigator.core.routing.TransitSegmentUnavailableException
import cn.anitabi.navigator.core.routing.formatTransitDepartureTime
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.core.routing.planForExternalMap
import cn.anitabi.navigator.core.region.JapanRegionDataException
import cn.anitabi.navigator.core.region.JourneyProviderResolutionException
import cn.anitabi.navigator.core.region.TerritoryRegionDataException
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.images.samePlanningPoints
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.data.repository.PlannerDraftProblem
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.keyFailureMessage
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.UUID
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import cn.anitabi.navigator.ui.copy.RouteMapCopy

class PlannerViewModel(
    private val planner: TourPlanner,
    private val repository: TourRepository,
    private val locationProvider: CurrentLocationProvider,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val draftRepository: PlannerDraftRepository? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(PlannerUiState())
    val state: StateFlow<PlannerUiState> = mutableState.asStateFlow()
    private var planningJob: Job? = null
    private var planningGeneration = 0L
    private var restoredTour: SavedTour? = null
    private var restoreGeneration = 0L
    private var restoringDraftId: String? = null
    private var appliedDraftRevision = -1L

    fun restoreDraft(draftId: String) {
        if (restoringDraftId == draftId) return
        if (state.value.draftId == draftId && state.value.draftRecoveryError == null &&
            appliedDraftRevision == draftRepository?.state?.value?.revision) return
        val drafts = draftRepository ?: run { showDraftProblem(PlannerDraftProblem.MISSING); return }
        cancelPlanning()
        val generation = ++restoreGeneration
        restoringDraftId = draftId
        mutableState.value = PlannerUiState(isRestoringDraft = true)
        viewModelScope.launch {
            try {
                val loaded = drafts.awaitLoaded()
                if (generation != restoreGeneration) return@launch
                val captured = loaded.draft?.takeIf { it.draftId == draftId }
                if (captured == null || captured.selectedPoints.size < 2) {
                    showDraftProblem(loaded.problem ?: PlannerDraftProblem.MISSING)
                    return@launch
                }
                val saved = captured.sourceTourId?.let { repository.get(it) }
                if (generation != restoreGeneration) return@launch
                val owned = drafts.stateForUnchangedInputs(draftId, loaded.revision)
                val draft = owned?.draft
                if (owned == null || draft == null) {
                    showDraftProblem(PlannerDraftProblem.MISSING)
                    return@launch
                }
                appliedDraftRevision = owned.revision
                if (draft.sourceTourId != null && saved == null) {
                    showDraftProblem(PlannerDraftProblem.MISSING)
                    return@launch
                }
                if (saved != null && !draft.matchesSavedInputs(saved)) {
                    showDraftProblem(PlannerDraftProblem.MISSING)
                    return@launch
                }
                restoredTour = saved
                val pointsById = draft.selectedPoints.associateBy(PilgrimagePoint::id)
                val progress = saved?.let { it.progress ?: it.storedTour.toNavigationProgress() }
                val blocked = when {
                    saved?.routingError != null -> SavedTripCopy.CANNOT_RESTORE
                    progress != null && progress.state !in setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED) ->
                        DraftCopy.HAS_PROGRESS
                    else -> null
                }
                mutableState.value = PlannerUiState(
                    draftId = draft.draftId,
                    anime = draft.displayAnime,
                    selectedPoints = draft.selectedPoints,
                    mode = draft.mode,
                    objective = draft.objective,
                    endPolicy = draft.endPolicy,
                    startPointId = draft.startPointId,
                    useCurrentLocation = draft.useCurrentLocation,
                    fixedEndPointId = draft.fixedEndPointId,
                    dwellMinutesInput = draft.dwellMinutesInput,
                    transitTimeMode = draft.transitTimeMode,
                    transitDate = LocalDate.parse(draft.transitDate),
                    transitTime = LocalTime.parse(draft.transitTime),
                    transitZoneId = draft.transitZoneId,
                    transitRoutingPreference = draft.transitRoutingPreference,
                    transitTravelModes = draft.transitTravelModes,
                    draftOrder = draft.manualOrderPointIds.map(pointsById::getValue),
                    manualOrderRequested = draft.manualOrderRequested,
                    restoredTourId = draft.sourceTourId,
                    restoredNavigationState = progress?.state,
                    errorMessage = blocked,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == restoreGeneration) showDraftProblem(PlannerDraftProblem.CORRUPT)
            } finally {
                if (generation == restoreGeneration) restoringDraftId = null
            }
        }
    }

    /**
     * Fills the planner with a saved trip and returns the draft that holds it. A draft that could
     * not be stored is still in memory and still planned; the home screen says it was not kept.
     */
    suspend fun prepareSavedDraft(saved: SavedTour): String? {
        configureSaved(saved)
        val id = state.value.draftId ?: return null
        draftRepository?.flush(id)
        return id
    }

    suspend fun flushDraft(): String? {
        val id = state.value.draftId ?: return null
        if (draftRepository?.flush(id) != true) {
            mutableState.update { it.copy(errorMessage = DraftCopy.SAVE_FAILED, externalMapPlan = null) }
            return null
        }
        return id
    }

    private fun showDraftProblem(problem: PlannerDraftProblem) {
        restoredTour = null
        val message = when (problem) {
            PlannerDraftProblem.CORRUPT -> DraftCopy.CORRUPT
            PlannerDraftProblem.UNSUPPORTED -> DraftCopy.UNSUPPORTED
            PlannerDraftProblem.WRITE_FAILED -> DraftCopy.UNREADABLE
            PlannerDraftProblem.MISSING -> DRAFT_MISSING_MESSAGE
        }
        mutableState.value = PlannerUiState(draftRecoveryError = message, errorMessage = message)
    }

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
        val stored = draftRepository?.awaitLoaded() ?: return null
        val draft = stored.draft ?: return null
        if (draft.draftId != inputs.draftId || draft.displayAnime != inputs.anime || !draft.selectedPoints.samePlanningPoints(inputs.selectedPoints)) return null
        return stored.revision.takeIf { inputs.toDraft(draft).withValidEndpointOrder() == draft }
    }

    private suspend fun linkSavedGeneration(inputs: PlannerUiState, revision: Long?, tourId: String) {
        val drafts = draftRepository ?: return
        val id = inputs.draftId ?: return
        if (revision == null || !drafts.linkGeneratedTour(id, revision, tourId)) return
        check(drafts.flush(id)) { DraftCopy.LINK_FAILED }
        appliedDraftRevision = drafts.state.value.revision
    }

    fun configure(anime: Anime, points: List<PilgrimagePoint>) {
        require(points.size >= 2)
        restoreGeneration += 1
        restoringDraftId = null
        cancelPlanning()
        restoredTour = null
        val now = ZonedDateTime.now(clock).withSecond(0).withNano(0)
        mutableState.value = PlannerUiState(
            anime = anime,
            selectedPoints = points,
            startPointId = points.first().id,
            fixedEndPointId = points.last().id,
            transitDate = now.toLocalDate(),
            transitTime = now.toLocalTime(),
            transitZoneId = clock.zone.id,
        )
        persistNewDraft(listOf(anime))
    }

    fun configureSaved(saved: SavedTour) {
        restoreGeneration += 1
        restoringDraftId = null
        cancelPlanning()
        restoredTour = saved
        val stored = saved.storedTour
        val unresolved = stored.toUnresolvedPlan(
            resolvedMapProvider = saved.plan.mapProvider,
            resolvedRegionDataVersion = saved.plan.regionDataVersion,
        )
        val anchor = unresolved.transitAnchorTime?.let {
            runCatching { OffsetDateTime.parse(it).atZoneSameInstant(clock.zone) }.getOrNull()
        } ?: ZonedDateTime.now(clock).withSecond(0).withNano(0)
        val progress = saved.progress ?: stored.toNavigationProgress()
        mutableState.value = PlannerUiState(
            anime = stored.displayAnime,
            selectedPoints = stored.selectedPoints,
            mode = stored.mode,
            objective = stored.objective,
            endPolicy = stored.endPolicy,
            startPointId = stored.startPointId,
            fixedEndPointId = stored.fixedEndPointId,
            transitTimeMode = unresolved.transitTimeMode,
            transitDate = anchor.toLocalDate(),
            transitTime = anchor.toLocalTime(),
            transitZoneId = clock.zone.id,
            transitRoutingPreference = stored.transitRoutingPreference,
            transitTravelModes = stored.transitTravelModes,
            transitProvider = saved.plan.mapProvider.takeIf { stored.mode == TravelMode.TRANSIT },
            dwellMinutesInput = stored.dwellMinutes.toString(),
            draftOrder = unresolved.orderedPoints,
            restoredTourId = stored.id,
            restoredNavigationState = progress.state,
        )
        persistNewDraft(stored.selectedAnimes)
        if (saved.routingError != null) {
            mutableState.update {
                it.copy(errorMessage = SavedTripCopy.CANNOT_RESTORE)
            }
            return
        }
        if (progress.state !in setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED)) {
            mutableState.update {
                it.copy(errorMessage = DraftCopy.HAS_PROGRESS)
            }
            return
        }
    }

    private fun refreshSaved(saved: SavedTour) {
        val stored = saved.storedTour
        val unresolved = stored.toUnresolvedPlan(
            resolvedMapProvider = saved.plan.mapProvider,
            resolvedRegionDataVersion = saved.plan.regionDataVersion,
        ).copy(externalMap = null, legs = emptyList()) // Planning anew always tries this app first.
        val progress = saved.progress ?: stored.toNavigationProgress()
        if (saved.routingError != null) {
            mutableState.update {
                it.copy(errorMessage = SavedTripCopy.CANNOT_RESTORE)
            }
            return
        }
        if (progress.state !in setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED)) {
            mutableState.update {
                it.copy(errorMessage = DraftCopy.HAS_PROGRESS)
            }
            return
        }
        mutableState.update { it.copy(isLoading = true).withoutRouteError() }
        val generation = ++planningGeneration
        planningJob = viewModelScope.launch {
            try {
                val planForRebuild = if (
                    unresolved.mode == TravelMode.TRANSIT && unresolved.transitTimeMode == TransitTimeMode.NOW
                ) {
                    unresolved.copy(
                        departureTime = formatTransitDepartureTime(currentTransitPlanningTime(clock).toOffsetDateTime()),
                    )
                } else {
                    unresolved
                }
                val refreshed = planner.rebuild(planForRebuild, unresolved.orderedPoints)
                if (generation != planningGeneration) return@launch
                val savedCurrent = if (stored.externalMap == null) {
                    repository.publishRefreshedRouteIfCurrent(expected = saved, refreshedPlan = refreshed)
                } else {
                    repository.save(refreshed, progress)
                    true
                }
                if (generation != planningGeneration) return@launch
                if (!savedCurrent) throw ConcurrentTourUpdateException()
                restoredTour = saved.copy(plan = refreshed, progress = progress, routeNeedsRefresh = false)
                mutableState.update {
                    it.copy(plan = refreshed, draftOrder = refreshed.orderedPoints, isLoading = false)
                }
            } catch (exception: Exception) {
                if (generation == planningGeneration) {
                    handleFailure(exception) { unresolved.takeUnless { progress.isOver }?.withVisitedStopsFirst(progress)?.forExternalMap() }
                }
                else if (exception is CancellationException) throw exception
            } finally {
                if (generation == planningGeneration) planningJob = null
            }
        }
    }

    fun setMode(mode: TravelMode) {
        if (state.value.isRestoringDraft) return
        mutableState.update { current ->
            if (current.isLoading) current
            else {
                val classification = if (
                    mode == TravelMode.TRANSIT &&
                    current.transitProvider == null &&
                    current.transitRegionError == null
                ) {
                    runCatching { planner.transitProvider(current.selectedPoints) }
                } else {
                    null
                }
                val transitRegionError = classification?.exceptionOrNull()?.let(::plannerFailureMessage)
                    ?: current.transitRegionError
                current.copy(
                    mode = mode,
                    transitProvider = classification?.getOrNull() ?: current.transitProvider,
                    transitRegionError = transitRegionError,
                    errorMessage = if (mode == TravelMode.TRANSIT) transitRegionError else null,
                    unavailableRouteSegment = null,
                    externalMapPlan = null,
                    plan = null,
                )
            }
        }
        persistDraftInputs()
    }

    fun setObjective(objective: RouteObjective) {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it
            else it.copy(objective = objective, plan = null, externalMapPlan = null)
        }
        persistDraftInputs()
    }

    fun setEndPolicy(policy: EndPolicy) {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it
            else it.copy(endPolicy = policy, plan = null, externalMapPlan = null)
        }
        persistDraftInputs()
    }

    fun setStartPoint(pointId: String) {
        if (state.value.isRestoringDraft) return
        mutableState.update { current ->
            if (current.isLoading) return@update current
            val fixedEnd = if (current.fixedEndPointId == pointId) {
                current.selectedPoints.lastOrNull { it.id != pointId }?.id
            } else {
                current.fixedEndPointId
            }
            current.copy(
                startPointId = pointId,
                fixedEndPointId = fixedEnd,
                useCurrentLocation = false,
                plan = null,
                externalMapPlan = null,
            )
        }
        persistDraftInputs()
    }

    fun setUseCurrentLocation() {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it
            else it.copy(
                useCurrentLocation = true,
                startPointId = null,
                plan = null,
            ).withoutRouteError()
        }
        persistDraftInputs()
    }

    fun locationPermissionDenied() {
        mutableState.update {
            it.withoutRouteError().copy(errorMessage = RouteErrorCopy.NEED_LOCATION)
        }
    }

    fun navigationPermissionDenied(message: String) {
        mutableState.update { it.withoutRouteError().copy(errorMessage = message) }
    }

    fun setFixedEndPoint(pointId: String) {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it
            else it.copy(fixedEndPointId = pointId, plan = null, externalMapPlan = null)
        }
        persistDraftInputs()
    }

    fun setTransitSchedule(mode: TransitTimeMode, date: LocalDate, time: LocalTime) {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it else it.copy(
                transitTimeMode = mode,
                transitDate = date,
                transitTime = time,
                plan = null,
            ).withoutRouteError()
        }
        persistDraftInputs()
    }

    fun setTransitRoutingPreference(preference: TransitRoutingPreference) {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it
            else it.copy(
                transitRoutingPreference = preference,
                plan = null,
            ).withoutRouteError()
        }
        persistDraftInputs()
    }

    fun toggleTransitTravelMode(mode: TransitTravelMode) {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it
            else it.copy(
                transitTravelModes = toggledTransitTravelModes(it.transitTravelModes, mode),
                plan = null,
            ).withoutRouteError()
        }
        persistDraftInputs()
    }

    fun setDwellMinutes(value: String) {
        if (state.value.isRestoringDraft) return
        mutableState.update {
            if (it.isLoading) it
            else it.copy(
                dwellMinutesInput = value.filter(Char::isDigit).take(3),
                plan = null,
                externalMapPlan = null,
            )
        }
        persistDraftInputs()
    }

    fun generate() {
        val current = state.value
        if (current.isLoading || current.isRestoringDraft) return
        restoredTour?.let {
            refreshSaved(it)
            return
        }
        val anime = current.anime
        if (anime == null || current.selectedPoints.size < 2 || current.draftRecoveryError != null) {
            mutableState.update { it.copy(errorMessage = it.draftRecoveryError ?: DRAFT_MISSING_MESSAGE) }
            return
        }
        if (current.mode == TravelMode.TRANSIT && current.transitRegionError != null) {
            mutableState.update { it.copy(errorMessage = current.transitRegionError) }
            return
        }
        mutableState.update {
            it.copy(
                isLoading = true,
                plannedTransitSegments = 0,
                totalTransitSegments = if (current.mode == TravelMode.TRANSIT) current.transitSegmentCount() else 0,
            ).withoutRouteError()
        }
        val generation = ++planningGeneration
        planningJob?.cancel()
        planningJob = viewModelScope.launch {
            var externalMapPlan: () -> TourPlan? = { null }
            try {
                val draftRevision = matchingDraftRevision(current)
                val startPoint = current.startPointId?.let { id -> current.selectedPoints.single { it.id == id } }
                val startCoordinate = if (current.useCurrentLocation) {
                    locationProvider.currentLocation()
                } else {
                    requireNotNull(startPoint).coordinate
                }
                if (current.mode == TravelMode.TRANSIT) {
                    val transitProvider = planner.routeProvider(
                        mode = current.mode,
                        start = startCoordinate,
                        points = current.selectedPoints,
                    )
                    if (generation == planningGeneration) {
                        mutableState.update { it.copy(transitProvider = transitProvider) }
                    }
                }
                val plan = if (current.mode == TravelMode.TRANSIT) {
                    val now = currentTransitPlanningTime(clock.withZone(ZoneId.of(current.transitZoneId)))
                    val anchorTime = formatTransitDepartureTime(
                        resolveTransitAnchor(
                            mode = current.transitTimeMode,
                            date = current.transitDate,
                            time = current.transitTime,
                            now = now,
                        ).toOffsetDateTime(),
                    )
                    val request = TransitPlanRequest(
                        anime = anime,
                        selectedPoints = current.selectedPoints,
                        start = startCoordinate,
                        startPointId = startPoint?.id,
                        endPolicy = current.endPolicy,
                        fixedEndPointId = current.fixedEndPointId,
                        manualOrderPointIds = current.draftOrder.map(PilgrimagePoint::id).takeIf { current.manualOrderRequested },
                        timeMode = current.transitTimeMode,
                        anchorTime = anchorTime,
                        routingPreference = current.transitRoutingPreference,
                        transitTravelModes = current.transitTravelModes,
                        dwellMinutes = current.dwellMinutesInput.toIntOrNull() ?: 15,
                    )
                    externalMapPlan = { planner.planForExternalMap(request) }
                    planner.planTransit(request) { completed, total ->
                        if (generation == planningGeneration) {
                            mutableState.update {
                                it.copy(plannedTransitSegments = completed, totalTransitSegments = total)
                            }
                        }
                    }
                } else {
                    val request = RoadPlanRequest(
                        anime = anime,
                        selectedPoints = current.selectedPoints,
                        start = startCoordinate,
                        startPointId = startPoint?.id,
                        mode = current.mode,
                        objective = current.objective,
                        endPolicy = current.endPolicy,
                        fixedEndPointId = current.fixedEndPointId,
                        manualOrderPointIds = current.draftOrder.map(PilgrimagePoint::id).takeIf { current.manualOrderRequested },
                    )
                    externalMapPlan = { planner.planForExternalMap(request) }
                    planner.planRoad(request)
                }
                if (generation != planningGeneration) return@launch
                repository.save(plan)
                if (generation != planningGeneration) return@launch
                linkSavedGeneration(current, draftRevision, plan.id)
                if (generation != planningGeneration) return@launch
                mutableState.update {
                    it.copy(
                        plan = plan,
                        draftOrder = plan.orderedPoints,
                        isLoading = false,
                        plannedTransitSegments = 0,
                        totalTransitSegments = 0,
                    )
                }
            } catch (exception: Exception) {
                if (generation == planningGeneration) {
                    handleFailure(exception, externalMapPlan)
                }
                else if (exception is CancellationException) throw exception
            } finally {
                if (generation == planningGeneration) planningJob = null
            }
        }
    }

    /** Takes the offered trip for a map app: it is saved and previewed like any other plan. */
    fun useExternalMap() {
        val current = state.value
        val plan = current.externalMapPlan ?: return
        if (current.isLoading || current.isRestoringDraft) return
        mutableState.update { it.copy(isLoading = true) }
        val generation = ++planningGeneration
        planningJob = viewModelScope.launch {
            try {
                val saved = restoredTour
                if (saved == null) {
                    val draftRevision = matchingDraftRevision(current)
                    repository.save(plan)
                    linkSavedGeneration(current, draftRevision, plan.id)
                } else {
                    repository.save(plan, plan.continueAfterVisitedStops(saved.progress ?: saved.storedTour.toNavigationProgress()))
                    restoredTour = repository.get(plan.id)
                }
                if (generation != planningGeneration) return@launch
                mutableState.update {
                    it.copy(plan = plan, draftOrder = plan.orderedPoints, orderChanged = false, isLoading = false).withoutRouteError()
                }
                // What was already visited may have moved to the front, and the draft has to say the same.
                if (saved != null) persistDraftInputs()
            } catch (exception: Exception) {
                if (generation == planningGeneration) handleFailure(exception) { plan }
                else if (exception is CancellationException) throw exception
            } finally {
                if (generation == planningGeneration) planningJob = null
            }
        }
    }

    fun cancelPlanning() {
        planningGeneration += 1
        planningJob?.cancel()
        planningJob = null
        mutableState.update {
            if (!it.isLoading) {
                it
            } else {
                it.copy(
                    isLoading = false,
                    plannedTransitSegments = 0,
                    totalTransitSegments = 0,
                )
            }
        }
    }

    fun moveDraft(fromIndex: Int, toIndex: Int) {
        if (state.value.isRestoringDraft) return
        mutableState.update { current ->
            if (current.isLoading || current.restoredTourId != null) return@update current
            val order = current.draftOrder.toMutableList()
            if (!current.canMove(fromIndex, toIndex)) return@update current
            order.add(toIndex, order.removeAt(fromIndex))
            current.copy(
                draftOrder = order,
                orderChanged = true,
                manualOrderRequested = true,
                externalMapPlan = null,
            )
        }
        persistDraftInputs()
    }

    fun applyManualOrder() {
        val current = state.value
        if (current.isLoading || current.restoredTourId != null) return
        val plan = current.plan ?: return
        mutableState.update {
            it.copy(isLoading = true).withoutRouteError()
        }
        val generation = ++planningGeneration
        planningJob?.cancel()
        planningJob = viewModelScope.launch {
            try {
                val draftRevision = matchingDraftRevision(current)
                val planForRebuild = if (
                    plan.mode == TravelMode.TRANSIT && plan.transitTimeMode == TransitTimeMode.NOW
                ) {
                    plan.copy(
                        departureTime = formatTransitDepartureTime(
                            currentTransitPlanningTime(clock).toOffsetDateTime(),
                        ),
                    )
                } else {
                    plan
                }
                val updated = planner.rebuild(planForRebuild, current.draftOrder)
                if (generation != planningGeneration) return@launch
                repository.save(updated)
                if (generation != planningGeneration) return@launch
                linkSavedGeneration(current, draftRevision, updated.id)
                if (generation == planningGeneration) {
                    mutableState.update {
                        it.copy(
                            plan = updated,
                            draftOrder = updated.orderedPoints,
                            orderChanged = false,
                            isLoading = false,
                        )
                    }
                }
            } catch (exception: Exception) {
                if (generation == planningGeneration) {
                    handleFailure(exception) { plan.copy(orderedPoints = current.draftOrder).forExternalMap() }
                }
                else if (exception is CancellationException) throw exception
            } finally {
                if (generation == planningGeneration) planningJob = null
            }
        }
    }

    fun clearPlan() {
        mutableState.update {
            if (it.isLoading) it
            else it.copy(
                plan = null,
                draftOrder = if (it.manualOrderRequested) it.draftOrder else emptyList(),
                orderChanged = false,
            ).withoutRouteError()
        }
    }

    private fun PlannerUiState.canMove(fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex !in draftOrder.indices || toIndex !in draftOrder.indices) return false
        val startLocked = draftOrder.firstOrNull()?.id == startPointId
        if (startLocked && (fromIndex == 0 || toIndex == 0)) return false
        if (endPolicy == EndPolicy.FIXED && (fromIndex == draftOrder.lastIndex || toIndex == draftOrder.lastIndex)) {
            return false
        }
        return true
    }

    private fun handleFailure(throwable: Throwable, externalMapPlan: () -> TourPlan?) {
        if (throwable is CancellationException) throw throwable
        // Only an extra way out, so a trip that cannot be offered must not hide the failure itself.
        val offer = if (isExternalMapFailure(throwable)) runCatching(externalMapPlan).getOrNull() else null
        mutableState.update {
            it.copy(
                isLoading = false,
                errorMessage = plannerFailureMessage(throwable),
                unavailableRouteSegment = unavailableRouteSegmentDetails(throwable, it),
                externalMapPlan = offer,
                plannedTransitSegments = 0,
                totalTransitSegments = 0,
            )
        }
    }

    class Factory(
        private val planner: TourPlanner,
        private val repository: TourRepository,
        private val locationProvider: CurrentLocationProvider,
        private val draftRepository: PlannerDraftRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PlannerViewModel(planner, repository, locationProvider, draftRepository = draftRepository) as T
    }
}

internal fun plannerFailureMessage(throwable: Throwable): String = when (throwable) {
    is ApiException.Unauthenticated -> RouteErrorCopy.SIGN_IN
    is ApiException.InvalidArgument -> RouteErrorCopy.BAD_REQUEST
    is ApiException.NoRoute, is ApiException.NotFound -> PlannerCopy.NO_ROUTE
    is ApiException.KeyMissing, is ApiException.KeyRejected, is ApiException.OwnServer, is ApiException.QuotaExhausted ->
        keyFailureMessage(throwable) ?: RouteErrorCopy.FAILED
    is ApiException.RateLimited -> RouteErrorCopy.RATE_LIMITED
    is ApiException.UpstreamUnavailable -> RouteErrorCopy.UPSTREAM
    is ApiException.MixedMapProviders,
    is JourneyProviderResolutionException.MixedMapProviders -> RouteErrorCopy.MIXED_MAPS
    is ApiException.MixedTransitRegions,
    is JourneyProviderResolutionException.MixedTransitRegions -> MIXED_TRANSIT_REGION_FALLBACK
    is ApiException.RegionUnresolved,
    is JourneyProviderResolutionException.RegionUnresolved -> RouteErrorCopy.REGION_UNKNOWN
    is ApiException.RegionDataOutdated -> RouteErrorCopy.REGION_OUTDATED
    is ApiException.ClientUpgradeRequired -> RouteErrorCopy.UPGRADE
    is ApiException.BackendUnavailable, is ApiException.Server ->
        RouteErrorCopy.SERVICE_DOWN
    is ApiException.InvalidResponse -> RouteErrorCopy.BAD_RESPONSE
    is ApiException.InvalidCredentials, is ApiException.Forbidden, is ApiException.Http ->
        RouteErrorCopy.FAILED
    is ApiException.Network -> RouteErrorCopy.NETWORK
    is TransitSegmentUnavailableException ->
        RouteErrorCopy.segment(throwable.segmentNumber, throwable.segmentCount)
    is TransitRideUnavailableException ->
        RouteErrorCopy.NO_TRANSIT_RIDE
    is MixedTransitRegionException -> throwable.message ?: MIXED_TRANSIT_REGION_FALLBACK
    is JapanRegionDataException, is TerritoryRegionDataException -> REGION_DATA_ERROR_MESSAGE
    is InvalidTransitScheduleException -> throwable.message ?: RouteErrorCopy.TIME_WINDOW
    is NoRouteException -> RouteErrorCopy.UNREACHABLE
    is MissingLocationPermissionException -> RouteErrorCopy.NEED_LOCATION
    is LocationUnavailableException -> RouteErrorCopy.NO_LOCATION
    else -> throwable.message ?: PlannerCopy.FAILED
}

internal fun resolveTransitAnchor(
    mode: TransitTimeMode,
    date: LocalDate,
    time: LocalTime,
    now: ZonedDateTime,
): ZonedDateTime {
    if (mode == TransitTimeMode.NOW) return now
    val selected = LocalDateTime.of(date, time).atZone(now.zone)
    if (selected.toInstant().isBefore(now.toInstant().minus(7, ChronoUnit.DAYS))) {
        throw InvalidTransitScheduleException(RouteErrorCopy.TRANSIT_PAST)
    }
    if (selected.toInstant().isAfter(now.toInstant().plus(100, ChronoUnit.DAYS))) {
        throw InvalidTransitScheduleException(RouteErrorCopy.TRANSIT_FUTURE)
    }
    return selected
}

class InvalidTransitScheduleException(message: String) : IllegalArgumentException(message)

internal fun currentTransitPlanningTime(clock: Clock): ZonedDateTime = ZonedDateTime.now(clock)

internal val allTransitTravelModes = listOf(
    TransitTravelMode.BUS,
    TransitTravelMode.SUBWAY,
    TransitTravelMode.TRAIN,
    TransitTravelMode.LIGHT_RAIL,
)

internal fun selectedTransitTravelModes(storedModes: Set<TransitTravelMode>): Set<TransitTravelMode> =
    if (storedModes.isEmpty()) allTransitTravelModes.toSet() else storedModes

internal fun toggledTransitTravelModes(
    storedModes: Set<TransitTravelMode>,
    toggledMode: TransitTravelMode,
): Set<TransitTravelMode> {
    val selected = selectedTransitTravelModes(storedModes).toMutableSet()
    if (toggledMode in selected) {
        if (selected.size == 1) return storedModes
        selected -= toggledMode
    } else {
        selected += toggledMode
    }
    return if (selected.size == allTransitTravelModes.size && selected.containsAll(allTransitTravelModes)) {
        emptySet()
    } else {
        selected
    }
}

data class PlannerUiState(
    val draftId: String? = null,
    val draftRecoveryError: String? = null,
    val isRestoringDraft: Boolean = false,
    val anime: Anime? = null,
    val selectedPoints: List<PilgrimagePoint> = emptyList(),
    val mode: TravelMode = TravelMode.WALK,
    val objective: RouteObjective = RouteObjective.FASTEST,
    val endPolicy: EndPolicy = EndPolicy.OPEN,
    val startPointId: String? = null,
    val useCurrentLocation: Boolean = false,
    val fixedEndPointId: String? = null,
    val transitTimeMode: TransitTimeMode = TransitTimeMode.NOW,
    val transitDate: LocalDate = LocalDate.of(1970, 1, 1),
    val transitTime: LocalTime = LocalTime.MIDNIGHT,
    val transitZoneId: String = "UTC",
    val transitRoutingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    val transitTravelModes: Set<TransitTravelMode> = emptySet(),
    /** Who plans transit for these points; AMap cannot plan arrive-by trips or filter vehicles. */
    val transitProvider: MapProvider? = null,
    val transitRegionError: String? = null,
    val dwellMinutesInput: String = "15",
    val plan: TourPlan? = null,
    val restoredTourId: String? = null,
    val restoredNavigationState: NavigationState? = null,
    val draftOrder: List<PilgrimagePoint> = emptyList(),
    val orderChanged: Boolean = false,
    val manualOrderRequested: Boolean = false,
    val isLoading: Boolean = false,
    val plannedTransitSegments: Int = 0,
    val totalTransitSegments: Int = 0,
    val errorMessage: String? = null,
    val unavailableRouteSegment: UnavailableRouteSegment? = null,
    /** The same trip for a map app, offered after a failure that app may get around. */
    val externalMapPlan: TourPlan? = null,
) {
    val canGenerate: Boolean
        get() = !isLoading && !isRestoringDraft && draftRecoveryError == null && anime != null && selectedPoints.size >= 2 &&
            (restoredNavigationState == null || restoredNavigationState in setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED))

    fun transitSegmentCount(): Int =
        selectedPoints.size -
            (if (startPointId != null) 1 else 0) +
            (if (endPolicy == EndPolicy.RETURN_TO_START) 1 else 0)
}

private fun PlannerUiState.withoutRouteError(): PlannerUiState =
    copy(errorMessage = null, unavailableRouteSegment = null, externalMapPlan = null)

private const val MIXED_TRANSIT_REGION_FALLBACK = RouteErrorCopy.MIXED_TRANSIT
private const val DRAFT_MISSING_MESSAGE = DraftCopy.MISSING

private fun PlannerUiState.toDraft(previous: PlannerDraft): PlannerDraft = previous.copy(
    mode = mode,
    objective = objective,
    endPolicy = endPolicy,
    startPointId = startPointId,
    useCurrentLocation = useCurrentLocation,
    fixedEndPointId = fixedEndPointId,
    manualOrderPointIds = (draftOrder.ifEmpty { selectedPoints }).map(PilgrimagePoint::id),
    manualOrderRequested = manualOrderRequested,
    dwellMinutesInput = dwellMinutesInput,
    transitTimeMode = transitTimeMode,
    transitDate = transitDate.toString(),
    transitTime = transitTime.toString(),
    transitZoneId = transitZoneId,
    transitRoutingPreference = transitRoutingPreference,
    transitTravelModes = transitTravelModes,
)

private fun PlannerDraft.matchesSavedInputs(saved: SavedTour): Boolean {
    val stored = saved.storedTour
    val anchor = saved.plan.transitAnchorTime?.takeIf { mode == TravelMode.TRANSIT }?.let {
        OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.of(transitZoneId))
    }
    // Road plans retain the model's legacy DEPART_AT default without having a transit anchor.
    val scheduleMatches = mode != TravelMode.TRANSIT || transitTimeMode == TransitTimeMode.NOW ||
        anchor != null && anchor.toLocalDate() == LocalDate.parse(transitDate) && anchor.toLocalTime() == LocalTime.parse(transitTime)
    return sourceTourId == stored.id && selectedAnimes == stored.selectedAnimes &&
        selectedPoints.samePlanningPoints(stored.selectedPoints) && manualOrderPointIds == saved.plan.orderedPoints.map(PilgrimagePoint::id) &&
        savedStart == stored.start && startPointId == stored.startPointId && mode == stored.mode &&
        objective == stored.objective && endPolicy == stored.endPolicy && fixedEndPointId == stored.fixedEndPointId &&
        dwellMinutesInput == stored.dwellMinutes.toString() && transitTimeMode == saved.plan.transitTimeMode && scheduleMatches &&
        transitRoutingPreference == stored.transitRoutingPreference && transitTravelModes == stored.transitTravelModes
}

data class UnavailableRouteSegment(
    val segmentNumber: Int,
    val segmentCount: Int,
    val origin: UnavailableRouteEndpoint,
    val destination: UnavailableRouteEndpoint,
)

data class UnavailableRouteEndpoint(
    val name: String,
    val coordinate: GeoPoint,
)

internal fun unavailableRouteSegmentDetails(
    throwable: Throwable,
    state: PlannerUiState,
): UnavailableRouteSegment? {
    val failure = throwable as? TransitSegmentUnavailableException ?: return null

    fun endpoint(coordinate: GeoPoint): UnavailableRouteEndpoint {
        val point = state.selectedPoints.firstOrNull { it.coordinate == coordinate }
        val name = point?.name ?: if (state.useCurrentLocation) RouteMapCopy.CURRENT_LOCATION else RouteErrorCopy.START
        return UnavailableRouteEndpoint(name = name, coordinate = coordinate)
    }

    return UnavailableRouteSegment(
        segmentNumber = failure.segmentNumber,
        segmentCount = failure.segmentCount,
        origin = endpoint(failure.from),
        destination = endpoint(failure.to),
    )
}
