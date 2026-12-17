package cn.anitabi.navigator.navigation

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.ResultReceiver
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.MainActivity
import cn.anitabi.navigator.R
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.TransitRefreshPolicy
import cn.anitabi.navigator.core.navigation.afterRouteRefresh
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import java.time.OffsetDateTime
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class NavigationService : Service(), LocationListener, TextToSpeech.OnInitListener {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container by lazy { (application as AnitabiApplication).container }
    private val locationManager by lazy { getSystemService(Context.LOCATION_SERVICE) as LocationManager }
    private var plan: TourPlan? = null
    private var engine: NavigationEngine? = null
    private var loadingTourId: String? = null
    private var ticker: Job? = null
    private var loadJob: Job? = null
    private var reroute: Job? = null
    private var progressSaveJob: Job? = null
    private var cleanupJob: Job? = null
    private var lastSavedProgress: NavigationProgress? = null
    private var lastSpokenKey: String? = null
    private var lastTransitRefreshKey: String? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var stopping = false
    private var navigationGeneration = 0L

    private data class PendingReload(
        val tourId: String,
        val receiver: ResultReceiver,
    )

    private data class PersistedNavigationStop(
        val plan: TourPlan,
        val progress: NavigationProgress,
    )

    private var pendingReload: PendingReload? = null

    override fun onCreate() {
        super.onCreate()
        NavigationControlAvailability.ensureChannel(this)
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopNavigation()
            ACTION_MANUAL_ARRIVAL -> processUpdate(engine?.manualArrival())
            ACTION_REFRESH_TRANSIT -> refreshTransitRoute()
            ACTION_START -> startNavigation(intent.getStringExtra(EXTRA_TOUR_ID), startId)
            ACTION_RELOAD_TOUR -> reloadNavigation(intent, startId)
            else -> ActiveNavigationStore.get(this)?.let { startNavigation(it, startId) } ?: stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onLocationChanged(location: Location) {
        if (stopping) return
        val current = GeoPoint(location.latitude, location.longitude)
        val update = engine?.onLocation(current, System.currentTimeMillis()) ?: run {
            NavigationRuntime.update { it.copy(currentLocation = current) }
            return
        }
        val generation = navigationGeneration
        processUpdate(update, generation)
        if (update.requestReroute && reroute?.isActive != true) {
            reroute = serviceScope.launch { rerouteFrom(current, update.progress, generation) }
        }
    }

    @Deprecated("Required by LocationListener on Android 8")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
            ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onDestroy() {
        pendingReload?.receiver?.sendError("Navigation service stopped before the tour reloaded")
        pendingReload = null
        runCatching { locationManager.removeUpdates(this) }
        ticker?.cancel()
        loadJob?.cancel()
        reroute?.cancel()
        cleanupJob?.cancel()
        tts?.stop()
        tts?.shutdown()
        plan?.id?.let { container.tourRepository.clearRuntimeProgress(it) }
        NavigationRuntime.update { it.copy(isRunning = false, isRerouting = false) }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun reloadNavigation(intent: Intent, startId: Int) {
        val tourId = intent.getStringExtra(EXTRA_TOUR_ID)
        if (tourId.isNullOrBlank()) {
            intent.resultReceiver()?.sendError("Missing tour to reload")
            return
        }
        supersedePendingReload()
        intent.resultReceiver()?.let { receiver ->
            pendingReload = PendingReload(tourId, receiver)
        }
        startNavigation(tourId, startId, preservePendingReload = true)
    }

    private fun startNavigation(
        tourId: String?,
        startId: Int? = null,
        preservePendingReload: Boolean = false,
    ) {
        if (!preservePendingReload) supersedePendingReload()
        val activeTourId = tourId ?: ActiveNavigationStore.get(this)
        if (activeTourId == null) {
            failAndStop("没有可恢复的巡礼路线")
            return
        }
        if (!AndroidLocationProvider.hasLocationPermission(this)) {
            stopAfterForegroundPromotionFailure(
                message = "Location permission is required to resume navigation",
                startId = startId,
            )
            return
        }
        val promoted = tryLocationForegroundPromotion(
            promote = { startForeground(NOTIFICATION_ID, notification("正在恢复巡礼路线…")) },
            onFailure = {
                stopAfterForegroundPromotionFailure(
                    message = "Unable to start location navigation; open the app and retry",
                    startId = startId,
                )
            },
        )
        if (!promoted) return
        val generation = ++navigationGeneration
        stopping = false
        loadingTourId = activeTourId
        val previousCleanup = cleanupJob
        val previousLoad = loadJob
        previousLoad?.cancel()
        runCatching { locationManager.removeUpdates(this) }
        ticker?.cancel()
        ticker = null
        val previousReroute = reroute
        previousReroute?.cancel()
        reroute = null
        engine = null
        plan = null
        lastSavedProgress = null
        lastSpokenKey = null
        lastTransitRefreshKey = null
        val pendingSave = progressSaveJob
        loadJob = serviceScope.launch {
            previousLoad?.join()
            previousReroute?.join()
            previousCleanup?.join()
            pendingSave?.join()
            if (generation != navigationGeneration) return@launch
            loadAndStart(activeTourId, generation)
        }
    }

    private suspend fun loadAndStart(tourId: String?, generation: Long) {
        var routeRefreshRequired = false
        try {
            if (generation != navigationGeneration) return
            NavigationRuntime.update { it.copy(errorMessage = null) }
            runCatching { locationManager.removeUpdates(this) }
            val saved = tourId?.let { container.tourRepository.get(it) }
                ?: error("没有可恢复的巡礼路线")
            saved.routingError?.let { routingError -> error(storedRoutingErrorMessage(routingError)) }
            if (generation != navigationGeneration) return
            if (saved.progress?.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED)) {
                error("这条巡礼路线已经结束")
            }
            ActiveNavigationStore.set(this, saved.plan.id)
            var loadedPlan = saved.plan
            plan = loadedPlan
            val destinations = loadedPlan.legs.mapNotNull { it.destinationPointId }.toSet()
            val startPointIds = loadedPlan.orderedPoints
                .filter { it.id !in destinations && it.coordinate == loadedPlan.initialStart }
                .map { it.id }
                .toSet() + listOfNotNull(saved.storedTour.startPointId)
            var initialProgress = (saved.progress ?: NavigationProgress(tourId = loadedPlan.id)).let {
                it.copy(completedPointIds = it.completedPointIds + startPointIds)
            }
            if (saved.routeNeedsRefresh) {
                routeRefreshRequired = true
                NavigationRuntime.set(
                    NavigationRuntimeState(
                        plan = loadedPlan,
                        progress = initialProgress,
                        instruction = ROUTE_REFRESH_REQUIRED_MESSAGE,
                        errorMessage = ROUTE_REFRESH_REQUIRED_MESSAGE,
                    ),
                )
                val currentLocation = container.locationProvider.currentLocation()
                if (generation != navigationGeneration) return
                loadedPlan = container.tourPlanner.replanRemaining(
                    plan = loadedPlan,
                    currentLocation = currentLocation,
                    completedPointIds = initialProgress.completedPointIds,
                    currentTime = OffsetDateTime.now().toString(),
                )
                if (generation != navigationGeneration) return
                initialProgress = initialProgress.afterRouteRefresh(loadedPlan.legs.isNotEmpty())
                container.tourRepository.save(loadedPlan, initialProgress)
                if (generation != navigationGeneration) return
                routeRefreshRequired = false
                NavigationRuntime.update { it.copy(errorMessage = null) }
            }
            if (initialProgress.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED)) {
                error("这条巡礼路线已经结束")
            }
            container.tourRepository.noteRuntimeProgress(initialProgress)
            val loadedEngine = NavigationEngine(loadedPlan, initialProgress)
            plan = loadedPlan
            engine = loadedEngine
            val firstUpdate = if (initialProgress.state == NavigationState.PLANNED) {
                loadedEngine.start()
            } else {
                loadedEngine.onTick(System.currentTimeMillis())
            }
            lastSavedProgress = initialProgress
            processUpdate(firstUpdate, generation)
            if (generation != navigationGeneration) return
            startLocationUpdates()
            startTicker(generation)
            NavigationRestoreReceiver.cancelRestoreEntry(this)
            completePendingReload(generation, loadedPlan.id)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            failAndStop(
                if (routeRefreshRequired) {
                    ROUTE_REFRESH_REQUIRED_MESSAGE
                } else {
                    navigationFailureMessage(exception)
                },
                saveAsUnresolved = routeRefreshRequired,
                expectedGeneration = generation,
                offersExternalMap = routeRefreshRequired && isExternalMapFailure(exception),
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (!AndroidLocationProvider.hasLocationPermission(this)) {
            throw MissingLocationPermissionException()
        }
        var requested = false
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).forEach { provider ->
            if (locationManager.isProviderEnabled(provider)) {
                locationManager.requestLocationUpdates(
                    provider,
                    LOCATION_INTERVAL_MILLIS,
                    LOCATION_MIN_DISTANCE_METERS,
                    this,
                    Looper.getMainLooper(),
                )
                requested = true
            }
        }
        if (!requested) throw LocationUnavailableException("No location provider is enabled")
    }

    private fun startTicker(generation: Long) {
        ticker?.cancel()
        ticker = serviceScope.launch {
            while (isActive && generation == navigationGeneration) {
                delay(1_000L)
                processUpdate(engine?.onTick(System.currentTimeMillis()), generation)
            }
        }
    }

    private fun processUpdate(update: NavigationUpdate?, expectedGeneration: Long = navigationGeneration) {
        if (stopping || expectedGeneration != navigationGeneration || update == null) return
        val currentPlan = plan ?: return
        container.tourRepository.noteRuntimeProgress(update.progress)
        val displayedText = update.spokenText()
        NavigationRuntime.set(
            NavigationRuntimeState(
                plan = currentPlan,
                progress = update.progress,
                currentLocation = update.currentLocation ?: NavigationRuntime.state.value.currentLocation,
                instruction = displayedText,
                remainingDistanceMeters = update.remainingDistanceMeters,
                isRunning = update.progress.state !in setOf(NavigationState.COMPLETED, NavigationState.ENDED),
                isRerouting = reroute?.isActive == true,
                errorMessage = NavigationRuntime.state.value.errorMessage,
            ),
        )
        if (update.progress != lastSavedProgress) {
            val expectedProgress = lastSavedProgress ?: return
            lastSavedProgress = update.progress
            val previousSave = progressSaveJob
            progressSaveJob = serviceScope.launch {
                previousSave?.join()
                if (expectedGeneration != navigationGeneration) return@launch
                val committed = try {
                    container.tourRepository.saveProgressResultOnLatestPlan(
                        basePlan = currentPlan,
                        expectedProgress = expectedProgress,
                        updatedProgress = update.progress,
                    )
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: ConcurrentTourUpdateException) {
                    if (expectedGeneration == navigationGeneration && !stopping) {
                        startNavigation(currentPlan.id, preservePendingReload = true)
                    }
                    return@launch
                } catch (_: Exception) {
                    if (expectedGeneration == navigationGeneration && !stopping) {
                        stopAfterProgressPersistenceFailure(
                            currentPlan = currentPlan,
                            expectedProgress = expectedProgress,
                            expectedGeneration = expectedGeneration,
                        )
                    }
                    return@launch
                }
                finishPersistedTerminalIfCurrent(
                    persistedPlan = committed.plan,
                    persistedProgress = committed.progress,
                    expectedGeneration = expectedGeneration,
                )
            }
        }
        updateNotification(displayedText)
        speak(displayedText, update.announcementKey)
        refreshTransitWhenNeeded(update, expectedGeneration)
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
        runCatching { locationManager.removeUpdates(this) }
        ticker?.cancel()
        ticker = null
        reroute?.cancel()
        reroute = null
        engine = null
        NavigationRuntime.update {
            it.copy(
                plan = currentPlan,
                progress = expectedProgress,
                instruction = PROGRESS_SAVE_FAILED_MESSAGE,
                isRunning = false,
                isRerouting = false,
                errorMessage = PROGRESS_SAVE_FAILED_MESSAGE,
            )
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private suspend fun rerouteFrom(
        location: GeoPoint,
        progress: NavigationProgress,
        expectedGeneration: Long,
    ) {
        progressSaveJob?.join()
        if (expectedGeneration != navigationGeneration) return
        val oldPlan = plan ?: return
        NavigationRuntime.update { it.copy(isRerouting = true, errorMessage = null) }
        var persistedTerminal: Pair<TourPlan, NavigationProgress>? = null
        try {
            val updatedPlan = container.tourPlanner.replanRemaining(
                plan = oldPlan,
                currentLocation = location,
                completedPointIds = progress.completedPointIds,
                currentTime = OffsetDateTime.now().toString(),
            )
            if (expectedGeneration != navigationGeneration) return
            val updatedProgress = progress.copy(
                legIndex = 0,
                stepIndex = 0,
                state = if (updatedPlan.legs.isEmpty()) NavigationState.COMPLETED else NavigationState.NAVIGATING,
                offRouteSinceEpochMillis = null,
            )
            progressSaveJob?.join()
            if (
                expectedGeneration != navigationGeneration ||
                stopping ||
                engine?.progress != progress
            ) return
            val saved = container.tourRepository.saveActiveEditIfCurrent(
                expectedPlan = oldPlan,
                expectedProgress = progress,
                updatedPlan = updatedPlan,
                updatedProgress = updatedProgress,
            )
            if (
                !saved || expectedGeneration != navigationGeneration ||
                stopping || engine?.progress != progress
            ) return
            container.tourRepository.noteRuntimeProgress(updatedProgress)
            plan = updatedPlan
            engine = NavigationEngine(updatedPlan, updatedProgress)
            lastSavedProgress = updatedProgress
            if (expectedGeneration != navigationGeneration) return
            processUpdate(engine?.onTick(System.currentTimeMillis()), expectedGeneration)
            if (updatedProgress.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED)) {
                persistedTerminal = updatedPlan to updatedProgress
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (expectedGeneration == navigationGeneration) {
                NavigationRuntime.update {
                    it.copy(isRerouting = false, errorMessage = "路线重算失败，已继续使用原路线")
                }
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
        val location = update.currentLocation
            ?: NavigationRuntime.state.value.currentLocation
            ?: currentLeg?.to
            ?: return
        reroute = serviceScope.launch { rerouteFrom(location, update.progress, expectedGeneration) }
    }

    private fun refreshTransitRoute() {
        val generation = navigationGeneration
        val currentPlan = plan ?: return
        val progress = engine?.progress ?: return
        if (currentPlan.mode != TravelMode.TRANSIT || reroute?.isActive == true) return
        val location = NavigationRuntime.state.value.currentLocation
            ?: currentPlan.legs.getOrNull(progress.legIndex)?.from
            ?: return
        reroute = serviceScope.launch { rerouteFrom(location, progress, generation) }
    }

    private fun completePendingReload(expectedGeneration: Long, tourId: String) {
        if (expectedGeneration != navigationGeneration) return
        val request = pendingReload ?: return
        if (request.tourId != tourId) {
            supersedePendingReload()
            return
        }
        val runtime = NavigationRuntime.state.value
        if (runtime.plan?.id != tourId || !runtime.isRunning) {
            request.receiver.sendError("The reloaded navigation is not active")
        } else {
            request.receiver.send(RESULT_RELOADED, Bundle.EMPTY)
        }
        pendingReload = null
    }

    private fun supersedePendingReload() {
        pendingReload?.receiver?.send(RESULT_RELOAD_SUPERSEDED, Bundle.EMPTY)
        pendingReload = null
    }

    private fun stopNavigation() {
        supersedePendingReload()
        val generation = navigationGeneration
        stopping = true
        val currentPlan = plan
        val expectedProgress = engine?.progress
            ?: currentPlan?.let { loadedPlan ->
                NavigationRuntime.state.value.progress?.takeIf { it.tourId == loadedPlan.id }
            }
        val activeTourId = currentPlan?.id ?: loadingTourId ?: ActiveNavigationStore.get(this)
        runCatching { locationManager.removeUpdates(this) }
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
            it.copy(
                progress = expectedProgress ?: it.progress,
                instruction = "正在保存暂停状态…",
                isRunning = false,
                isRerouting = false,
            )
        }
        val pendingSave = progressSaveJob
        cleanupJob = serviceScope.launch {
            previousLoad?.join()
            previousReroute?.join()
            previousCleanup?.join()
            pendingSave?.join()
            if (generation != navigationGeneration) return@launch
            try {
                val persisted = activeTourId?.let { persistStoppedNavigation(it) }
                    ?: error("没有可暂停的巡礼路线")
                if (generation != navigationGeneration) return@launch
                ActiveNavigationStore.clear(this@NavigationService, persisted.plan.id)
                container.tourRepository.clearRuntimeProgress(persisted.plan.id, persisted.progress)
                plan = persisted.plan
                lastSavedProgress = persisted.progress
                NavigationRuntime.set(
                    NavigationRuntimeState(
                        plan = persisted.plan,
                        progress = persisted.progress,
                        currentLocation = NavigationRuntime.state.value.currentLocation,
                        instruction = "导航已暂停，可从路线预览再次开始",
                        isRunning = false,
                    ),
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                if (generation == navigationGeneration) {
                    val latest = activeTourId?.let { runCatching { container.tourRepository.get(it) }.getOrNull() }
                    latest?.progress?.let(container.tourRepository::noteRuntimeProgress)
                    NavigationRuntime.update {
                        it.copy(
                            plan = latest?.plan ?: currentPlan ?: it.plan,
                            progress = latest?.progress ?: expectedProgress ?: it.progress,
                            instruction = STOP_SAVE_FAILED_MESSAGE,
                            isRunning = false,
                            isRerouting = false,
                            errorMessage = STOP_SAVE_FAILED_MESSAGE,
                        )
                    }
                }
            } finally {
                if (generation == navigationGeneration) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private suspend fun persistStoppedNavigation(tourId: String): PersistedNavigationStop {
        var saved = container.tourRepository.get(tourId) ?: throw ConcurrentTourUpdateException()
        repeat(2) {
            val latestProgress = saved.progress ?: throw ConcurrentTourUpdateException()
            if (latestProgress.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED)) {
                return PersistedNavigationStop(saved.plan, latestProgress)
            }
            val stoppedProgress = resumableProgressAfterFailure(latestProgress)
                ?: throw ConcurrentTourUpdateException()
            if (stoppedProgress == latestProgress) {
                container.tourRepository.noteRuntimeProgress(latestProgress)
                return PersistedNavigationStop(saved.plan, latestProgress)
            }
            container.tourRepository.noteRuntimeProgress(stoppedProgress)
            if (
                container.tourRepository.saveActiveEditIfCurrent(
                    expectedPlan = saved.plan,
                    expectedProgress = latestProgress,
                    updatedPlan = saved.plan,
                    updatedProgress = stoppedProgress,
                )
            ) {
                return PersistedNavigationStop(saved.plan, stoppedProgress)
            }
            saved = container.tourRepository.get(tourId) ?: throw ConcurrentTourUpdateException()
        }
        throw ConcurrentTourUpdateException()
    }

    private fun finishCompletedNavigation(
        expectedGeneration: Long,
        waitForProgressSave: Boolean = true,
    ) {
        if (expectedGeneration != navigationGeneration) return
        stopping = true
        runCatching { locationManager.removeUpdates(this) }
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
            if (expectedGeneration != navigationGeneration) return@launch
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun failAndStop(
        message: String,
        saveAsUnresolved: Boolean = false,
        expectedGeneration: Long = navigationGeneration,
        offersExternalMap: Boolean = false,
    ) {
        if (stopping || expectedGeneration != navigationGeneration) return
        stopping = true
        val currentPlan = plan
        val expectedProgress = currentPlan?.let { loadedPlan ->
            engine?.progress
                ?: NavigationRuntime.state.value.progress?.takeIf { it.tourId == loadedPlan.id }
        }
        val progress = currentPlan?.let { resumableProgressAfterFailure(expectedProgress) }
        pendingReload?.receiver?.sendError(message)
        pendingReload = null
        runCatching { locationManager.removeUpdates(this) }
        ticker?.cancel()
        ticker = null
        val pendingReroute = reroute
        pendingReroute?.cancel()
        reroute = null
        engine = null
        val previousCleanup = cleanupJob
        val pendingSave = progressSaveJob
        NavigationRuntime.update { previous ->
            navigationRuntimeAfterFailure(previous, currentPlan, progress, message).copy(offersExternalMap = offersExternalMap)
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
                stopService = {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                },
            )
        }
    }

    private fun NavigationUpdate.spokenText(): String = when (progress.state) {
        NavigationState.PLANNED -> "准备开始巡礼"
        NavigationState.NAVIGATING -> instruction
        NavigationState.ARRIVING -> if (targetPointId == null && plan?.mode == TravelMode.TRANSIT) {
            "即将到达本段终点，请准备下车或换乘"
        } else {
            "已到达当前巡礼点"
        }
        NavigationState.DWELLING -> "已到达，开始停留"
        NavigationState.NEXT_STOP -> if (targetPointId == null && plan?.mode == TravelMode.TRANSIT) {
            "继续下一换乘段"
        } else {
            "准备前往下一站"
        }
        NavigationState.COMPLETED -> "巡礼路线已完成"
        NavigationState.ENDED -> "巡礼行程已结束"
    }

    private fun speak(text: String, key: String) {
        if (!ttsReady || key == lastSpokenKey) return
        lastSpokenKey = key
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "navigation-$key")
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val openIntent = userVisibleActivityPendingIntent(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_navigation_notification)
            .setContentTitle("巡礼手帳 · 连续导航")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(navigationNotificationCategory())

        if (plan != null) {
            builder.addAction(0, "结束", servicePendingIntent(1, ACTION_STOP))
        }
        return builder.build()
    }

    private fun stopAfterForegroundPromotionFailure(message: String, startId: Int?) {
        ++navigationGeneration
        stopping = true
        pendingReload?.receiver?.sendError(message)
        pendingReload = null
        runCatching { locationManager.removeUpdates(this) }
        ticker?.cancel()
        ticker = null
        loadJob?.cancel()
        reroute?.cancel()
        reroute = null
        engine = null
        NavigationRuntime.update { navigationRuntimeAfterForegroundPromotionFailure(it, message) }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        if (startId == null) stopSelf() else stopSelf(startId)
    }

    private fun servicePendingIntent(requestCode: Int, action: String): PendingIntent = PendingIntent.getService(
        this,
        requestCode,
        Intent(this, NavigationService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ACTION_START = "cn.anitabi.navigator.navigation.START"
        const val ACTION_STOP = "cn.anitabi.navigator.navigation.STOP"
        const val ACTION_MANUAL_ARRIVAL = "cn.anitabi.navigator.navigation.MANUAL_ARRIVAL"
        const val ACTION_REFRESH_TRANSIT = "cn.anitabi.navigator.navigation.REFRESH_TRANSIT"
        const val ACTION_RELOAD_TOUR = "cn.anitabi.navigator.navigation.RELOAD_TOUR"
        const val EXTRA_TOUR_ID = "tour_id"
        const val EXTRA_RESULT_RECEIVER = "result_receiver"
        const val EXTRA_RESULT_MESSAGE = "result_message"

        const val RESULT_RELOADED = 5
        const val RESULT_RELOAD_SUPERSEDED = 6
        const val RESULT_ERROR = -1
        private const val ROUTE_REFRESH_REQUIRED_MESSAGE =
            "路线暂时无法刷新，请联网后重试；行程顺序和导航进度已保留"
        private const val LOCATION_INTERVAL_MILLIS = 2_000L
        private const val LOCATION_MIN_DISTANCE_METERS = 2f
        private const val PROGRESS_SAVE_FAILED_MESSAGE =
            "导航进度保存失败，已停止导航；恢复入口仍保留，请重试"
        private const val STOP_SAVE_FAILED_MESSAGE =
            "无法保存暂停状态，导航已停止；恢复入口仍保留，请重试"
        internal const val CHANNEL_ID = "continuous_navigation"
        private const val NOTIFICATION_ID = 1001
    }
}

internal fun shouldFinalizePersistedTerminalNavigation(
    persistedPlan: TourPlan,
    persistedProgress: NavigationProgress,
    expectedGeneration: Long,
    currentGeneration: Long,
    stopping: Boolean,
    currentPlan: TourPlan?,
    currentProgress: NavigationProgress?,
): Boolean =
    persistedProgress.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED) &&
        expectedGeneration == currentGeneration &&
        !stopping &&
        currentPlan == persistedPlan &&
        currentProgress == persistedProgress

@Suppress("DEPRECATION")
private fun Intent.resultReceiver(): ResultReceiver? =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(NavigationService.EXTRA_RESULT_RECEIVER, ResultReceiver::class.java)
    } else {
        getParcelableExtra(NavigationService.EXTRA_RESULT_RECEIVER)
    }

private fun ResultReceiver.sendError(message: String) {
    send(
        NavigationService.RESULT_ERROR,
        Bundle().apply { putString(NavigationService.EXTRA_RESULT_MESSAGE, message) },
    )
}

internal fun tryLocationForegroundPromotion(
    promote: () -> Unit,
    onFailure: (RuntimeException) -> Unit,
): Boolean = try {
    promote()
    true
} catch (exception: RuntimeException) {
    onFailure(exception)
    false
}

internal fun resumableProgressAfterFailure(progress: NavigationProgress?): NavigationProgress? =
    progress?.takeUnless { it.state in setOf(NavigationState.COMPLETED, NavigationState.ENDED) }?.copy(
        state = NavigationState.PLANNED,
        dwellingUntilEpochMillis = null,
        offRouteSinceEpochMillis = null,
    )

internal fun resumableProgressForTourAfterFailure(
    tourId: String,
    engineProgress: NavigationProgress?,
    runtimeProgress: NavigationProgress?,
): NavigationProgress? = resumableProgressAfterFailure(
    engineProgress?.takeIf { it.tourId == tourId }
        ?: runtimeProgress?.takeIf { it.tourId == tourId },
)

internal fun navigationRuntimeAfterFailure(
    previous: NavigationRuntimeState,
    currentPlan: TourPlan?,
    progress: NavigationProgress?,
    message: String,
): NavigationRuntimeState = previous.copy(
    plan = currentPlan ?: previous.plan,
    progress = if (currentPlan != null) progress else previous.progress,
    instruction = "导航未开始，请返回路线预览后重试",
    isRunning = false,
    isRerouting = false,
    errorMessage = message,
)

internal fun navigationRuntimeAfterForegroundPromotionFailure(
    previous: NavigationRuntimeState,
    message: String,
): NavigationRuntimeState = previous.copy(
    instruction = "导航已暂停，请打开应用重试",
    isRunning = false,
    isRerouting = false,
    errorMessage = message,
)

internal suspend fun completeNavigationCleanup(
    expectedGeneration: Long,
    currentGeneration: () -> Long,
    persistRollback: suspend () -> Unit,
    stopService: () -> Unit,
) {
    try {
        persistRollback()
    } finally {
        if (expectedGeneration == currentGeneration()) stopService()
    }
}

internal fun navigationFailureMessage(throwable: Throwable): String = when (throwable) {
    is ApiException.QuotaExhausted -> "大家共用的路线查询次数用完了，暂时无法开始；最晚下个月初恢复，不会产生费用"
    is ApiException.RateLimited -> "请求过于频繁，请稍后再试"
    is ApiException.Unauthenticated -> "匿名连接失败，请检查网络后重试"
    is ApiException.InvalidArgument -> "路线请求参数无效，请返回重新生成路线"
    is ApiException.NoRoute, is ApiException.NotFound -> "未找到可用路线，请返回重新生成"
    is ApiException.UpstreamUnavailable -> "路线服务暂时不可用，请稍后再试"
    is ApiException.BackendUnavailable, is ApiException.Server ->
        "路线服务暂时不可用；行程和导航进度仍保留在本机"
    is ApiException.Network -> "无法连接路线服务，请检查网络后重试"
    is ApiException.InvalidResponse -> "路线服务返回了无法识别的数据"
    is ApiException.InvalidCredentials, is ApiException.Forbidden, is ApiException.Http ->
        "路线请求失败，请稍后再试"
    is MissingLocationPermissionException -> "需要定位权限才能开始导航"
    is LocationUnavailableException -> "暂时无法取得当前位置，请检查系统定位开关"
    else -> throwable.message ?: "无法开始连续导航"
}
