package cn.anitabi.navigator.navigation

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.continueAfterVisitedStops
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.withVisitedStopsFirst
import cn.anitabi.navigator.core.region.JapanRegionDataException
import cn.anitabi.navigator.core.region.TerritoryRegionDataException
import cn.anitabi.navigator.core.routing.ActiveTourEditException
import cn.anitabi.navigator.core.routing.MixedTransitRegionException
import cn.anitabi.navigator.core.routing.REGION_DATA_ERROR_MESSAGE
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.editActiveTourFuture
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.StoredRoutingError
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

class NavigationViewModel(
    application: Application,
    private val repository: TourRepository,
    private val planner: TourPlanner,
) : AndroidViewModel(application) {
    val state: StateFlow<NavigationRuntimeState> = NavigationRuntime.state
    private val mutableEditState = MutableStateFlow(ActiveTourEditUiState())
    val editState: StateFlow<ActiveTourEditUiState> = mutableEditState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val context = getApplication<Application>()
                val storedActiveTourId = ActiveNavigationStore.get(context)
                NavigationRuntime.state.value.takeIf { it.isRunning }?.let { running ->
                    running.plan?.id?.let { ActiveNavigationStore.set(context, it) }
                    return@launch
                }
                val saved = loadNavigationRecoveryCandidate(storedActiveTourId, repository)
                if (saved == null) {
                    if (storedActiveTourId != null) {
                        ActiveNavigationStore.replaceIfCurrent(context, storedActiveTourId, null)
                    }
                    return@launch
                }
                saved.routingError?.let { routingError ->
                    NavigationRuntime.update { current ->
                        navigationRuntimeAfterColdRecovery(
                            current = current,
                            recovered = NavigationRuntimeState(
                                plan = saved.plan,
                                progress = saved.progress,
                                instruction = "地区地图提供方尚未安全解析",
                                isRunning = false,
                                errorMessage = storedRoutingErrorMessage(routingError),
                            ),
                        )
                    }
                    return@launch
                }
                val progress = saved.progress ?: run {
                    ActiveNavigationStore.clear(context, saved.plan.id)
                    return@launch
                }
                if (progress.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED)) {
                    ActiveNavigationStore.clear(context, saved.plan.id)
                    return@launch
                }
                if (!ActiveNavigationStore.replaceIfCurrent(context, storedActiveTourId, saved.plan.id)) {
                    return@launch
                }
                if (NavigationRuntime.state.value.isRunning) return@launch
                if (saved.plan.externalMap != null && progress.isPaused) {
                    NavigationRuntime.update { navigationRuntimeAfterColdRecovery(it, waitingState(saved.plan, progress)) }
                    return@launch
                }
                if (progress.state !in setOf(
                        NavigationState.PLANNED,
                        NavigationState.COMPLETED,
                        NavigationState.ENDED,
                    ) &&
                    !NavigationRuntime.state.value.isRunning &&
                    AndroidLocationProvider.hasLocationPermission(getApplication())
                ) {
                    if (saved.plan.externalMap == null) {
                        start(saved.plan)
                    } else {
                        launchExternalTrip(saved.plan, ExternalNavigationService.ACTION_START)
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                val message = if (
                    exception is JapanRegionDataException || exception is TerritoryRegionDataException
                ) {
                    REGION_DATA_ERROR_MESSAGE
                } else {
                    exception.message ?: "无法恢复导航行程，请稍后重试"
                }
                NavigationRuntime.update { it.copy(isRunning = false, errorMessage = message) }
            }
        }
    }

    /** Starts a new trip. One for a map app goes straight to its first leg there. */
    fun start(plan: TourPlan) {
        stopOtherService(plan)
        if (plan.externalMap != null) {
            openHandoff(HandoffMode.OPEN, plan.id, legIndex = null)
            return
        }
        val intent = Intent(getApplication(), NavigationService::class.java)
            .setAction(NavigationService.ACTION_START)
            .putExtra(NavigationService.EXTRA_TOUR_ID, plan.id)
        try {
            ContextCompat.startForegroundService(getApplication(), intent)
        } catch (_: RuntimeException) {
            NavigationRuntime.update {
                it.copy(isRunning = false, errorMessage = "无法启动定位导航，请保持应用在前台并重试")
            }
        }
    }

    /** Goes on with a trip already under way. One for a map app waits here until a leg is opened. */
    fun resume(plan: TourPlan) {
        if (plan.externalMap == null) start(plan) else launchExternalTrip(plan, ExternalNavigationService.ACTION_RESUME)
    }

    /** Goes on in a map app with the stops that are left, after their route could not be planned here. */
    fun useExternalMap() {
        val current = state.value
        val progress = current.progress ?: return
        val plan = current.plan?.takeIf { current.offersExternalMap } ?: return
        viewModelScope.launch {
            try {
                val external = plan.withVisitedStopsFirst(progress).forExternalMap()
                val continued = external.continueAfterVisitedStops(progress)
                repository.save(external, continued)
                NavigationRuntime.set(waitingState(external, continued))
                start(external)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                NavigationRuntime.update { it.copy(errorMessage = navigationFailureMessage(exception)) }
            }
        }
    }

    /** One step of the running trip in a map app, for the leg that is on screen. */
    internal fun handOff(mode: HandoffMode) {
        val current = state.value
        openHandoff(mode, current.plan?.id ?: return, current.progress?.legIndex)
    }

    fun pauseExternalTrip() {
        val app = getApplication<Application>()
        app.startService(ExternalNavigationService.intent(app, ExternalNavigationService.ACTION_PAUSE, state.value.plan?.id))
    }

    fun permissionDenied(message: String) {
        NavigationRuntime.update { it.copy(errorMessage = message) }
    }

    private fun launchExternalTrip(plan: TourPlan, action: String) {
        val app = getApplication<Application>()
        stopOtherService(plan)
        // Without this permission the service may not come to the foreground, which Android answers with a crash.
        val isStarted = AndroidLocationProvider.hasLocationPermission(app) && try {
            ContextCompat.startForegroundService(app, ExternalNavigationService.intent(app, action, plan.id))
            true
        } catch (_: RuntimeException) {
            false
        }
        if (!isStarted) {
            val message = if (AndroidLocationProvider.hasFineLocationPermission(app)) {
                ExternalMapCopy.REOPEN_APP
            } else {
                ExternalMapCopy.NEED_PRECISE_LOCATION
            }
            NavigationRuntime.update { it.copy(plan = plan, isRunning = false, errorMessage = message) }
        }
    }

    private fun openHandoff(mode: HandoffMode, tourId: String, legIndex: Int?) {
        val app = getApplication<Application>()
        app.startActivity(ExternalMapHandoffActivity.intent(app, mode, tourId, legIndex))
    }

    /** Only one trip runs at a time, whichever way it is guided. */
    private fun stopOtherService(plan: TourPlan) {
        val app = getApplication<Application>()
        val other = if (plan.externalMap == null) ExternalNavigationService::class.java else NavigationService::class.java
        app.stopService(Intent(app, other))
    }

    private fun serviceFor(plan: TourPlan): Class<out Service> =
        if (plan.externalMap == null) NavigationService::class.java else ExternalNavigationService::class.java

    private fun waitingState(plan: TourPlan, progress: NavigationProgress) = NavigationRuntimeState(
        plan = plan,
        progress = progress,
        instruction = externalTripInstruction(plan, progress),
        isRunning = false,
    )

    fun stop() {
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(NavigationService.ACTION_STOP),
        )
    }

    fun markArrived() {
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(NavigationService.ACTION_MANUAL_ARRIVAL),
        )
    }

    /** Ends the stay at the place just reached and goes on to the next one. */
    fun leaveStop() {
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(NavigationService.ACTION_LEAVE_STOP),
        )
    }

    fun refreshTransit() {
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(
                NavigationService.ACTION_REFRESH_TRANSIT,
            ),
        )
    }

    fun openFutureEditor(availablePoints: List<PilgrimagePoint>) {
        val currentPlan = state.value.plan ?: return
        val progress = state.value.progress ?: return
        val recoveredBetweenLegs = progress.legIndex == -1 &&
            progress.state in setOf(NavigationState.DWELLING, NavigationState.NEXT_STOP)
        val currentPointIndex = if (recoveredBetweenLegs) {
            -1
        } else {
            val currentPointId = currentPlan.legs.indices
                .drop(progress.legIndex.coerceAtLeast(0))
                .firstNotNullOfOrNull { currentPlan.legs[it].destinationPointId }
                ?: return
            currentPlan.orderedPoints.indexOfFirst { it.id == currentPointId }
                .takeIf { it >= 0 }
                ?: return
        }
        val locked = currentPlan.orderedPoints.take(currentPointIndex + 1)
            .mapTo(mutableSetOf()) { it.id } + progress.completedPointIds
        val candidates = (availablePoints + currentPlan.selectedPoints)
            .distinctBy(PilgrimagePoint::id)
            .filterNot { it.id in locked }
        mutableEditState.value = ActiveTourEditUiState(
            isOpen = true,
            futurePoints = currentPlan.orderedPoints.drop(currentPointIndex + 1),
            availablePoints = candidates,
            lockedPointIds = locked,
            fixedEndPointId = currentPlan.orderedPoints.lastOrNull()?.id
                ?.takeIf { currentPlan.endPolicy == EndPolicy.FIXED },
        )
    }

    fun closeFutureEditor() {
        mutableEditState.value = ActiveTourEditUiState()
    }

    fun addFuturePoint(pointId: String) {
        mutableEditState.update { current ->
            val point = current.availablePoints.firstOrNull { it.id == pointId } ?: return@update current
            if (
                current.fixedEndPointId != null &&
                current.fixedEndPointId in current.lockedPointIds
            ) return@update current
            if (current.futurePoints.any { it.id == pointId }) current
            else {
                val updated = current.futurePoints.toMutableList()
                val fixedEndIndex = updated.indexOfFirst { it.id == current.fixedEndPointId }
                updated.add(if (fixedEndIndex >= 0) fixedEndIndex else updated.size, point)
                current.copy(futurePoints = updated, errorMessage = null)
            }
        }
    }

    fun removeFuturePoint(pointId: String) {
        mutableEditState.update { current ->
            if (pointId == current.fixedEndPointId) return@update current
            current.copy(
                futurePoints = current.futurePoints.filterNot { it.id == pointId },
                errorMessage = null,
            )
        }
    }

    fun moveFuturePoint(index: Int, delta: Int) {
        mutableEditState.update { current ->
            val target = index + delta
            if (index !in current.futurePoints.indices || target !in current.futurePoints.indices) return@update current
            if (
                current.futurePoints[index].id == current.fixedEndPointId ||
                current.futurePoints[target].id == current.fixedEndPointId
            ) return@update current
            val moved = current.futurePoints.toMutableList()
            val point = moved.removeAt(index)
            moved.add(target, point)
            current.copy(futurePoints = moved, errorMessage = null)
        }
    }

    fun saveFuturePoints() {
        val draft = editState.value
        if (!draft.isOpen || draft.isSaving) return
        val currentPlan = state.value.plan ?: return
        val currentProgress = state.value.progress ?: return
        viewModelScope.launch {
            mutableEditState.update { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = editActiveTourFuture(
                    currentPlan = currentPlan,
                    currentProgress = currentProgress,
                    orderedFuturePoints = draft.futurePoints,
                    planner = planner,
                )
                if (result.plan == currentPlan && result.progress == currentProgress) {
                    mutableEditState.value = ActiveTourEditUiState()
                    return@launch
                }
                val beforeSave = NavigationRuntime.state.value
                if (beforeSave.plan != currentPlan || beforeSave.progress != currentProgress) {
                    throw ActiveTourEditException("Navigation state changed while editing")
                }
                val saved = repository.saveActiveEditIfCurrent(
                    expectedPlan = currentPlan,
                    expectedProgress = currentProgress,
                    updatedPlan = result.plan,
                    updatedProgress = result.progress,
                )
                if (!saved) throw ActiveTourEditException("Navigation state changed while saving")
                if (!beforeSave.isRunning) {
                    NavigationRuntime.update {
                        it.copy(
                            plan = result.plan,
                            progress = result.progress,
                            isRunning = false,
                            isRerouting = false,
                            errorMessage = null,
                        )
                    }
                    mutableEditState.value = ActiveTourEditUiState()
                    return@launch
                }
                val reloadResult = requestTourReload(result.plan)
                if (reloadResult == TourReloadResult.SUPERSEDED) {
                    mutableEditState.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = "新的导航操作已接管，保存结果尚未确认，请重试",
                        )
                    }
                    return@launch
                }
                if (reloadResult == TourReloadResult.TIMED_OUT) {
                    mutableEditState.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = "保存结果尚未确认，导航仍在重新加载，请稍后重试",
                        )
                    }
                    return@launch
                }
                val reloaded = NavigationRuntime.state.value
                if (
                    reloadResult != TourReloadResult.RELOADED ||
                    reloaded.plan != result.plan ||
                    !reloaded.isRunning
                ) {
                    val latestPersisted = runCatching { repository.get(result.plan.id) }.getOrNull()
                    if (!activeEditPlanStillPersisted(result.plan, latestPersisted)) {
                        mutableEditState.update {
                            it.copy(
                                isSaving = false,
                                errorMessage = "导航进度已变化，后续点未保存，请重试",
                            )
                        }
                        return@launch
                    }
                    val activeTourId = ActiveNavigationStore.get(getApplication())
                    if (
                        shouldStopAfterReloadFailure(
                            requestedPlan = result.plan,
                            requestedProgress = result.progress,
                            expectedRuntimePlan = currentPlan,
                            expectedRuntimeProgress = currentProgress,
                            latestPersisted = latestPersisted,
                            runtime = reloaded,
                            activeTourId = activeTourId,
                        )
                    ) {
                        val app = getApplication<Application>()
                        app.stopService(Intent(app, serviceFor(result.plan)))
                        val message = "后续点已保存，但导航已暂停，请手动恢复"
                        NavigationRuntime.set(
                            NavigationRuntimeState(
                                plan = result.plan,
                                progress = result.progress,
                                instruction = message,
                                isRunning = false,
                                errorMessage = message,
                            ),
                        )
                    }
                }
                mutableEditState.value = ActiveTourEditUiState()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                val message = when (exception) {
                    is MixedTransitRegionException -> exception.message
                    is JapanRegionDataException, is TerritoryRegionDataException -> REGION_DATA_ERROR_MESSAGE
                    is ActiveTourEditException -> "无法保存后续点，请保持已完成点和当前点不变"
                    else -> exception.message ?: "无法保存后续点，请稍后重试"
                }
                mutableEditState.update { it.copy(isSaving = false, errorMessage = message) }
            }
        }
    }

    private suspend fun requestTourReload(plan: TourPlan): TourReloadResult =
        withTimeoutOrNull(RELOAD_TIMEOUT_MILLIS) {
        suspendCancellableCoroutine { continuation ->
            val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    if (continuation.isActive) {
                        continuation.resume(
                            when (resultCode) {
                                NavigationService.RESULT_RELOADED -> TourReloadResult.RELOADED
                                NavigationService.RESULT_RELOAD_SUPERSEDED -> TourReloadResult.SUPERSEDED
                                else -> TourReloadResult.FAILED
                            },
                        )
                    }
                }
            }
            val isExternal = plan.externalMap != null
            val intent = Intent(getApplication(), serviceFor(plan))
                .setAction(if (isExternal) ExternalNavigationService.ACTION_RELOAD else NavigationService.ACTION_RELOAD_TOUR)
                .putExtra(NavigationService.EXTRA_TOUR_ID, plan.id)
                .putExtra(NavigationService.EXTRA_RESULT_RECEIVER, receiver)
            try {
                ContextCompat.startForegroundService(getApplication(), intent)
            } catch (_: RuntimeException) {
                if (continuation.isActive) continuation.resume(TourReloadResult.FAILED)
            }
        }
    } ?: TourReloadResult.TIMED_OUT

    class Factory(
        private val application: Application,
        private val repository: TourRepository,
        private val planner: TourPlanner,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            NavigationViewModel(application, repository, planner) as T
    }
}

