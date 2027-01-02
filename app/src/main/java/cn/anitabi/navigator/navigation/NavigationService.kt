package cn.anitabi.navigator.navigation

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.ConnectionChange
import cn.anitabi.navigator.core.navigation.ConnectionRisk
import cn.anitabi.navigator.core.navigation.LiveLooks
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.RefreshLooks
import cn.anitabi.navigator.core.navigation.RefreshOccasion
import cn.anitabi.navigator.core.navigation.TransitRefreshPolicy
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.isRouteUsedUp
import cn.anitabi.navigator.core.navigation.stageOf
import cn.anitabi.navigator.core.navigation.stillWantsRoute
import cn.anitabi.navigator.core.navigation.wayFrom
import cn.anitabi.navigator.core.navigation.withUnseenStartOf
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.core.routing.sameServiceAs
import cn.anitabi.navigator.data.network.isPhoneOffline
import cn.anitabi.navigator.data.repository.ProgressCommitResult
import cn.anitabi.navigator.data.repository.progressWithStart
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.navigation.PlaceClock
import cn.anitabi.navigator.ui.navigation.placeZone
import cn.anitabi.navigator.ui.navigation.withRideZones
import cn.anitabi.navigator.ui.planner.PlanningClock
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NavigationService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container by lazy { (application as AnitabiApplication).container }
    private val planningClock by lazy { PlanningClock(Clock.systemDefaultZone(), container.territoryClassifier::classify) }
    private val locationUpdates by lazy { NavigationLocationUpdates(this, ::onFix) }

    /** "结束" comes to lie where "去下一站" was, and would end the trip with the second of two quick taps. */
    private val noticeRest = TapRest()
    private val notices = NoticeBoard<NavigationNotice> { notice ->
        noticeRest.show(notice.buttons, SystemClock.uptimeMillis())
        notificationManager().notify(NOTIFICATION_ID, navigationNotification(this, notice))
    }
    private var plan: TourPlan? = null
    private var engine: NavigationEngine? = null

    /** The trip this service was last told to guide or to stop. */
    private var heldTourId: String? = null
    private var ticker: Job? = null
    private var loadJob: Job? = null
    private var reroute: Job? = null
    private var liveLook: Job? = null
    private var progressSaveJob: Job? = null
    private var cleanupJob: Job? = null
    private var lastSavedProgress: NavigationProgress? = null

    /** What a new transit route was already asked for. */
    private var refreshLooks = RefreshLooks()
    private var connectionRisk = ConnectionRisk()
    private var connectionNotice: String? = null
    private var noticeUntil = 0L

    /** How often the ride ahead was asked about, to know whether it is late. */
    private var liveLooks = LiveLooks()

    /** How far the trip was when it was loaded, counted by the route of [plan]. What the screen shows can go by an older one. */
    private var loadedProgress: NavigationProgress? = null

    /** How many steps in a row were refused because the trip had changed. */
    private var refusedSteps = 0

    /** Where the trip was when the route could last not be planned again, until that no longer matters. */
    private var failedReroute: NavigationProgress? = null
    private var offerMapAfterFailure = false

    /** Whether the rides of the trip are gone, and no others were found so far. */
    private var hasOldTimes = false
    private lateinit var voice: NavigationVoice
    private val feedback by lazy { TripFeedback(this) }
    private val surfaces by lazy { GuidanceSurfaces(this, serviceScope) }
    private var stopping = false
    private var navigationGeneration = 0L

    /** The newest command. Stopping by it leaves the service up when another one is already on its way. */
    private var lastStartId = 0

    private var pendingReload: PendingReload? = null

    override fun onCreate() {
        super.onCreate()
        NavigationControlAvailability.ensureChannel(this)
        val haptics = NavigationHaptics(this)
        voice = NavigationVoice(PhoneSpeech(this), vibrate = haptics::play, stopPulse = haptics::stop,
            isOn = container.appSettingsStore::isVoiceGuidanceOn)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (isMeant(intent)) follow(intent)
        // Nothing to go on with, or a button that was still on screen after its trip had ended.
        if (isIdle) stopSelf(lastStartId)
        return START_STICKY
    }

    private fun follow(command: Intent?) {
        when (command?.action) {
            ACTION_STOP -> stopNavigation()
            ACTION_MANUAL_ARRIVAL -> {
                val active = engine ?: return
                if (command.hasExtra(EXTRA_ARRIVAL_LEG) &&
                    (command.getIntExtra(EXTRA_ARRIVAL_LEG, -1) != active.progress.legIndex ||
                        command.getStringExtra(EXTRA_TOUR_ID) != active.progress.tourId)) return
                processUpdate(active.manualArrival())
            }
            ACTION_LEAVE_STOP -> processUpdate(engine?.leaveStop())
            ACTION_REFRESH_TRANSIT -> refreshTransitRoute()
            ACTION_CONFIRM_RIDE -> if (!stopping && engine != null) {
                val key = command.getStringExtra(EXTRA_RIDE) ?: return
                if (feedback.confirm(key, command.getIntExtra(EXTRA_STOP_INDEX, -1))) {
                    val time = System.currentTimeMillis()
                    engine?.confirmCurrentRide(time)
                    processUpdate(engine?.onTick(time, holdsTimetable = true))
                }
            }
            ACTION_REPEAT -> if (!stopping && engine != null) voice.replay(NavigationRuntime.state.value.instruction)
            ACTION_START -> startNavigation(command.getStringExtra(EXTRA_TOUR_ID))
            ACTION_RELOAD_TOUR -> reloadNavigation(command)
            else -> ActiveNavigationStore.get(this)?.let(::startNavigation)
        }
    }

    /** False for a tap on a button of the notification that lay somewhere else, or was not there, a moment ago. */
    private fun isMeant(command: Intent?): Boolean =
        command?.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false) != true || noticeRest.isOver(SystemClock.uptimeMillis())

    private val isIdle: Boolean
        get() = engine == null && loadJob?.isActive != true && cleanupJob?.isActive != true

    override fun onBind(intent: Intent?): IBinder? = null

    /** The engine decides what a fix is exact enough for; only a precise one can ask for a new route. */
    private fun onFix(fix: NavigationFix) {
        if (stopping) return
        val update = engine?.onLocation(fix.coordinate, System.currentTimeMillis(), fix.accuracyMeters) ?: run {
            NavigationRuntime.update { it.withFix(fix.coordinate, fix.accuracyMeters) }
            return
        }
        container.liveLocation.trace.guided(isUsed = update.currentLocation != null)
        val generation = navigationGeneration
        processUpdate(update, generation)
        if (update.requestReroute && !NavigationRuntime.state.value.offersExternalMap) startReroute(fix.coordinate, update.progress, generation)
    }

    /** Looks for another route from [location]; one at a time. */
    private fun startReroute(
        location: GeoPoint,
        progress: NavigationProgress,
        generation: Long,
        change: ConnectionChange? = null,
    ) {
        val previous = reroute
        if (previous?.isActive == true) return
        reroute = serviceScope.launch {
            previous?.join()
            // Times that are just being stored would make this route one for a trip that has changed.
            liveLook?.cancelAndJoin()
            rerouteFrom(location, progress, generation, change)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        surfaces.reflow()
    }

    override fun onDestroy() {
        // What is just being saved is saved to its end, and then finds no service left to go on with.
        ++navigationGeneration
        pendingReload?.failed()
        pendingReload = null
        stopGuiding()
        loadJob?.cancel()
        cleanupJob?.cancel()
        voice.close()
        heldTourId?.let { container.tourRepository.clearRuntimeProgress(it) }
        NavigationRuntime.update { navigationRuntimeAfterServiceEnded(it, heldTourId) }
        serviceScope.cancel()
        // It would go on telling the way of a trip that nobody follows any more.
        notificationManager().cancel(NOTIFICATION_ID)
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
        // A trip that only takes in a change keeps the rides it had, and with them times that no longer hold.
        val isSameTrip = preservePendingReload && heldTourId == activeTourId
        hasOldTimes = hasOldTimes && isSameTrip
        if (!isSameTrip) refusedSteps = 0
        // The change would end the look for new rides, and nothing on the way asks for them again.
        val isRouteAwaited = isSameTrip && reroute?.isActive == true
        heldTourId = activeTourId
        // A trip that only takes in a change goes on meanwhile.
        NavigationRuntime.update { it.copy(isPreparing = !it.isRunning).withMessage(null) }
        val previousCleanup = cleanupJob
        val previousLoad = loadJob
        previousLoad?.cancel()
        val engineBefore = engine.takeIf { isSameTrip }
        val previousReroute = stopGuiding()
        plan = null
        lastSavedProgress = null
        if (isSameTrip) voice.takeNewPlan() else {
            feedback.reset()
            voice.startOver()
        }
        refreshLooks = RefreshLooks()
        connectionRisk = ConnectionRisk()
        connectionNotice = null
        liveLooks = LiveLooks()
        failedReroute = null
        val pendingSave = progressSaveJob
        loadJob = serviceScope.launch {
            previousLoad?.join()
            previousReroute?.join()
            previousCleanup?.join()
            pendingSave?.join()
            if (generation != navigationGeneration) return@launch
            putAwayOtherTrips(container.tourRepository, activeTourId)
            loadAndStart(activeTourId, generation, engineBefore)
            if (isRouteAwaited && generation == navigationGeneration) refreshTransitRoute()
        }
    }

    /**
     * From here on nothing moves the trip on: no position, no second that goes by and no new route.
     * Returns the look for a route that was still under way, for whoever has to wait for its end.
     */
    private fun stopGuiding(): Job? {
        surfaces.clear()
        locationUpdates.stop()
        ticker?.cancel()
        ticker = null
        engine = null
        liveLook?.cancel()
        val pendingReroute = reroute
        pendingReroute?.cancel()
        reroute = null
        return pendingReroute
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
                noticeRest.show(notice.buttons, SystemClock.uptimeMillis())
                notices.isUp(notice)
                serviceScope.launch { notices.uncoverNewer(notice) }
            },
            onFailure = { stopAfterForegroundPromotionFailure(isAllowed) },
        )
        // Before Android 14 it gets there without the permission as well, only no position would ever come.
        if (isPromoted && !isAllowed) stopAfterForegroundPromotionFailure(isAllowed = false)
        return isPromoted && isAllowed
    }

    private suspend fun loadAndStart(tourId: String, generation: Long, engineBefore: NavigationEngine?) {
        try {
            if (generation != navigationGeneration) return
            // How far the last run of this trip was is saved by now, and that is what it goes on from.
            container.tourRepository.clearRuntimeProgress(tourId)
            val saved = requireGuidable(container.tourRepository.get(tourId))
            if (generation != navigationGeneration) return
            ActiveNavigationStore.set(this, saved.plan.id)
            plan = saved.plan
            loadedProgress = saved.progressWithStart
            val ready = container.tourRepository.readyToGuide(saved, hasOldTimes = hasOldTimes, planRest = ::planRemaining)
            if (generation != navigationGeneration) return
            if (ready == null) return showWithoutGuidance(tourId, generation)
            beginGuidance(ready, generation, engineBefore)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            failAndStop(
                navigationFailureMessage(exception, isPhoneOffline(this)),
                expectedGeneration = generation,
                offersExternalMap = isExternalMapFailure(exception),
                needs = tripNeedOf(exception),
            )
        }
    }

    private fun beginGuidance(trip: TripToGuide, generation: Long, engineBefore: NavigationEngine?) {
        // Without the location nobody sets out: nothing is said, and no step of the trip is saved.
        AndroidLocationProvider(this).requireLocatable()
        val progress = trip.progress
        container.tourRepository.noteRuntimeProgress(progress)
        val loadedEngine = NavigationEngine(trip.plan, progress, trip.hasOldTimes)
        engineBefore?.let(loadedEngine::takeOverFrom)
        plan = trip.plan
        engine = loadedEngine
        val firstUpdate = if (progress.state == NavigationState.PLANNED) {
            loadedEngine.start()
        } else {
            loadedEngine.onTick(System.currentTimeMillis())
        }
        lastSavedProgress = progress
        hasOldTimes = trip.hasOldTimes
        offerMapAfterFailure = false
        failedReroute = firstUpdate.progress.takeIf { hasOldTimes }
        processUpdate(firstUpdate, generation)
        if (generation != navigationGeneration) return
        locationUpdates.start()
        startTicker(generation)
        NavigationRestoreReceiver.cancelRestoreEntry(this)
        completePendingReload(generation, trip.plan.id)
    }

    /** There is nothing to lead to, so the trip is shown as it is stored: finished, or not at all when it was deleted. */
    private suspend fun showWithoutGuidance(tourId: String, generation: Long) {
        if (!storingStep { endTrip(tourId, generation) }) return
        stopping = true
        completePendingReload(generation, tourId)
        leaveForeground()
    }

    /** Stores the trip as ended and shows it so. False when a newer command has come meanwhile. */
    private suspend fun endTrip(tourId: String, generation: Long): Boolean {
        val ended = container.tourRepository.stopTrip(tourId)
        if (generation != navigationGeneration) return false
        showEndedTrip(this, tourId, ended)
        return true
    }

    private suspend fun planRemaining(plan: TourPlan, progress: NavigationProgress): TourPlan = planRemainingRoute(
        plan = plan,
        completedPointIds = progress.completedPointIds,
        planner = container.tourPlanner,
        clock = planningClock,
        isOffline = { isPhoneOffline(this) },
        locate = container.locationProvider::currentLocation,
        say = { words ->
            // A trip deleted meanwhile is on no screen any more, and is not brought back to one.
            NavigationRuntime.update { if (it.isInHand) navigationRuntimeWhilePreparing(it, plan, progress, words) else it }
            notices.show(preparingNotice(NavigationRuntime.state.value))
        },
    )

    private fun startTicker(generation: Long) {
        ticker?.cancel()
        ticker = serviceScope.launch {
            while (isActive && generation == navigationGeneration) {
                delay(TICK_MILLIS)
                locationUpdates.takeUpExactLocation()
                val update = engine?.onTick(System.currentTimeMillis(), holdsTimetable = reroute?.isActive == true)
                processUpdate(update, generation)
            }
        }
    }

    private fun processUpdate(raw: NavigationUpdate?, expectedGeneration: Long = navigationGeneration) {
        if (stopping || expectedGeneration != navigationGeneration || raw == null) return
        val currentPlan = plan ?: return
        val now = System.currentTimeMillis()
        val prompt = feedback.read(currentPlan, raw, now)
        val update = if (prompt.ride?.position?.onBoard == true && raw.boarding != Boarding.ABOARD) {
            engine?.confirmCurrentRide(now)
            raw.copy(boarding = Boarding.ABOARD)
        } else raw
        if (endsLook(currentPlan, lastSavedProgress, update)) reroute?.cancel()
        hasOldTimes = update.hasOldTimes
        container.tourRepository.noteRuntimeProgress(update.progress)
        val sentence = prompt.sentence
        failedReroute = failedReroute?.takeIf { isStillWithoutNewRoute(currentPlan, it, update.progress) }
        val isRerouting = reroute?.isActive == true
        val predicted = if (currentPlan.mode == TravelMode.TRANSIT &&
            (update.currentLocation != null || update.isLocationLost || update.boarding == Boarding.ABOARD ||
                update.progress.state != NavigationState.NAVIGATING)
        ) {
            connectionRisk.check(currentPlan, update, now)
        } else null
        val state = navigationRuntimeWhileGuiding(
            previous = NavigationRuntime.state.value,
            plan = currentPlan,
            update = update,
            sentence = sentence,
            isRerouting = isRerouting,
            problem = failedReroute?.let { rerouteFailedWords(currentPlan, it) },
            isExactLocationMissing = !AndroidLocationProvider.hasFineLocationPermission(this),
        ).copy(
            offersExternalMap = failedReroute != null && offerMapAfterFailure && !update.progress.isOver,
            rideProgress = prompt.ride?.position,
            rideKey = prompt.ride?.key,
            guidance = if (isRerouting && currentPlan.mode != TravelMode.TRANSIT) null else prompt.change?.guidance ?: update.guidance,
            connectionNotice = when {
            update.progress.isOver || currentPlan.mode != TravelMode.TRANSIT -> null
            now < noticeUntil -> connectionNotice
            connectionRisk.warning -> "可能赶不上这班车，请留意发车时间"
            else -> null
        })
        NavigationRuntime.set(state)
        if (update.progress != lastSavedProgress) {
            saveStep(currentPlan, from = lastSavedProgress ?: return, to = update.progress, expectedGeneration)
        }
        showNotice(currentPlan, state, sentence)
        if (isWorthSaying(currentPlan, sentence, isRerouting || update.requestReroute)) {
            prompt.deliver(voice, currentPlan, update)
        }
        refreshTransitWhenNeeded(update, expectedGeneration, predicted)
        askHowRideRuns(update, expectedGeneration)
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
            } catch (exception: Exception) {
                // Another route has taken its place meanwhile, and that one is stored already.
                if (plan !== currentPlan) return@launch
                refusedSteps += 1
                if (isTripChanged(exception, refusedSteps)) takeUpAgain(currentPlan, expectedGeneration)
                else stopAtUnsavedStep(currentPlan, from, expectedGeneration, stepFailureMessage(exception))
                return@launch
            }
            refusedSteps = 0
            if (from.completedPointIds != to.completedPointIds) container.journal.arrived(committed.plan, from, to)
            if (committed.plan != currentPlan) {
                takeUpAgain(currentPlan, expectedGeneration)
                return@launch
            }
            finishPersistedTerminalIfCurrent(committed, expectedGeneration)
            if (currentPlan.isRouteUsedUp(to)) takeUpAgain(currentPlan, expectedGeneration)
        }
    }

    /** Puts what is ahead into the notification. A ride goes by the clock of the places, as on the screen. */
    private fun showNotice(plan: TourPlan, state: NavigationRuntimeState, sentence: NavigationSentence) {
        val zone = placeZone(plan, state, container.territoryClassifier::classify)
        val clock = PlaceClock(zone)
        val local = plan.withRideZones(zone)
        val notice = navigationNotice(local, state, sentence, clock)
        val glance = glanceGuidance(local, state, notice.title, clock)
        notices.show(notice.copy(glance = glance))
        surfaces.show(state, glance)
    }

    /**
     * Goes on with what is saved now: somebody changed the trip while [oldPlan] was running, or that
     * is at its end and the start is still to come. A new route that has taken its place meanwhile
     * is what was saved last, so there is nothing to do.
     */
    private fun takeUpAgain(oldPlan: TourPlan, expectedGeneration: Long) {
        if (expectedGeneration != navigationGeneration || stopping || plan !== oldPlan) return
        startNavigation(oldPlan.id, preservePendingReload = true)
    }

    private fun finishPersistedTerminalIfCurrent(saved: ProgressCommitResult, expectedGeneration: Long) {
        if (
            !shouldFinalizePersistedTerminalNavigation(
                persistedPlan = saved.plan,
                persistedProgress = saved.progress,
                expectedGeneration = expectedGeneration,
                currentGeneration = navigationGeneration,
                stopping = stopping,
                currentPlan = plan,
                currentProgress = engine?.progress,
            )
        ) return
        ActiveNavigationStore.replaceIfCurrent(
            context = this,
            expectedTourId = saved.plan.id,
            tourId = null,
            durable = true,
        )
        container.tourRepository.clearRuntimeProgress(saved.plan.id, saved.progress)
        finishCompletedNavigation(expectedGeneration)
    }

    /** The trip stays as it was stored last, at [saved], and [message] says why it does not go on. */
    private fun stopAtUnsavedStep(currentPlan: TourPlan, saved: NavigationProgress, expectedGeneration: Long, message: String) {
        if (expectedGeneration != navigationGeneration || stopping) return
        ++navigationGeneration
        stopping = true
        container.tourRepository.noteRuntimeProgress(saved)
        lastSavedProgress = saved
        stopGuiding()
        NavigationRuntime.update { navigationRuntimeAfterFailure(it, currentPlan, saved, message) }
        val generation = navigationGeneration
        cleanupJob = serviceScope.launch {
            completeNavigationCleanup(
                expectedGeneration = generation,
                currentGeneration = { navigationGeneration },
                beforeLeaving = { if (leavesWayBack(appPagesOnScreen.value)) NavigationRestoreReceiver.offerWayBack(this@NavigationService) },
                stopService = ::leaveForeground,
            )
        }
    }

    private suspend fun rerouteFrom(
        location: GeoPoint,
        progress: NavigationProgress,
        expectedGeneration: Long,
        change: ConnectionChange?,
    ) {
        progressSaveJob?.join()
        if (expectedGeneration != navigationGeneration) return
        val oldPlan = plan ?: return
        failedReroute = null
        offerMapAfterFailure = false
        NavigationRuntime.update { it.copy(isRerouting = true, offersExternalMap = false).withMessage(null) }
        val taken = try {
            val remaining = container.tourPlanner.replanRemaining(
                plan = oldPlan,
                currentLocation = location,
                completedPointIds = progress.completedPointIds,
                currentTime = change?.keepRide?.let { Instant.ofEpochMilli(change.startMillis).toString() }
                    ?: planningClock.nowAt(oldPlan.selectedPoints),
                missedRide = change?.ride,
                accessSeconds = change?.accessSeconds ?: 0.0,
                keepOrder = keepsOrder(oldPlan, progress),
            ).withUnseenStartOf(oldPlan, progress)
            val newPlan = change?.keepRide?.let { ride ->
                remaining.copy(
                    legs = listOf(ride) + remaining.legs,
                    departureTime = ride.transit?.departureTime,
                    estimatedDurationSeconds = remaining.estimatedDurationSeconds + ride.durationSeconds,
                )
            } ?: remaining
            if (change != null && change.keepRide == null && NavigationRuntime.state.value.boarding == Boarding.ABOARD) return
            if (change != null && change.accessSeconds > 0 && !connectionRisk.warning) return
            takeNewRoute(oldPlan, newPlan, askedAt = progress, expectedGeneration, change)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (expectedGeneration == navigationGeneration) {
                if (isUnanswered(exception)) refreshLooks = refreshLooks.unanswered(System.currentTimeMillis())
                offerMapAfterFailure = isExternalMapFailure(exception)
                keepOldRoute(oldPlan, askedAt = progress)
            }
            null
        } finally {
            if (expectedGeneration == navigationGeneration) NavigationRuntime.update { it.copy(isRerouting = false) }
        }
        // A route that leads nowhere any more ends the trip, and no step will come that says so.
        if (taken != null) finishPersistedTerminalIfCurrent(taken, expectedGeneration)
    }

    /** Goes on by the route of [newPlan], if the user still needs it now that it is here. Null when the old one stays. */
    private suspend fun takeNewRoute(
        oldPlan: TourPlan,
        newPlan: TourPlan,
        askedAt: NavigationProgress,
        expectedGeneration: Long,
        change: ConnectionChange?,
    ): ProgressCommitResult? {
        // A step made while the route is written refuses it, as in the seconds after reaching a station.
        repeat(ROUTE_TRIES) {
            progressSaveJob?.join()
            // A route asked for at a stop comes back after guidance has left it for the next leg.
            val current = guidedProgress(expectedGeneration)?.takeIf { oldPlan.stillWantsRoute(newPlan, askedAt, current = it) } ?: return null
            val newProgress = current.copy(
                legIndex = 0,
                stepIndex = 0,
                state = if (newPlan.legs.isEmpty()) NavigationState.COMPLETED else NavigationState.NAVIGATING,
                offRouteSinceEpochMillis = null,
            )
            if (container.tourRepository.saveActiveEditIfCurrent(oldPlan, current, newPlan, newProgress)) {
                // The user may have made a turn on the old route while this was written, but reached no place.
                val now = guidedProgress(expectedGeneration) ?: return null
                if (oldPlan.stageOf(now) != oldPlan.stageOf(current)) return null
                if (change != null) {
                    val next = newPlan.legs.drop(if (change.keepRide == null) 0 else 1).firstNotNullOfOrNull { it.transit }
                    connectionNotice = if (next?.sameServiceAs(change.ride) == true) {
                        "已改乘原线路的后续班次，换乘时间已更新"
                    } else {
                        "未找到可衔接的同线班次，已改乘${next?.line ?: "其他线路"}"
                    }
                    noticeUntil = System.currentTimeMillis() + 30_000
                }
                goOnBy(newPlan, newProgress, expectedGeneration, change?.keepRide != null)
                return ProgressCommitResult(newPlan, newProgress)
            }
        }
        return null
    }

    private fun goOnBy(newPlan: TourPlan, newProgress: NavigationProgress, expectedGeneration: Long, keepRide: Boolean) {
        container.tourRepository.noteRuntimeProgress(newProgress)
        plan = newPlan
        connectionRisk = ConnectionRisk()
        engine = NavigationEngine(newPlan, newProgress).also { next ->
            engine?.let { if (keepRide) next.continueRideFrom(it) else next.goOnFrom(it) }
        }
        hasOldTimes = false
        refusedSteps = 0
        lastSavedProgress = newProgress
        // The hints are numbered from the start of a route, so this one has the numbers of the last.
        if (!keepRide) {
            feedback.reset()
            voice.cancelQueued()
        }
        if (newPlan.mode == TravelMode.TRANSIT) voice.takeNewPlan() else voice.startOver()
        processUpdate(engine?.onTick(System.currentTimeMillis()), expectedGeneration)
    }

    /** How far the trip is, as long as the guidance begun as [generation] leads the way. */
    private fun guidedProgress(generation: Long): NavigationProgress? =
        engine?.progress?.takeIf { generation == navigationGeneration && !stopping }

    /**
     * No new route was found, and the trip goes on by the one of [oldPlan]. When its ride has left
     * without the user its times end here: they would soon tell somebody still at the station to get off.
     */
    private fun keepOldRoute(oldPlan: TourPlan, askedAt: NavigationProgress) {
        if (TransitRefreshPolicy.hasMissedRide(oldPlan, askedAt, System.currentTimeMillis())) {
            hasOldTimes = true
            engine?.goOnWithOldTimes()
        }
        failedReroute = engine?.progress?.takeIf { isStillWithoutNewRoute(oldPlan, it, it) }
        val problem = failedReroute?.let { rerouteFailedWords(oldPlan, it) }
        NavigationRuntime.update { it.withMessage(problem).copy(offersExternalMap = failedReroute != null && offerMapAfterFailure) }
    }

    private fun refreshTransitWhenNeeded(
        update: NavigationUpdate,
        expectedGeneration: Long,
        predicted: ConnectionChange?,
    ) {
        if (expectedGeneration != navigationGeneration) return
        val currentPlan = plan ?: return
        if (currentPlan.mode != TravelMode.TRANSIT || reroute?.isActive == true || NavigationRuntime.state.value.offersExternalMap) return
        val now = System.currentTimeMillis()
        val progress = update.progress
        val refresh = TransitRefreshPolicy.shouldRefresh(currentPlan, progress, update.targetPointId, now, update.boarding)
        if (!refresh && predicted == null) return
        val occasion = if (refresh) TransitRefreshPolicy.occasion(currentPlan, progress, now)
        else RefreshOccasion(progress.completedPointIds.size, progress.legIndex, predicted?.ride?.departureTime)
        if (!refreshLooks.isWorthOne(occasion, now) { isPhoneOffline(this) }) return
        refreshLooks += occasion
        val location = transitRefreshOrigin(currentPlan, progress) ?: return
        val change = when {
            !refresh -> predicted
            occasion.isGone || occasion.isCancelled || update.boarding == Boarding.MISSED -> {
                val index = if (progress.state == NavigationState.NAVIGATING) progress.legIndex else progress.legIndex + 1
                currentPlan.wayFrom(index).firstNotNullOfOrNull { it.transit }?.let { ConnectionChange(it, location, now) }
            }
            else -> null
        }
        startReroute(change?.origin ?: location, progress, expectedGeneration, change)
    }

    /** The way stays as it is, so nobody has to wait for the answer. On an earlier train nobody needs to hear of the planned one. */
    private fun askHowRideRuns(update: NavigationUpdate, expectedGeneration: Long) {
        val currentPlan = plan ?: return
        if (hasOldTimes || update.isOnEarlierRide || reroute?.isActive == true || liveLook?.isActive == true) return
        val now = System.currentTimeMillis()
        val ride = liveLooks.rideToAskAbout(currentPlan, update.progress, now)?.takeUnless { isPhoneOffline(this) } ?: return
        liveLooks = liveLooks.asked(ride, now)
        liveLook = serviceScope.launch {
            val newPlan = container.tourPlanner.planWithNewsOf(currentPlan, ride) ?: return@launch
            liveLooks = liveLooks.answered(isFollowed = newPlan.legs[ride.legIndex].transit?.realtime == true)
            if (newPlan != currentPlan) takeNewTimes(currentPlan, newPlan, expectedGeneration)
        }
    }

    /** Stores them as well: a step is only saved on the very plan that is stored. When that fails, the old times stay. */
    private suspend fun takeNewTimes(oldPlan: TourPlan, newPlan: TourPlan, expectedGeneration: Long) = withContext(NonCancellable) {
        progressSaveJob?.join()
        val current = guidedProgress(expectedGeneration)?.takeIf { plan === oldPlan && reroute?.isActive != true } ?: return@withContext
        val reached = container.tourRepository.storeNews(oldPlan, newPlan, current) { guidedProgress(expectedGeneration) }
        if (reached == null || plan !== oldPlan) return@withContext
        plan = newPlan
        engine?.takeNewTimes(newPlan)
        val update = engine?.onTick(System.currentTimeMillis())
        if (update?.isOnEarlierRide == false) rideNews(oldPlan, newPlan, reached)?.let(voice::tell)
        processUpdate(update, expectedGeneration)
    }

    private fun refreshTransitRoute() {
        val currentPlan = plan ?: return
        val progress = engine?.progress ?: return
        if (currentPlan.mode != TravelMode.TRANSIT && NavigationRuntime.state.value.offersExternalMap) {
            val state = NavigationRuntime.state.value
            val location = state.currentLocation?.takeUnless { state.isLocationStale || state.isLocationApproximate }
            if (location == null) {
                NavigationRuntime.update { it.withMessage(cn.anitabi.navigator.ui.copy.RouteErrorCopy.NO_LOCATION) }
            } else {
                startReroute(location, progress, navigationGeneration)
            }
            return
        }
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
        feedback.reset(clearRide = true)
        voice.cancelQueued()
        supersedePendingReload()
        val tourId = tripToStop(heldTourId, NavigationRuntime.state.value.plan, ActiveNavigationStore.get(this)) ?: return
        heldTourId = tourId
        val generation = navigationGeneration
        stopping = true
        val previousCleanup = cleanupJob
        val previousLoad = loadJob
        previousLoad?.cancel()
        val previousReroute = stopGuiding()
        NavigationRuntime.update {
            it.ofTrip(tourId) {
                copy(
                    instruction = NavigationMessageCopy.STOPPING,
                    isRunning = false,
                    isRerouting = false,
                    isPreparing = false,
                ).withMessage(null)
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
                    it.ofTrip(tourId) { copy(instruction = "").withMessage(NavigationMessageCopy.STOP_NOT_SAVED) }
                }
            } finally {
                if (generation == navigationGeneration) leaveForeground()
            }
        }
    }

    /** The end of the trip is saved. It stays in the notification for a moment and is heard before the service goes. */
    private fun finishCompletedNavigation(expectedGeneration: Long) {
        if (expectedGeneration != navigationGeneration) return
        stopping = true
        stopGuiding()
        val previousCleanup = cleanupJob
        cleanupJob = serviceScope.launch {
            previousCleanup?.join()
            delay(FINISHED_NOTICE_MILLIS)
            voice.letFinish()
            if (expectedGeneration != navigationGeneration) return@launch
            leaveForeground()
        }
    }

    private fun failAndStop(
        message: String,
        expectedGeneration: Long = navigationGeneration,
        offersExternalMap: Boolean = false,
        needs: TripNeed? = null,
    ) {
        if (stopping || expectedGeneration != navigationGeneration) return
        stopping = true
        val staysUnderWay = leavesWayBack(appPagesOnScreen.value)
        val currentPlan = plan
        val reached = engine?.progress ?: loadedProgress
        val progress = reached?.let { currentPlan?.progressAfterFailure(it, staysUnderWay) }
        pendingReload?.failed()
        pendingReload = null
        val pendingReroute = stopGuiding()
        val previousCleanup = cleanupJob
        val pendingSave = progressSaveJob
        NavigationRuntime.update { previous ->
            navigationRuntimeAfterFailure(previous, currentPlan, progress, message, needs)
                .copy(offersExternalMap = offersExternalMap)
        }
        cleanupJob = serviceScope.launch {
            previousCleanup?.join()
            pendingReroute?.join()
            pendingSave?.join()
            completeNavigationCleanup(
                expectedGeneration = expectedGeneration,
                currentGeneration = { navigationGeneration },
                beforeLeaving = {
                    if (staysUnderWay) {
                        NavigationRestoreReceiver.offerWayBack(this@NavigationService)
                    } else {
                        currentPlan?.let { storeAsStopped(it.id, expectedGeneration) }
                    }
                },
                stopService = ::leaveForeground,
            )
        }
    }

    /** Stores a trip that could not go on. Where even that fails, the app tries to go on with it when it is next opened. */
    private suspend fun storeAsStopped(tourId: String, generation: Long) {
        val stopped = try {
            container.tourRepository.stopTrip(tourId)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            return
        }
        if (generation != navigationGeneration) return
        if (ActiveNavigationStore.clear(this, tourId)) NavigationRestoreReceiver.cancelRestoreEntry(this)
        // Deleted meanwhile, it is not offered on any screen again.
        if (stopped == null) NavigationRuntime.update { navigationRuntimeAfterStop(it, tourId, stopped = null) }
    }

    private fun leaveForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        notices.takeDown()
        stopSelf(lastStartId)
    }

    private fun stopAfterForegroundPromotionFailure(isAllowed: Boolean) {
        ++navigationGeneration
        stopping = true
        pendingReload?.failed()
        pendingReload = null
        loadJob?.cancel()
        stopGuiding()
        val message = if (isAllowed) NavigationMessageCopy.REOPEN_APP else PermissionCopy.NAV_LOCATION
        NavigationRuntime.update {
            navigationRuntimeAfterForegroundPromotionFailure(it, message, TripNeed.LOCATION.takeUnless { isAllowed })
        }
        if (leavesWayBack(appPagesOnScreen.value)) leaveWithWayBack() else leaveForeground()
    }

    private fun leaveWithWayBack() {
        val generation = navigationGeneration
        cleanupJob = serviceScope.launch {
            NavigationRestoreReceiver.offerWayBack(this@NavigationService)
            if (generation == navigationGeneration) leaveForeground()
        }
    }

    private fun notificationManager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        const val ACTION_START = "cn.anitabi.navigator.navigation.START"
        const val ACTION_STOP = "cn.anitabi.navigator.navigation.STOP"
        const val ACTION_MANUAL_ARRIVAL = "cn.anitabi.navigator.navigation.MANUAL_ARRIVAL"
        const val ACTION_LEAVE_STOP = "cn.anitabi.navigator.navigation.LEAVE_STOP"
        const val ACTION_REFRESH_TRANSIT = "cn.anitabi.navigator.navigation.REFRESH_TRANSIT"
        const val ACTION_CONFIRM_RIDE = "cn.anitabi.navigator.navigation.CONFIRM_RIDE"
        const val ACTION_REPEAT = "cn.anitabi.navigator.navigation.REPEAT"
        const val EXTRA_RIDE = "ride"
        const val EXTRA_STOP_INDEX = "stopIndex"
        const val ACTION_RELOAD_TOUR = "cn.anitabi.navigator.navigation.RELOAD_TOUR"
        const val EXTRA_TOUR_ID = "tour_id"
        const val EXTRA_ARRIVAL_LEG = "arrival_leg"
        const val EXTRA_RESULT_RECEIVER = "result_receiver"
        const val EXTRA_RESULT_MESSAGE = "result_message"
        internal const val EXTRA_FROM_NOTIFICATION = "from_notification"

        const val RESULT_RELOADED = 5
        const val RESULT_RELOAD_SUPERSEDED = 6
        const val RESULT_ERROR = -1
        internal const val CHANNEL_ID = "continuous_navigation"
        internal const val NOTIFICATION_ID = 1001
        private const val TICK_MILLIS = 1_000L
        private const val ROUTE_TRIES = 2
        private const val FINISHED_NOTICE_MILLIS = 2_000L
    }
}
