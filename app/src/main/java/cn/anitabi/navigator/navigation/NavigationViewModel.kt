package cn.anitabi.navigator.navigation

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.continueAfterVisitedStops
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.withVisitedStopsFirst
import cn.anitabi.navigator.core.region.JapanRegionDataException
import cn.anitabi.navigator.core.region.TerritoryRegionDataException
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.data.network.isPhoneOffline
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.StoredRoutingError
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class NavigationViewModel(
    application: Application,
    private val repository: TourRepository,
    planner: TourPlanner,
) : AndroidViewModel(application) {
    val state: StateFlow<NavigationRuntimeState> = NavigationRuntime.state
    private val laterStops = LaterStopsEditor(repository, planner, ServiceGuidance(application)) { isPhoneOffline(application) }
    val editState: StateFlow<ActiveTourEditUiState> = laterStops.state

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
                    RouteErrorCopy.REGION_DATA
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

    fun openFutureEditor(availablePoints: List<PilgrimagePoint>) = laterStops.open(availablePoints)

    fun closeFutureEditor() = laterStops.close()

    fun addFuturePoint(pointId: String) = laterStops.add(pointId)

    fun removeFuturePoint(pointId: String) = laterStops.remove(pointId)

    fun moveFuturePoint(index: Int, delta: Int) = laterStops.move(index, delta)

    fun saveFuturePoints() {
        viewModelScope.launch { laterStops.save() }
    }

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
    StoredRoutingError.REGION_DATA_OUTDATED -> RouteErrorCopy.REGION_DATA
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

private val RECOVERABLE_LEGACY_STATES = setOf(
    NavigationState.NAVIGATING,
    NavigationState.ARRIVING,
    NavigationState.DWELLING,
    NavigationState.NEXT_STOP,
)