internal suspend fun loadNavigationRecoveryCandidate(
    storedActiveTourId: String?,
    repository: TourRepository,
): SavedTour? {
    if (storedActiveTourId != null) {
        repository.get(storedActiveTourId)?.let { stored ->
            if (stored.progress?.state in RECOVERABLE_LEGACY_STATES) return stored
            return repository.getMostRecentInStatesNewerThan(
                states = RECOVERABLE_LEGACY_STATES,
                tourId = storedActiveTourId,
            ) ?: stored
        }
    }
    return repository.getMostRecentInStates(RECOVERABLE_LEGACY_STATES)
}

internal enum class NavigationBootRestoreAction {
    CLEAR_STALE_POINTER,
    IGNORE,
    SHOW_RESTORE_ENTRY,
}

/** After a reboot, a trip still under way gets a notification that leads back into the app. */
internal fun navigationBootRestoreAction(saved: SavedTour?): NavigationBootRestoreAction {
    val candidate = saved ?: return NavigationBootRestoreAction.CLEAR_STALE_POINTER
    if (candidate.routingError != null) return NavigationBootRestoreAction.IGNORE
    if (candidate.progress?.state !in RECOVERABLE_LEGACY_STATES) {
        return NavigationBootRestoreAction.CLEAR_STALE_POINTER
    }
    return NavigationBootRestoreAction.SHOW_RESTORE_ENTRY
}

