package cn.anitabi.navigator.navigation

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.R
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.ExternalMapEngine
import cn.anitabi.navigator.core.navigation.ExternalTripFix
import cn.anitabi.navigator.core.navigation.ExternalTripState
import cn.anitabi.navigator.core.navigation.LocationFixQuality
import cn.anitabi.navigator.core.navigation.LocationFreshness
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.locationFixQuality
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs a trip whose legs a map app guides, while that app is in front. It follows the position to
 * notice an arrival, shows the floating window and the notification, and carries out what the user
 * picks there. Trips guided in this app run in [NavigationService] instead.
 */
class ExternalNavigationService : Service() {
    private data class Trip(val plan: TourPlan, val engine: ExternalMapEngine, val state: ExternalTripState) {
        val progress: NavigationProgress get() = state.progress
    }

    /** What the notification says, and the trip whose next steps it offers. */
    private data class ExternalNotice(val plan: TourPlan?, val progress: NavigationProgress?, val text: String) {
        val isPaused: Boolean get() = progress?.isPaused == true
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository by lazy { (application as AnitabiApplication).container.tourRepository }
    private val locationUpdates by lazy { NavigationLocationUpdates(this, ::onFix) }

    /** How long ago the position was last known well enough to show, counted in elapsed realtime. */
    private var freshness = LocationFreshness()

    /** One change at a time. Commands wait for their turn; fixes and ticks that come meanwhile are dropped. */
    private val lock = Mutex()

    /** "暂停" and "继续" lie in the same place, and the second of two quick taps would undo the first. */
    private val pauseRest = TapRest()
    private val notices = NoticeBoard<ExternalNotice> { notice ->
        pauseRest.show(notice.isPaused, SystemClock.uptimeMillis())
        notificationManager().notify(NOTIFICATION_ID, notification(notice))
    }
    private var trip: Trip? = null
    private var ticker: Job? = null
    private var handledStartId = 0
    private lateinit var overlay: NavigationOverlayController
    private lateinit var voice: NavigationVoice

