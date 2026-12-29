package cn.anitabi.navigator.navigation

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.ExternalTripState
import cn.anitabi.navigator.core.navigation.UNDER_WAY_STATES
import cn.anitabi.navigator.core.navigation.continuedInMapApp
import cn.anitabi.navigator.core.navigation.hasWayLeft
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.data.network.backend.TransitLiveApi
import cn.anitabi.navigator.data.network.isPhoneOffline
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.navigation.waitingBusLeg
import cn.anitabi.navigator.ui.planner.PlanningClock
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class NavigationViewModel(
    application: Application,
    private val repository: TourRepository,
    planner: TourPlanner,
    transitLive: TransitLiveApi,
) : AndroidViewModel(application) {
    val state: StateFlow<NavigationRuntimeState> = NavigationRuntime.state
    private val container = (application as AnitabiApplication).container
    private val laterStops = LaterStopsEditor(
        repository = repository,
        planner = planner,
        guidance = ServiceGuidance(application),
        clock = PlanningClock(Clock.systemDefaultZone(), container.territoryClassifier::classify),
    ) { isPhoneOffline(application) }
    val editState: StateFlow<ActiveTourEditUiState> = laterStops.state
    private val busArrivals = BusArrivalTracker(
        scope = viewModelScope,
        api = transitLive,
        buses = state.map { now -> now.plan?.let { waitingBusLeg(it, now) }?.liveBusKey() },
        source = container.appSettingsStore.routeSourceChanges,
        elapsedRealtime = SystemClock::elapsedRealtime,
    )
    internal val busArrival: StateFlow<LiveBusArrivalUi?> = busArrivals.arrival

    init {
        viewModelScope.launch {
            try {
                recoverTrip()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                NavigationRuntime.update { navigationRuntimeAfterFailedRecovery(it, navigationFailureMessage(exception)) }
            }
        }
    }

    /** Goes on with the trip that was under way when the app was closed, or says why it can not. */
    private suspend fun recoverTrip() {
        val context = getApplication<Application>()
        val storedActiveTourId = ActiveNavigationStore.get(context)
        NavigationRuntime.state.value.takeIf { it.isInHand }?.let { current ->
            current.plan?.id?.let { ActiveNavigationStore.set(context, it) }
            return
        }
        val saved = loadNavigationRecoveryCandidate(storedActiveTourId, repository)
        if (saved == null) {
            if (storedActiveTourId != null) {
                ActiveNavigationStore.replaceIfCurrent(context, storedActiveTourId, null)
            }
            return
        }
        saved.routingError?.let { routingError ->
            NavigationRuntime.update { current ->
                navigationRuntimeAfterColdRecovery(
                    current = current,
                    recovered = NavigationRuntimeState(
                        plan = saved.plan,
                        progress = saved.progress,
                        errorMessage = storedRoutingErrorMessage(routingError),
                    ),
                )
            }
            return
        }
        val progress = saved.progress?.takeUnless { it.isOver } ?: run {
            ActiveNavigationStore.clear(context, saved.plan.id)
            return
        }
        if (!ActiveNavigationStore.replaceIfCurrent(context, storedActiveTourId, saved.plan.id)) return
        if (NavigationRuntime.state.value.isInHand) return
        when (recoveryStep(saved.plan, progress, isLocationMissingFor(saved.plan))) {
            RecoveryStep.NONE -> Unit
            RecoveryStep.SHOW_PAUSED ->
                NavigationRuntime.update { navigationRuntimeAfterColdRecovery(it, externalTripBeforeItsService(it, saved.plan, progress)) }
            RecoveryStep.SHOW_FINISHED -> showEndedTrip(context, saved.plan.id, storingStep { repository.stopTrip(saved.plan.id) })
            RecoveryStep.USE_MAP_APP -> launchExternalTrip(saved.plan, ExternalNavigationService.ACTION_START, progress)
            RecoveryStep.GUIDE_HERE -> guideHere(saved.plan, progress)
        }
    }

    /** Starts a new trip. One for a map app goes straight to its first leg there. */
    fun start(plan: TourPlan) {
        if (plan.externalMap == null) {
            guideHere(plan)
        } else {
            stopOtherService(plan)
            // The page that opens the map app is see-through, and what lies below it is this trip.
            NavigationRuntime.update { externalTripBeforeItsService(it, plan) }
            openHandoff(HandoffMode.OPEN, plan.id, legIndex = null)
        }
    }

    /**
     * Goes on with a trip already under way. One for a map app waits here until a leg is opened.
     * [progress] is how far the trip is, where the caller knows it.
     */
    fun resume(plan: TourPlan, progress: NavigationProgress? = null) {
        if (plan.externalMap == null) guideHere(plan, progress) else launchExternalTrip(plan, ExternalNavigationService.ACTION_RESUME, progress)
    }

    /** Has the app itself lead the way. [progress] is how far the trip is, where the caller knows it. */
    private fun guideHere(plan: TourPlan, progress: NavigationProgress? = null) {
        val current = state.value
        // Asked for twice, the rest of the route would be planned twice.
        if (current.isPreparing && current.plan == plan) return
        val app = getApplication<Application>()
        val intent = Intent(app, NavigationService::class.java)
            .setAction(NavigationService.ACTION_START)
            .putExtra(NavigationService.EXTRA_TOUR_ID, plan.id)
        val refusal = app.startLocationService(intent) { stopOtherService(plan) }
        NavigationRuntime.update { previous ->
            when (refusal) {
                null -> navigationRuntimeWhilePreparing(previous, plan, progress)
                StartRefusal.NO_LOCATION_PERMISSION ->
                    navigationRuntimeAfterRefusedStart(previous, plan, PermissionCopy.NAV_LOCATION, progress, TripNeed.LOCATION)
                StartRefusal.NOT_NOW -> navigationRuntimeAfterRefusedStart(previous, plan, NavigationMessageCopy.REOPEN_APP, progress)
            }
        }
    }

    /** Goes on in a map app with the stops that are left, after their route could not be planned here. */
    fun useExternalMap() {
        val current = state.value
        val progress = current.progress ?: return
        val plan = current.plan?.takeIf { current.offersExternalMap } ?: return
        viewModelScope.launch {
            try {
                val (external, continued) = plan.continuedInMapApp(progress)
                val kept = storingStep { repository.save(external, continued) }
                NavigationRuntime.update { externalTripRuntime(it, kept, ExternalTripState(continued), isRunning = false) }
                start(kept)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                NavigationRuntime.update { it.withMessage(navigationFailureMessage(exception), tripNeedOf(exception)) }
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

    /** The user was asked for what the trip needs and did not allow it. [message] says what is missing. */
    fun permissionDenied(message: String, need: TripNeed) {
        NavigationRuntime.update { it.withMessage(message, need) }
    }

    /** The trip has what the message asked for by now. It still waits for the user to go on with it. */
    fun needIsMet(need: TripNeed) = NavigationRuntime.update { it.withNeedMet(need) }

    /** A trip in a map app notices arrivals by an exact position only. */
    private fun isLocationMissingFor(plan: TourPlan): Boolean = if (plan.externalMap == null) {
        !AndroidLocationProvider.hasLocationPermission(getApplication())
    } else {
        !AndroidLocationProvider.hasFineLocationPermission(getApplication())
    }

    private fun launchExternalTrip(plan: TourPlan, action: String, progress: NavigationProgress? = null) {
        val app = getApplication<Application>()
        val intent = ExternalNavigationService.intent(app, action, plan.id)
        if (app.startLocationService(intent) { stopOtherService(plan) } == null) {
            NavigationRuntime.update { externalTripBeforeItsService(it, plan, progress) }
            return
        }
        val isLocationMissing = isLocationMissingFor(plan)
        val message = if (isLocationMissing) ExternalMapCopy.NEED_PRECISE_LOCATION else ExternalMapCopy.REOPEN_APP
        NavigationRuntime.update {
            navigationRuntimeAfterRefusedStart(it, plan, message, progress, TripNeed.EXACT_LOCATION.takeIf { isLocationMissing })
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

    fun stop() {
        setBusArrivalVisible(false)
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(NavigationService.ACTION_STOP),
        )
    }

    fun markArrived() {
        val current = state.value
        if (!current.isRunning || current.isRerouting) return
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(NavigationService.ACTION_MANUAL_ARRIVAL)
                .putExtra(NavigationService.EXTRA_TOUR_ID, current.plan?.id ?: return)
                .putExtra(NavigationService.EXTRA_ARRIVAL_LEG, current.progress?.legIndex ?: return),
        )
    }

    /** Ends the stay at the place just reached and goes on to the next one. */
    fun leaveStop() {
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(NavigationService.ACTION_LEAVE_STOP),
        )
    }

    fun confirmRide(key: String, index: Int) {
        val app = getApplication<Application>()
        if (state.value.rideKey != key || !state.value.isRunning) return
        app.startService(Intent(app, NavigationService::class.java).setAction(NavigationService.ACTION_CONFIRM_RIDE)
            .putExtra(NavigationService.EXTRA_RIDE, key).putExtra(NavigationService.EXTRA_STOP_INDEX, index))
    }

    fun repeatGuidance() {
        val app = getApplication<Application>()
        if (state.value.isRunning && state.value.plan?.externalMap == null) {
            app.startService(Intent(app, NavigationService::class.java).setAction(NavigationService.ACTION_REPEAT))
        }
    }

    fun refreshTransit() {
        getApplication<Application>().startService(
            Intent(getApplication(), NavigationService::class.java).setAction(
                NavigationService.ACTION_REFRESH_TRANSIT,
            ),
        )
    }

    fun openFutureEditor(availablePoints: List<PilgrimagePoint>) {
        viewModelScope.launch { laterStops.open(availablePoints) }
    }

    /** Nobody is asked when the bus comes while the page that says so is not in front. */
    fun setBusArrivalVisible(visible: Boolean) = busArrivals.setVisible(visible)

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
        private val transitLive: TransitLiveApi,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            NavigationViewModel(application, repository, planner, transitLive) as T
    }
}

internal suspend fun loadNavigationRecoveryCandidate(
    storedActiveTourId: String?,
    repository: TourRepository,
): SavedTour? {
    if (storedActiveTourId != null) {
        repository.get(storedActiveTourId)?.let { stored ->
            if (stored.progress?.state in UNDER_WAY_STATES) return stored
            return repository.getMostRecentInStatesNewerThan(
                states = UNDER_WAY_STATES,
                tourId = storedActiveTourId,
            ) ?: stored
        }
    }
    return repository.getMostRecentInStates(UNDER_WAY_STATES)
}

/** What becomes of a trip that was under way when the app was closed. */
internal enum class RecoveryStep {
    NONE,
    SHOW_PAUSED,
    SHOW_FINISHED,
    USE_MAP_APP,
    GUIDE_HERE,
}

/** With every place reached there is nothing to locate, so nobody is asked for the permission to do so. */
internal fun recoveryStep(plan: TourPlan, progress: NavigationProgress, isLocationMissing: Boolean): RecoveryStep = when {
    plan.externalMap != null && progress.isPaused -> RecoveryStep.SHOW_PAUSED
    progress.state == NavigationState.PLANNED -> RecoveryStep.NONE
    isLocationMissing && !plan.hasWayLeft(progress.completedPointIds) -> RecoveryStep.SHOW_FINISHED
    plan.externalMap != null -> RecoveryStep.USE_MAP_APP
    else -> RecoveryStep.GUIDE_HERE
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
    val progress = candidate.progress?.takeIf { it.state in UNDER_WAY_STATES }
        ?: return NavigationBootRestoreAction.CLEAR_STALE_POINTER
    // With every place reached there is nothing to call the user back for. The app says so when it is opened.
    if (!candidate.plan.hasWayLeft(progress.completedPointIds)) return NavigationBootRestoreAction.IGNORE
    return NavigationBootRestoreAction.SHOW_RESTORE_ENTRY
}

/** [message] says why no trip could be looked for. One that a service has in hand by now is not concerned. */
internal fun navigationRuntimeAfterFailedRecovery(current: NavigationRuntimeState, message: String): NavigationRuntimeState =
    if (current.isInHand) current else current.withMessage(message)

internal fun navigationRuntimeAfterColdRecovery(
    current: NavigationRuntimeState,
    recovered: NavigationRuntimeState,
): NavigationRuntimeState {
    if (current.isInHand) return current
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