internal fun storedRoutingErrorMessage(error: StoredRoutingError): String = when (error) {
    StoredRoutingError.REGION_UNRESOLVED -> "无法安全判定地图地区，未启动导航"
    StoredRoutingError.MIXED_MAP_PROVIDERS -> "一次行程的起点和所有目的地必须使用同一地图提供方"
    StoredRoutingError.MIXED_TRANSIT_REGIONS -> "公交行程不能跨越不同的地区提供方"
    StoredRoutingError.REGION_DATA_OUTDATED -> REGION_DATA_ERROR_MESSAGE
}

internal fun navigationRuntimeAfterColdRecovery(
    current: NavigationRuntimeState,
    recovered: NavigationRuntimeState,
): NavigationRuntimeState {
    if (current.isRunning) return current
    val recoveredTourId = recovered.plan?.id ?: recovered.progress?.tourId ?: return recovered
    val currentHasSameTour = current.plan?.id == recoveredTourId || current.progress?.tourId == recoveredTourId
    return if (
        currentHasSameTour &&
        (current.plan != recovered.plan || current.progress != recovered.progress)
    ) {
        current
    } else {
        recovered
    }
}

internal fun shouldStopAfterReloadFailure(
    requestedPlan: TourPlan,
    requestedProgress: NavigationProgress,
    expectedRuntimePlan: TourPlan,
    expectedRuntimeProgress: NavigationProgress,
    latestPersisted: SavedTour?,
    runtime: NavigationRuntimeState,
    activeTourId: String?,
): Boolean {
    return activeTourId == requestedPlan.id &&
        latestPersisted?.plan == requestedPlan &&
        latestPersisted.progress == requestedProgress &&
        runtime.plan == expectedRuntimePlan &&
        runtime.progress == expectedRuntimeProgress
}

internal fun activeEditPlanStillPersisted(
    requestedPlan: TourPlan,
    latestPersisted: SavedTour?,
): Boolean = latestPersisted?.plan == requestedPlan

internal enum class TourReloadResult {
    RELOADED,
    SUPERSEDED,
    TIMED_OUT,
    FAILED,
}

data class ActiveTourEditUiState(
    val isOpen: Boolean = false,
    val futurePoints: List<PilgrimagePoint> = emptyList(),
    val availablePoints: List<PilgrimagePoint> = emptyList(),
    val lockedPointIds: Set<String> = emptySet(),
    val fixedEndPointId: String? = null,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
) {
    val addablePoints: List<PilgrimagePoint>
        get() = if (fixedEndPointId != null && fixedEndPointId in lockedPointIds) {
            emptyList()
        } else {
            availablePoints.filter { candidate -> futurePoints.none { it.id == candidate.id } }
        }
}

private val RECOVERABLE_LEGACY_STATES = setOf(
    NavigationState.NAVIGATING,
    NavigationState.ARRIVING,
    NavigationState.DWELLING,
    NavigationState.NEXT_STOP,
)

private const val RELOAD_TIMEOUT_MILLIS = 10_000L