    override fun onCreate() {
        super.onCreate()
        NavigationControlAvailability.ensureChannel(this)
        val haptics = NavigationHaptics(this)
        voice = NavigationVoice(PhoneSpeech(this), vibrate = haptics::play, stopPulse = haptics::stop,
            isOn = (application as AnitabiApplication).container.appSettingsStore::isVoiceGuidanceOn)
        overlay = NavigationOverlayController(
            context = this,
            openHandoff = { mode, plan, progress ->
                startActivity(ExternalMapHandoffActivity.intent(this, mode, plan.id, progress.legIndex))
            },
            pause = { startService(intent(this, ACTION_PAUSE, trip?.plan?.id)) },
            openApp = { startActivity(openAppIntent(this)) },
        )
        serviceScope.launch { appPagesOnScreen.collect { overlay.isHidden = it > 0 } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Judged by what lay under the finger, before anything is shown anew.
        val isMeant = isMeant(intent)
        promote()
        val reply = HandoffReply.from(intent)
        serviceScope.launch {
            lock.withLock {
                handledStartId = startId
                try {
                    if (isMeant) carryOut(intent, reply)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    val message = navigationFailureMessage(exception)
                    // A page of the handoff shows the answer itself. Whoever changed the later places shows none.
                    if (reply == null || intent?.action == ACTION_RELOAD) report(message, tripNeedOf(exception))
                    reply?.failed(message)
                    // Started again by Android, which had ended the app. The user is in the map app and would not notice.
                    if (intent?.action == null) NavigationRestoreReceiver.offerWayBack(this@ExternalNavigationService)
                }
                if (trip == null) leave()
            }
        }
        return START_STICKY
    }

    /** False for a tap on a button of the notification that said the opposite a moment ago. */
    private fun isMeant(command: Intent?): Boolean = command?.getBooleanExtra(NavigationService.EXTRA_FROM_NOTIFICATION, false) != true ||
        pauseRest.isOver(SystemClock.uptimeMillis())

    private suspend fun carryOut(intent: Intent?, reply: HandoffReply?) {
        val tourId = intent?.getStringExtra(EXTRA_TOUR_ID) ?: trip?.plan?.id ?: ActiveNavigationStore.get(this)
        when (intent?.action) {
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> begin(tourId, resume = true)
            ACTION_RELOAD -> {
                begin(tourId, resume = false)
                reply?.reloaded()
            }
            ACTION_HAND_OFF -> handOff(HandoffRequest.from(intent), reply ?: return)
            else -> begin(tourId, resume = false)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay.reflow()
    }

    override fun onDestroy() {
        overlay.remove()
        voice.close()
        trip?.let { running ->
            NavigationRuntime.update { if (it.plan?.id == running.plan.id) it.copy(isRunning = false) else it }
            // Shown by the last tick, it would offer the steps of a trip that nobody follows any more.
            if (!running.progress.isPaused) notificationManager().cancel(NOTIFICATION_ID)
        }
        letGo()
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * The map shows a fix that at least tells the station. The arrival check gets every fix, as
     * before, and judges by its own rule which ones count.
     */
    private fun onFix(fix: NavigationFix) {
        if (locationFixQuality(fix.accuracyMeters) != LocationFixQuality.UNUSABLE) {
            freshness.onUsableFix(SystemClock.elapsedRealtime())
        }
        NavigationRuntime.update { it.withFix(fix.coordinate, fix.accuracyMeters) }
        val tripFix = ExternalTripFix(fix.coordinate, fix.accuracyMeters, fix.elapsedRealtimeMillis)
        observe { running -> commit(running.engine.onLocation(running.state, tripFix)) }
    }

    private fun tick() {
        freshness.onTime(SystemClock.elapsedRealtime())
        NavigationRuntime.update { it.withoutNewFix(isLost = freshness.isStale) }
        observe { running ->
            if (!isUnderControl()) {
                commit(running.engine.pause(running.state, System.currentTimeMillis()))
                letGo()
                report(ExternalMapCopy.NEED_CONTROL, TripNeed.CONTROL)
            } else {
                commit(running.engine.onTick(running.state, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
            }
        }
    }

    /** Handles what happened to the running trip, unless a command is being carried out. */
    private fun observe(change: suspend (Trip) -> Unit) {
        if (!lock.tryLock()) return
        serviceScope.launch {
            try {
                val running = trip?.takeUnless { it.progress.isPaused } ?: return@launch
                change(running)
                if (trip == null) leave()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                report(navigationFailureMessage(exception), tripNeedOf(exception))
            } finally {
                lock.unlock()
            }
        }
    }

    private suspend fun begin(tourId: String?, resume: Boolean) {
        letGo()
        val loaded = load(tourId)
        trip = loaded
        try {
            start(loaded, resume)
        } catch (exception: CancellationException) {
            letGo()
            throw exception
        } catch (exception: Exception) {
            // Outside the app the notification is all there is of a paused trip, so it stays and says what is missing.
            val waiting = trip?.takeIf { resume && it.progress.isPaused }
            if (waiting == null) letGo() else keepPaused(waiting, navigationFailureMessage(exception))
            throw exception
        }
    }

    private fun keepPaused(paused: Trip, message: String?) {
        stopWatching()
        release(paused.plan.id)
        show(paused, message)
    }

    private suspend fun start(loaded: Trip, resume: Boolean) {
        val started = loaded.engine.start(loaded.state)
        val next = if (resume) loaded.engine.resume(started, System.currentTimeMillis()) else started
        // The trip is on screen even when it cannot start, so that the user can try again.
        publish(loaded, errorMessage = null, isRunning = false)
        if (!next.progress.isPaused) {
            requireTripCanRun()
            // A step in a notification gets here without the app, which would have stopped the other trip.
            stopService(Intent(this, NavigationService::class.java))
            putAwayOtherTrips(repository, loaded.plan.id)
            requireAlive()
            freshness = LocationFreshness()
            locationUpdates.start()
        }
        commit(next)
        ActiveNavigationStore.set(this, loaded.plan.id)
        NavigationRestoreReceiver.cancelRestoreEntry(this)
        if (next.progress.isPaused) release(loaded.plan.id) else startTicker()
    }

    private suspend fun load(tourId: String?): Trip {
        val saved = tourId?.let { repository.get(it) } ?: throw TripRefusedException(ExternalMapCopy.NO_TRIP)
        saved.routingError?.let { throw TripRefusedException(storedRoutingErrorMessage(it)) }
        if (saved.plan.externalMap == null) throw TripRefusedException(ExternalMapCopy.NO_TRIP)
        val progress = saved.progress ?: NavigationProgress(tourId = saved.plan.id)
        if (progress.isOver) throw TripRefusedException(ExternalMapCopy.ENDED)
        repository.noteRuntimeProgress(progress)
        return Trip(saved.plan, ExternalMapEngine(saved.plan), ExternalTripState(progress))
    }

    /** Nothing moves a paused trip on by itself, so it may be changed or deleted meanwhile. */
    private suspend fun pause() {
        val running = trip ?: return
        commit(running.engine.pause(running.state, System.currentTimeMillis()))
        stopWatching()
        release(running.plan.id)
    }

    private suspend fun end(tourId: String?) {
        // A paused trip may have been edited since; its saved state is the one to end.
        val running = trip?.takeIf { it.plan.id == tourId && !it.progress.isPaused }
        if (running == null && endUnguidable(tourId)) return
        val ending = running ?: load(tourId)
        trip = ending
        try {
            val ended = ending.engine.end(ending.state)
            if (ended.progress.isOver) commit(ended) else putAway(ending, ended)
        } catch (exception: Exception) {
            if (running == null) letGo()
            throw exception
        }
    }

    /** Ended with legs left to go: the trip waits among the saved ones and can go on from there. */
    private suspend fun putAway(ending: Trip, ended: ExternalTripState) {
        save(ending, ended.progress)
        showAsPutAway(ending.copy(state = ended))
    }

    /**
     * Ends a trip that nothing can guide any more, because the service for its places is not known.
     * It can not be loaded, and the app would offer it at every start for ever. True when it was one.
     */
    private suspend fun endUnguidable(tourId: String?): Boolean {
        val saved = tourId?.let { repository.get(it) } ?: return false
        if (saved.routingError == null || saved.plan.externalMap == null) return false
        val ended = storingStep { repository.stopTrip(saved.plan.id) } ?: return false
        requireAlive()
        letGo()
        showAsPutAway(Trip(ended.plan, ExternalMapEngine(ended.plan), ExternalTripState(ended.progress)))
        return true
    }

    private fun showAsPutAway(ended: Trip) {
        publish(ended, errorMessage = null, isRunning = false)
        overlay.remove()
        finish(ended)
        endedExternalTrips.tryEmit(ended.plan.id)
    }

    /** What is saved is saved to the end, even when the service is gone by then. Nothing is begun or shown after that. */
    private suspend fun requireAlive() = currentCoroutineContext().ensureActive()

    private suspend fun handOff(request: HandoffRequest, reply: HandoffReply) {
        if (isAlreadyOver(request.tourId)) {
            reply.done(isTripOver = request.mode != HandoffMode.END)
            return
        }
        if (request.mode == HandoffMode.END) {
            end(request.tourId)
            reply.done(isTripOver = false)
            return
        }
        if (trip?.plan?.id != request.tourId || trip?.progress?.isPaused == true) begin(request.tourId, resume = false)
        val current = trip ?: throw TripRefusedException(ExternalMapCopy.NO_TRIP)
        if (current.progress.isPaused) throw TripRefusedException(ExternalMapCopy.IS_PAUSED)
        if (request.legIndex != null && request.legIndex != current.progress.legIndex) {
            throw TripRefusedException(ExternalMapCopy.CHANGED)
        }
        val next = when (request.mode) {
            HandoffMode.NEXT -> current.engine.startNextLeg(current.state)
            HandoffMode.ARRIVE -> {
                if (current.engine.isArrivalEarly(current.state) && !request.isEarlyArrivalConfirmed) {
                    reply.askAboutEarlyArrival()
                    return
                }
                current.engine.confirmArrival(current.state, System.currentTimeMillis())
            }
            HandoffMode.OPEN, HandoffMode.END -> current.state
        }
        val isPossible = if (request.mode == HandoffMode.OPEN) next.progress.state in GUIDED_STATES else next != current.state
        if (!isPossible) throw TripRefusedException(ExternalMapCopy.NOT_NOW)
        if (request.mode == HandoffMode.ARRIVE || next.progress.isOver) {
            commit(next)
            reply.done(isTripOver = next.progress.isOver)
            return
        }
        val leg = current.plan.legs[next.progress.legIndex]
        val target = MapTarget(externalTripTarget(current.plan, next.progress), leg.to, leg.mode)
        // First return a preview. Cancellation, copying or a missing package must not advance the trip.
        if (request.approvedTarget == null) {
            reply.open(target, current.progress.legIndex)
            return
        }
        if (request.approvedTarget != target) throw TripRefusedException(ExternalMapCopy.CHANGED)
        commit(next)
        reply.open(target, next.progress.legIndex)
    }

    /** The last stay may run out while a question is open. What was asked for has then happened by itself. */
    private suspend fun isAlreadyOver(tourId: String?): Boolean =
        tourId != null && trip?.plan?.id != tourId && repository.get(tourId)?.progress?.isOver == true

    /** Saves [next] before anything shows it, so the window never offers a step that was not kept. */
    private suspend fun commit(next: ExternalTripState) {
        val current = trip ?: return
        val isChanged = next.progress != current.progress
        if (isChanged) save(current, next.progress)
        val updated = current.copy(state = next)
        trip = updated
        show(updated, errorMessage = if (isChanged) null else NavigationRuntime.state.value.errorMessage)
        if (next.progress.isOver) finish(updated)
    }

    private suspend fun save(current: Trip, progress: NavigationProgress) {
        repository.noteRuntimeProgress(progress)
        try {
            repository.saveProgressOnLatestPlan(current.plan, current.progress, progress)
            if (progress.completedPointIds != current.progress.completedPointIds) {
                (application as AnitabiApplication).container.journal.arrived(current.plan, current.progress, progress)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: ConcurrentTourUpdateException) {
            // The trip was edited in the app; go on with what it is now.
            repository.noteRuntimeProgress(current.progress)
            trip = load(current.plan.id)
            throw TripRefusedException(ExternalMapCopy.CHANGED)
        } catch (exception: Exception) {
            repository.noteRuntimeProgress(current.progress)
            throw TripRefusedException(NavigationMessageCopy.STEP_NOT_SAVED, exception)
        }
        requireAlive()
    }

    private fun finish(ended: Trip) {
        ActiveNavigationStore.clear(this, ended.plan.id)
        // After a restart of the phone a notification still offers to go on with this trip.
        NavigationRestoreReceiver.cancelRestoreEntry(this)
        letGo()
    }

    /** Follows no trip any more, whatever became of the last one. */
    private fun letGo() {
        stopWatching()
        trip?.let { release(it.plan.id) }
        trip = null
    }

    /** While a trip counts as under way, the saved one is neither replaced nor deleted. */
    private fun release(tourId: String) = repository.clearRuntimeProgress(tourId)

    /** Stops the service once nothing runs, unless a newer command is already waiting. */
    private fun leave() {
        serviceScope.launch {
            voice.letFinish()
            lock.withLock {
                if (trip != null) return@withLock
                overlay.remove()
                if (!stopSelfResult(handledStartId)) return@withLock
                stopForeground(STOP_FOREGROUND_REMOVE)
                // A service that was not allowed to the foreground showed it as an ordinary notification.
                notificationManager().cancel(NOTIFICATION_ID)
                notices.takeDown()
            }
        }
    }

    private fun show(shown: Trip, errorMessage: String?) {
        val progress = shown.progress
        publish(shown, errorMessage, isRunning = !progress.isPaused && !progress.isOver)
        val distance = NavigationRuntime.state.value.currentTargetDistanceMeters
        val instruction = externalTripInstruction(shown.plan, progress, distance)
        notices.show(ExternalNotice(shown.plan, progress, errorMessage ?: instruction))
        overlay.render(shown.plan, progress, distance)
        if (!progress.isPaused && progress.state in SPOKEN_STATES) {
            voice.speak(instruction, "${shown.plan.id}:${progress.state}:${progress.legIndex}")
        }
    }

    private fun publish(shown: Trip, errorMessage: String?, isRunning: Boolean) {
        NavigationRuntime.update { externalTripRuntime(it, shown.plan, shown.state, isRunning, errorMessage) }
    }

    private fun report(message: String, need: TripNeed?) {
        NavigationRuntime.update { it.copy(isRunning = trip?.progress?.isPaused == false).withMessage(message, need) }
    }

    private fun requireTripCanRun() {
        if (!AndroidLocationProvider.hasFineLocationPermission(this)) {
            throw TripRefusedException(ExternalMapCopy.NEED_PRECISE_LOCATION, need = TripNeed.EXACT_LOCATION)
        }
        if (!NavigationControlAvailability.hasExternalTripControl(this)) {
            throw TripRefusedException(ExternalMapCopy.NEED_CONTROL, need = TripNeed.CONTROL)
        }
        if (!promote()) throw TripRefusedException(ExternalMapCopy.REOPEN_APP)
    }

    /** Without the window or the notification the user could not stop this from the map app. */
    private fun isUnderControl(): Boolean = NavigationControlAvailability.notificationsVisible(this) ||
        NavigationControlAvailability.canShowOverlay(this) && overlay.isShowing

    private fun startTicker() {
        ticker?.cancel()
        ticker = serviceScope.launch {
            while (isActive) {
                delay(TICK_MILLIS)
                tick()
            }
        }
    }

    private fun stopWatching() {
        locationUpdates.stop()
        ticker?.cancel()
        ticker = null
    }

    private fun promote(): Boolean = AndroidLocationProvider.hasLocationPermission(this) && tryLocationForegroundPromotion(
        promote = {
            val text = trip?.let { externalTripInstruction(it.plan, it.progress, currentDistanceOf(it)) } ?: ExternalMapCopy.READY
            val notice = ExternalNotice(trip?.plan, trip?.progress, text)
            startForeground(NOTIFICATION_ID, notification(notice))
            pauseRest.show(notice.isPaused, SystemClock.uptimeMillis())
            notices.isUp(notice)
            serviceScope.launch { notices.uncoverNewer(notice) }
        },
        onFailure = {},
    )

    /** How far the next place is, while the position it was counted from still says where the user is. */
    private fun currentDistanceOf(shown: Trip): Double? = shown.state.targetDistanceMeters.takeUnless { freshness.isStale }

    private fun notification(notice: ExternalNotice): Notification {
        val builder = NotificationCompat.Builder(this, NavigationService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_navigation_notification)
            .setContentTitle(ExternalMapCopy.NOTIFICATION_TITLE)
            .setContentText(notice.text)
            // What to do stands at the end of a sentence, which a long name of a place pushes out of the line.
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
            .setContentIntent(userVisibleActivityPendingIntent(this, REQUEST_APP, openAppIntent(this)))
            .setOngoing(true)
            // It is put up once and stays for the whole way: its age would make it look forgotten.
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(navigationNotificationCategory())
        val plan = notice.plan
        val progress = notice.progress
        if (plan != null && progress != null) noticeButtons(progress).forEach { addButton(builder, it, plan, progress) }
        return builder.build()
    }

    private fun addButton(builder: NotificationCompat.Builder, button: NoticeButton, plan: TourPlan, progress: NavigationProgress) {
        fun leadsTo(mode: HandoffMode, requestCode: Int) = handoffPendingIntent(requestCode, mode, plan.id, progress.legIndex)
        when (button) {
            NoticeButton.PAUSE -> builder.addAction(0, ExternalMapCopy.PAUSE, servicePendingIntent(ACTION_PAUSE, plan.id))
            NoticeButton.RESUME -> builder.addAction(0, ExternalMapCopy.RESUME, servicePendingIntent(ACTION_RESUME, plan.id))
            NoticeButton.END -> builder.addAction(0, ExternalMapCopy.END, leadsTo(HandoffMode.END, REQUEST_END))
            NoticeButton.STEP -> externalTripStep(progress)?.let {
                builder.addAction(0, externalTripStepLabel(plan, progress), leadsTo(it, REQUEST_STEP))
            }
        }
    }

    private fun handoffPendingIntent(requestCode: Int, mode: HandoffMode, tourId: String, legIndex: Int): PendingIntent =
        userVisibleActivityPendingIntent(this, requestCode, ExternalMapHandoffActivity.intent(this, mode, tourId, legIndex))

    private fun servicePendingIntent(action: String, tourId: String): PendingIntent = PendingIntent.getService(
        this,
        REQUEST_PAUSE,
        intent(this, action, tourId).putExtra(NavigationService.EXTRA_FROM_NOTIFICATION, true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notificationManager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        const val ACTION_START = "cn.anitabi.navigator.navigation.external.START"
        const val ACTION_RESUME = "cn.anitabi.navigator.navigation.external.RESUME"
        const val ACTION_PAUSE = "cn.anitabi.navigator.navigation.external.PAUSE"
        const val ACTION_RELOAD = "cn.anitabi.navigator.navigation.external.RELOAD"
        const val ACTION_HAND_OFF = "cn.anitabi.navigator.navigation.external.HAND_OFF"
        const val EXTRA_TOUR_ID = NavigationService.EXTRA_TOUR_ID
        internal const val NOTIFICATION_ID = 1003
        private const val REQUEST_APP = 0
        private const val REQUEST_STEP = 31
        private const val REQUEST_END = 32
        private const val REQUEST_PAUSE = 33
        private const val TICK_MILLIS = 1_000L
        private val GUIDED_STATES = setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING)
        private val SPOKEN_STATES = setOf(
            NavigationState.ARRIVING,
            NavigationState.DWELLING,
            NavigationState.NEXT_STOP,
            NavigationState.COMPLETED,
        )

        /** [tourId] may be null for the trip that is already running. */
        fun intent(context: Context, action: String, tourId: String?): Intent =
            Intent(context, ExternalNavigationService::class.java).setAction(action).putExtra(EXTRA_TOUR_ID, tourId)
    }
}
