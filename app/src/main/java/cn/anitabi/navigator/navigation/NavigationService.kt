package cn.anitabi.navigator.navigation

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.TransitRefreshPolicy
import cn.anitabi.navigator.core.navigation.afterRouteRefresh
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.stageOf
import cn.anitabi.navigator.core.navigation.stillWantsRoute
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.data.network.isPhoneOffline
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.data.repository.progressWithStart
import cn.anitabi.navigator.data.repository.unseenStart
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.navigation.PlaceClock
import cn.anitabi.navigator.ui.navigation.placeZone
import cn.anitabi.navigator.ui.navigation.withRideZones
import java.time.OffsetDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class NavigationService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container by lazy { (application as AnitabiApplication).container }
    private val locationUpdates by lazy { NavigationLocationUpdates(this, ::onFix) }
    private val notices = NoticeBoard { notice ->
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, navigationNotification(this, notice))
    }
    private var plan: TourPlan? = null
    private var engine: NavigationEngine? = null

    /** The trip this service was last told to guide or to stop. */
    private var heldTourId: String? = null
    private var ticker: Job? = null
    private var loadJob: Job? = null
    private var reroute: Job? = null
    private var progressSaveJob: Job? = null
    private var cleanupJob: Job? = null
    private var lastSavedProgress: NavigationProgress? = null
    private var lastTransitRefreshKey: String? = null

    /** Where the trip was when the route could last not be planned again, until that no longer matters. */
    private var failedReroute: NavigationProgress? = null
    private lateinit var voice: NavigationVoice
    private var stopping = false
    private var navigationGeneration = 0L

    /** The newest command. Stopping by it leaves the service up when another one is already on its way. */
    private var lastStartId = 0

    private var pendingReload: PendingReload? = null

    override fun onCreate() {
        super.onCreate()
        NavigationControlAvailability.ensureChannel(this)
        voice = NavigationVoice(PhoneSpeech(this), isOn = container.appSettingsStore::isVoiceGuidanceOn)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_STOP -> stopNavigation()
            ACTION_MANUAL_ARRIVAL -> processUpdate(engine?.manualArrival())
            ACTION_LEAVE_STOP -> processUpdate(engine?.leaveStop())
            ACTION_REFRESH_TRANSIT -> refreshTransitRoute()
            ACTION_START -> startNavigation(intent.getStringExtra(EXTRA_TOUR_ID))
            ACTION_RELOAD_TOUR -> reloadNavigation(intent)
            else -> ActiveNavigationStore.get(this)?.let(::startNavigation)
        }
        // Nothing to go on with, or a button that was still on screen after its trip had ended.
        if (isIdle) stopSelf(lastStartId)
        return START_STICKY
    }

    private val isIdle: Boolean
        get() = engine == null && loadJob?.isActive != true && cleanupJob?.isActive != true

    override fun onBind(intent: Intent?): IBinder? = null

    /** The engine decides what a fix is exact enough for; only a precise one can ask for a new route. */
    private fun onFix(fix: NavigationFix) {
        if (stopping) return
        val reachedBefore = engine?.progress?.completedPointIds
        val update = engine?.onLocation(fix.coordinate, System.currentTimeMillis(), fix.accuracyMeters) ?: run {
            NavigationRuntime.update { it.withFix(fix.coordinate, fix.accuracyMeters) }
            return
        }
        // It told where the user set out, and a route looked up before that leads through other places.
        if (update.progress.completedPointIds != reachedBefore) reroute?.cancel()
        val generation = navigationGeneration
        processUpdate(update, generation)
        if (update.requestReroute) startReroute(fix.coordinate, update.progress, generation)
    }

    /** Looks for another route from [location]; one at a time. */
    private fun startReroute(location: GeoPoint, progress: NavigationProgress, generation: Long) {
        val previous = reroute
        if (previous?.isActive == true) return
        reroute = serviceScope.launch {
            previous?.join()
            rerouteFrom(location, progress, generation)
        }
    }

    override fun onDestroy() {
        // What is just being saved is saved to its end, and then finds no service left to go on with.
        ++navigationGeneration
        pendingReload?.failed()
        pendingReload = null
        locationUpdates.stop()
        ticker?.cancel()
        loadJob?.cancel()
        reroute?.cancel()
        cleanupJob?.cancel()
        voice.close()
        heldTourId?.let { container.tourRepository.clearRuntimeProgress(it) }
        NavigationRuntime.update { navigationRuntimeAfterServiceEnded(it, heldTourId) }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun reloadNavigation(intent: Intent) {
        val tourId = intent.getStringExtra(EXTRA_TOUR_ID)
        supersedePendingReload()
        pendingReload = tourId?.let { PendingReload.from(intent, it) }
        startNavigation(tourId, preservePendingReload = true)
    }

    private fun startNavigation(tourId: String?, preservePendingReload: Boolean = false) {
        if (!preservePendingReload) supersedePendingReload()
        if (!comeToForeground()) return
        val activeTourId = tourId ?: ActiveNavigationStore.get(this)
        if (activeTourId == null) {
            failAndStop(NavigationMessageCopy.NO_TRIP)
            return
        }
        val generation = ++navigationGeneration
        stopping = false
        heldTourId = activeTourId
        // A trip that only takes in a change goes on meanwhile.
        NavigationRuntime.update { it.copy(isPreparing = !it.isRunning, errorMessage = null, needsLocationPermission = false) }
        val previousCleanup = cleanupJob
        val previousLoad = loadJob
        previousLoad?.cancel()
        locationUpdates.stop()
        ticker?.cancel()
        ticker = null
        val previousReroute = reroute
        previousReroute?.cancel()
        reroute = null
        engine = null
        plan = null
        lastSavedProgress = null
        voice.startOver()
        lastTransitRefreshKey = null
        failedReroute = null
        val pendingSave = progressSaveJob
        loadJob = serviceScope.launch {
            previousLoad?.join()
            previousReroute?.join()
            previousCleanup?.join()
            pendingSave?.join()
            if (generation != navigationGeneration) return@launch
            putAwayOtherTrips(container.tourRepository, activeTourId)
            loadAndStart(activeTourId, generation)
        }
    }

    /**
     * Comes before anything else a start brings: Android ends the app when a service that was
     * started for the foreground does not get there. False when it may not, and then it stops.
     */
    private fun comeToForeground(): Boolean {
        val isAllowed = AndroidLocationProvider.hasLocationPermission(this)
        val state = NavigationRuntime.state.value
        // A trip that only takes in a change goes on meanwhile, and what is said of it still holds.
        val notice = notices.shown.takeIf { state.isRunning } ?: preparingNotice(state)
        val isPromoted = tryLocationForegroundPromotion(
            promote = {
                startForeground(NOTIFICATION_ID, navigationNotification(this, notice))
                notices.isUp(notice)
            },
            onFailure = { stopAfterForegroundPromotionFailure(isAllowed) },
        )
        // Before Android 14 it gets there without the permission as well, only no position would ever come.
        if (isPromoted && !isAllowed) stopAfterForegroundPromotionFailure(isAllowed = false)
        return isPromoted && isAllowed
    }

    private suspend fun loadAndStart(tourId: String, generation: Long) {
        var routeRefreshRequired = false
        try {
            if (generation != navigationGeneration) return
            locationUpdates.stop()
            val saved = container.tourRepository.get(tourId)
                ?: throw TripRefusedException(NavigationMessageCopy.NO_TRIP)
            saved.routingError?.let { throw TripRefusedException(storedRoutingErrorMessage(it)) }
            if (generation != navigationGeneration) return
            if (saved.hasNothingLeft) return showAsOver(tourId, generation)
            ActiveNavigationStore.set(this, saved.plan.id)
            var loadedPlan = saved.plan
            plan = loadedPlan
            var initialProgress = saved.progressWithStart
            if (saved.routeNeedsRefresh) {
                routeRefreshRequired = true
                loadedPlan = planRemaining(loadedPlan, initialProgress)
                if (generation != navigationGeneration) return
                initialProgress = initialProgress.afterRouteRefresh(loadedPlan.legs.isNotEmpty())
                container.tourRepository.save(loadedPlan, initialProgress)
                if (generation != navigationGeneration) return
                routeRefreshRequired = false
            }
            // The new route came back without a leg, so it leads nowhere.
            if (initialProgress.isOver) return showAsOver(tourId, generation)
            beginGuidance(loadedPlan, initialProgress, generation, saved.unseenStart)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            failAndStop(
                navigationFailureMessage(exception, isPhoneOffline(this)),
                saveAsUnresolved = routeRefreshRequired,
                expectedGeneration = generation,
                offersExternalMap = routeRefreshRequired && isExternalMapFailure(exception),
                needsLocationPermission = exception is MissingLocationPermissionException,
            )
        }
    }

    private fun beginGuidance(loadedPlan: TourPlan, progress: NavigationProgress, generation: Long, unseenStart: PilgrimagePoint?) {
        container.tourRepository.noteRuntimeProgress(progress)
        val loadedEngine = NavigationEngine(loadedPlan, progress, unseenStart)
        plan = loadedPlan
        engine = loadedEngine
        val firstUpdate = if (progress.state == NavigationState.PLANNED) {
            loadedEngine.start()
        } else {
            loadedEngine.onTick(System.currentTimeMillis())
        }
        lastSavedProgress = progress
        processUpdate(firstUpdate, generation)
        if (generation != navigationGeneration) return
        locationUpdates.start()
        startTicker(generation)
        NavigationRestoreReceiver.cancelRestoreEntry(this)
        completePendingReload(generation, loadedPlan.id)
    }

    /** Nothing is left to lead to, so the trip is shown as the finished one it is. */
    private suspend fun showAsOver(tourId: String, generation: Long) {
        if (!endTrip(tourId, generation)) return
        stopping = true
        completePendingReload(generation, tourId)
        leaveForeground()
    }

    /** Stores the trip as ended and shows it so. False when a newer command has come meanwhile. */
    private suspend fun endTrip(tourId: String, generation: Long): Boolean {
        val ended = container.tourRepository.stopTrip(tourId)
        if (generation != navigationGeneration) return false
        ActiveNavigationStore.clear(this, tourId)
        NavigationRestoreReceiver.cancelRestoreEntry(this)
        NavigationRuntime.update { navigationRuntimeAfterStop(it, tourId, ended) }
        return true
    }

    private suspend fun planRemaining(plan: TourPlan, progress: NavigationProgress): TourPlan = planRemainingRoute(
        plan = plan,
        completedPointIds = progress.completedPointIds,
        isOffline = { isPhoneOffline(this) },
        locate = container.locationProvider::currentLocation,
        replan = { here ->
            container.tourPlanner.replanRemaining(plan, here, progress.completedPointIds, OffsetDateTime.now().toString())
        },
        say = { words ->
            NavigationRuntime.update { navigationRuntimeWhilePreparing(it, plan, progress, words) }
            notices.show(preparingNotice(NavigationRuntime.state.value))
        },
    )

    private fun startTicker(generation: Long) {
        ticker?.cancel()
        ticker = serviceScope.launch {
            while (isActive && generation == navigationGeneration) {
                delay(1_000L)
                val update = engine?.onTick(System.currentTimeMillis(), holdsTimetable = reroute?.isActive == true)
                processUpdate(update, generation)
            }
        }
    }

    private fun processUpdate(update: NavigationUpdate?, expectedGeneration: Long = navigationGeneration) {
        if (stopping || expectedGeneration != navigationGeneration || update == null) return
        val currentPlan = plan ?: return
        container.tourRepository.noteRuntimeProgress(update.progress)
        val sentence = navigationSentence(currentPlan, update)
        failedReroute = failedReroute?.takeIf { isStillWithoutNewRoute(currentPlan, it, update.progress) }
        val isRerouting = reroute?.isActive == true
        val state = navigationRuntimeWhileGuiding(
            previous = NavigationRuntime.state.value,
            plan = currentPlan,
            update = update,
            sentence = sentence,
            isRerouting = isRerouting,
            problem = failedReroute?.let { rerouteFailedWords(currentPlan, it) },
        )
        NavigationRuntime.set(state)
        if (update.progress != lastSavedProgress) {
            saveStep(currentPlan, from = lastSavedProgress ?: return, to = update.progress, expectedGeneration)
        }
        showNotice(currentPlan, state, sentence)
        if (isWorthSaying(currentPlan, sentence, isRerouting || update.requestReroute)) {
            voice.speak(sentence.spoken, update.announcementKey, sentence.isNews)
        }
        refreshTransitWhenNeeded(update, expectedGeneration)
    }

    /** Saves that [currentPlan] went on [from] one step [to] the next, once the steps before are saved. */
    private fun saveStep(currentPlan: TourPlan, from: NavigationProgress, to: NavigationProgress, expectedGeneration: Long) {
        lastSavedProgress = to
        val previousSave = progressSaveJob
        progressSaveJob = serviceScope.launch {
            previousSave?.join()
            // The last step of a trip that another one takes over from still counts for it.
            if (expectedGeneration != navigationGeneration && heldTourId == currentPlan.id) return@launch
            val committed = try {
                container.tourRepository.saveProgressResultOnLatestPlan(
                    basePlan = currentPlan,
                    expectedProgress = from,
                    updatedProgress = to,
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: ConcurrentTourUpdateException) {
                loadChangedTrip(currentPlan, expectedGeneration)
                return@launch
            } catch (_: Exception) {
                if (expectedGeneration == navigationGeneration && !stopping) {
                    stopAfterProgressPersistenceFailure(
                        currentPlan = currentPlan,
                        expectedProgress = from,
                        expectedGeneration = expectedGeneration,
                    )
                }
                return@launch
            }
            if (committed.plan != currentPlan) {
                loadChangedTrip(currentPlan, expectedGeneration)
                return@launch
            }
            finishPersistedTerminalIfCurrent(
                persistedPlan = committed.plan,
                persistedProgress = committed.progress,
                expectedGeneration = expectedGeneration,
            )
        }
    }

    /** Puts what is ahead into the notification. A ride goes by the clock of the places, as on the screen. */
    private fun showNotice(plan: TourPlan, state: NavigationRuntimeState, sentence: NavigationSentence) {
        val zone = if (plan.mode == TravelMode.TRANSIT) placeZone(plan, state, container.territoryClassifier::classify) else null
        notices.show(navigationNotice(plan.withRideZones(zone), state, sentence, PlaceClock(zone)))
    }

    /**
     * Goes on with what is saved now, after somebody changed the trip while [oldPlan] was running.
     * A new route that has taken its place meanwhile is what was saved last, so there is nothing to do.
     */
    private fun loadChangedTrip(oldPlan: TourPlan, expectedGeneration: Long) {
        if (expectedGeneration != navigationGeneration || stopping || plan !== oldPlan) return
        startNavigation(oldPlan.id, preservePendingReload = true)
    }

    private fun finishPersistedTerminalIfCurrent(
        persistedPlan: TourPlan,
        persistedProgress: NavigationProgress,
        expectedGeneration: Long,
    ) {
        if (
            !shouldFinalizePersistedTerminalNavigation(
                persistedPlan = persistedPlan,
                persistedProgress = persistedProgress,
                expectedGeneration = expectedGeneration,
                currentGeneration = navigationGeneration,
                stopping = stopping,
                currentPlan = plan,
                currentProgress = engine?.progress,
            )
        ) return
        ActiveNavigationStore.replaceIfCurrent(
            context = this,
            expectedTourId = persistedPlan.id,
            tourId = null,
            durable = true,
        )
        container.tourRepository.clearRuntimeProgress(persistedPlan.id, persistedProgress)
        finishCompletedNavigation(expectedGeneration, waitForProgressSave = false)
    }

    private fun stopAfterProgressPersistenceFailure(
        currentPlan: TourPlan,
        expectedProgress: NavigationProgress,
        expectedGeneration: Long,
    ) {
        if (expectedGeneration != navigationGeneration) return
        ++navigationGeneration
        stopping = true
        container.tourRepository.noteRuntimeProgress(expectedProgress)
        lastSavedProgress = expectedProgress
        locationUpdates.stop()
        ticker?.cancel()
        ticker = null
        reroute?.cancel()
        reroute = null
        engine = null
        NavigationRuntime.update {
            it.copy(
                plan = currentPlan,
                progress = expectedProgress,
                instruction = "",
                isRunning = false,
                isRerouting = false,
                isPreparing = false,
                errorMessage = NavigationMessageCopy.PROGRESS_NOT_SAVED,
            )
        }
        leaveForeground()
    }

    private suspend fun rerouteFrom(
        location: GeoPoint,
        progress: NavigationProgress,
        expectedGeneration: Long,
    ) {
        progressSaveJob?.join()
        if (expectedGeneration != navigationGeneration) return
        val oldPlan = plan ?: return
        failedReroute = null
        NavigationRuntime.update { it.copy(isRerouting = true, errorMessage = null) }
        var persistedTerminal: Pair<TourPlan, NavigationProgress>? = null
        try {
            val updatedPlan = container.tourPlanner.replanRemaining(
                plan = oldPlan,
                currentLocation = location,
                completedPointIds = progress.completedPointIds,
                currentTime = OffsetDateTime.now().toString(),
                keepOrder = keepsOrder(oldPlan, progress),
            )
            if (expectedGeneration != navigationGeneration) return
            progressSaveJob?.join()
            // A route asked for at a stop comes back after guidance has left it for the next leg.
            val current = engine?.progress
            if (
                expectedGeneration != navigationGeneration ||
                stopping ||
                current == null ||
                !oldPlan.stillWantsRoute(askedAt = progress, current = current)
            ) return
            val updatedProgress = current.copy(
                legIndex = 0,
                stepIndex = 0,
                state = if (updatedPlan.legs.isEmpty()) NavigationState.COMPLETED else NavigationState.NAVIGATING,
                offRouteSinceEpochMillis = null,
            )
            val saved = container.tourRepository.saveActiveEditIfCurrent(
                expectedPlan = oldPlan,
                expectedProgress = current,
                updatedPlan = updatedPlan,
                updatedProgress = updatedProgress,
            )
            // The user may have made a turn on the old route while this was written, but reached no place.
            val now = engine?.progress
            if (
                !saved || expectedGeneration != navigationGeneration || stopping ||
                now == null || oldPlan.stageOf(now) != oldPlan.stageOf(current)
            ) return
            container.tourRepository.noteRuntimeProgress(updatedProgress)
            plan = updatedPlan
            engine = NavigationEngine(updatedPlan, updatedProgress)
            lastSavedProgress = updatedProgress
            // The hints are numbered from the start of a route, so this one has the numbers of the last.
            if (updatedPlan.mode == TravelMode.TRANSIT) voice.takeNewTimetable() else voice.startOver()
            if (expectedGeneration != navigationGeneration) return
            processUpdate(engine?.onTick(System.currentTimeMillis()), expectedGeneration)
            if (updatedProgress.isOver) {
                persistedTerminal = updatedPlan to updatedProgress
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (expectedGeneration == navigationGeneration) {
                failedReroute = engine?.progress?.takeIf { isStillWithoutNewRoute(oldPlan, it, it) }
                val problem = failedReroute?.let { rerouteFailedWords(oldPlan, it) }
                NavigationRuntime.update { it.copy(errorMessage = problem) }
            }
        } finally {
            if (expectedGeneration == navigationGeneration) {
                NavigationRuntime.update { it.copy(isRerouting = false) }
            }
        }
        persistedTerminal?.let { (persistedPlan, persistedProgress) ->
            finishPersistedTerminalIfCurrent(
                persistedPlan = persistedPlan,
                persistedProgress = persistedProgress,
                expectedGeneration = expectedGeneration,
            )
        }
    }

    private fun refreshTransitWhenNeeded(update: NavigationUpdate, expectedGeneration: Long) {
        if (expectedGeneration != navigationGeneration) return
        val currentPlan = plan ?: return
        if (currentPlan.mode != TravelMode.TRANSIT || reroute?.isActive == true) return
        val currentLeg = currentPlan.legs.getOrNull(update.progress.legIndex)
        if (!TransitRefreshPolicy.shouldRefresh(
                currentPlan,
                update.progress,
                update.targetPointId,
                nowEpochMillis = System.currentTimeMillis(),
            )
        ) return
        val cancelledLeg = currentLeg?.transit?.cancelled == true
        val key = "${update.progress.completedPointIds.size}:${update.progress.legIndex}:$cancelledLeg"
        if (key == lastTransitRefreshKey) return
        lastTransitRefreshKey = key
        val location = transitRefreshOrigin(currentPlan, update.progress) ?: return
        startReroute(location, update.progress, expectedGeneration)
    }

    private fun refreshTransitRoute() {
        val currentPlan = plan ?: return
        val progress = engine?.progress ?: return
        if (!TransitRefreshPolicy.canBeAskedFor(currentPlan, progress.state)) return
        val location = transitRefreshOrigin(currentPlan, progress) ?: return
        startReroute(location, progress, navigationGeneration)
    }

    /** Both refreshes start a new route from the same place; see [TransitRefreshPolicy.origin]. */
    private fun transitRefreshOrigin(currentPlan: TourPlan, progress: NavigationProgress): GeoPoint? =
        TransitRefreshPolicy.origin(currentPlan, progress, engine?.lastUsableFix, System.currentTimeMillis())

    private fun completePendingReload(expectedGeneration: Long, tourId: String) {
        if (expectedGeneration != navigationGeneration) return
        val request = pendingReload ?: return
        if (request.tourId != tourId) {
            supersedePendingReload()
            return
        }
        val runtime = NavigationRuntime.state.value
        if (runtime.plan?.id == tourId && runtime.isRunning) request.reloaded() else request.failed()
        pendingReload = null
    }

    private fun supersedePendingReload() {
        pendingReload?.superseded()
        pendingReload = null
    }

    private fun stopNavigation() {
        supersedePendingReload()
        val tourId = tripToStop(heldTourId, NavigationRuntime.state.value.plan, ActiveNavigationStore.get(this)) ?: return
        heldTourId = tourId
        val generation = navigationGeneration
        stopping = true
        locationUpdates.stop()
        val previousCleanup = cleanupJob
        ticker?.cancel()
        ticker = null
        val previousLoad = loadJob
        previousLoad?.cancel()
        val previousReroute = reroute
        previousReroute?.cancel()
        reroute = null
        engine = null
        NavigationRuntime.update {
            it.ofTrip(tourId) {
                copy(
                    instruction = NavigationMessageCopy.STOPPING,
                    isRunning = false,
                    isRerouting = false,
                    isPreparing = false,
                    errorMessage = null,
                    needsLocationPermission = false,
                )
            }
        }
        val pendingSave = progressSaveJob
        cleanupJob = serviceScope.launch {
            previousLoad?.join()
            previousReroute?.join()
            previousCleanup?.join()
            pendingSave?.join()
            if (generation != navigationGeneration) return@launch
            try {
                endTrip(tourId, generation)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                if (generation != navigationGeneration) return@launch
                NavigationRuntime.update {
                    it.ofTrip(tourId) { copy(instruction = "", errorMessage = NavigationMessageCopy.STOP_NOT_SAVED) }
                }
            } finally {
                if (generation == navigationGeneration) leaveForeground()
            }
        }
    }

    private fun finishCompletedNavigation(
        expectedGeneration: Long,
        waitForProgressSave: Boolean = true,
    ) {
        if (expectedGeneration != navigationGeneration) return
        stopping = true
        locationUpdates.stop()
        ticker?.cancel()
        ticker = null
        reroute?.cancel()
        reroute = null
        val previousCleanup = cleanupJob
        val pendingSave = progressSaveJob.takeIf { waitForProgressSave }
        cleanupJob = serviceScope.launch {
            previousCleanup?.join()
            pendingSave?.join()
            delay(2_000L)
            voice.letFinish()
            if (expectedGeneration != navigationGeneration) return@launch
            leaveForeground()
        }
    }

    private fun failAndStop(
        message: String,
        saveAsUnresolved: Boolean = false,
        expectedGeneration: Long = navigationGeneration,
        offersExternalMap: Boolean = false,
        needsLocationPermission: Boolean = false,
    ) {
        if (stopping || expectedGeneration != navigationGeneration) return
        stopping = true
        val currentPlan = plan
        val expectedProgress = currentPlan?.let { engine?.progress ?: NavigationRuntime.state.value.progressOf(it) }
        val progress = expectedProgress?.let { currentPlan.stoppedAt(it) }
        pendingReload?.failed()
        pendingReload = null
        locationUpdates.stop()
        ticker?.cancel()
        ticker = null
        val pendingReroute = reroute
        pendingReroute?.cancel()
        reroute = null
        engine = null
        val previousCleanup = cleanupJob
        val pendingSave = progressSaveJob
        NavigationRuntime.update { previous ->
            navigationRuntimeAfterFailure(previous, currentPlan, progress, message, needsLocationPermission)
                .copy(offersExternalMap = offersExternalMap)
        }
        cleanupJob = serviceScope.launch {
            previousCleanup?.join()
            pendingReroute?.join()
            pendingSave?.join()
            completeNavigationCleanup(
                expectedGeneration = expectedGeneration,
                currentGeneration = { navigationGeneration },
                persistRollback = {
                    if (currentPlan != null && expectedProgress != null && progress != null) {
                        runCatching {
                            if (saveAsUnresolved) {
                                container.tourRepository.saveUnresolvedProgressOnLatestPlan(
                                    currentPlan,
                                    expectedProgress,
                                    progress,
                                )
                            } else {
                                container.tourRepository.saveProgressOnLatestPlan(
                                    currentPlan,
                                    expectedProgress,
                                    progress,
                                )
                            }
                        }.onSuccess {
                            if (expectedGeneration == navigationGeneration) {
                                ActiveNavigationStore.clear(this@NavigationService, currentPlan.id)
                            }
                        }
                    }
                },
                stopService = ::leaveForeground,
            )
        }
    }

    private fun leaveForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    private fun stopAfterForegroundPromotionFailure(isAllowed: Boolean) {
        ++navigationGeneration
        stopping = true
        pendingReload?.failed()
        pendingReload = null
        locationUpdates.stop()
        ticker?.cancel()
        ticker = null
        loadJob?.cancel()
        reroute?.cancel()
        reroute = null
        engine = null
        val message = if (isAllowed) NavigationMessageCopy.REOPEN_APP else PermissionCopy.NAV_LOCATION
        NavigationRuntime.update {
            navigationRuntimeAfterForegroundPromotionFailure(it, message, needsLocationPermission = !isAllowed)
        }
        leaveForeground()
    }

    companion object {
        const val ACTION_START = "cn.anitabi.navigator.navigation.START"
        const val ACTION_STOP = "cn.anitabi.navigator.navigation.STOP"
        const val ACTION_MANUAL_ARRIVAL = "cn.anitabi.navigator.navigation.MANUAL_ARRIVAL"
        const val ACTION_LEAVE_STOP = "cn.anitabi.navigator.navigation.LEAVE_STOP"
        const val ACTION_REFRESH_TRANSIT = "cn.anitabi.navigator.navigation.REFRESH_TRANSIT"
        const val ACTION_RELOAD_TOUR = "cn.anitabi.navigator.navigation.RELOAD_TOUR"
        const val EXTRA_TOUR_ID = "tour_id"
        const val EXTRA_RESULT_RECEIVER = "result_receiver"
        const val EXTRA_RESULT_MESSAGE = "result_message"

        const val RESULT_RELOADED = 5
        const val RESULT_RELOAD_SUPERSEDED = 6
        const val RESULT_ERROR = -1
        internal const val CHANNEL_ID = "continuous_navigation"
        internal const val NOTIFICATION_ID = 1001
    }
}
