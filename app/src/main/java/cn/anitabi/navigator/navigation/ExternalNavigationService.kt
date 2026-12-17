package cn.anitabi.navigator.navigation

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.MainActivity
import cn.anitabi.navigator.R
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.ExternalMapEngine
import cn.anitabi.navigator.core.navigation.ExternalTripFix
import cn.anitabi.navigator.core.navigation.ExternalTripState
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs a trip whose legs a map app guides, while that app is in front. It follows the position to
 * notice an arrival, shows the floating window and the notification, and carries out what the user
 * picks there. Trips guided in this app run in [NavigationService] instead.
 */
class ExternalNavigationService : Service(), LocationListener {
    private data class Trip(val plan: TourPlan, val engine: ExternalMapEngine, val state: ExternalTripState) {
        val progress: NavigationProgress get() = state.progress
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository by lazy { (application as AnitabiApplication).container.tourRepository }
    private val locationManager by lazy { getSystemService(Context.LOCATION_SERVICE) as LocationManager }

    /** One change at a time. Commands wait for their turn; fixes and ticks that come meanwhile are dropped. */
    private val lock = Mutex()
    private var trip: Trip? = null
    private var ticker: Job? = null
    private var handledStartId = 0
    private lateinit var overlay: NavigationOverlayController
    private lateinit var voice: NavigationVoice

    override fun onCreate() {
        super.onCreate()
        NavigationControlAvailability.ensureChannel(this)
        voice = NavigationVoice(this)
        overlay = NavigationOverlayController(
            context = this,
            openHandoff = { mode, plan, progress ->
                startActivity(ExternalMapHandoffActivity.intent(this, mode, plan.id, progress.legIndex))
            },
            pause = { startService(intent(this, ACTION_PAUSE, trip?.plan?.id)) },
            openApp = { startActivity(appIntent()) },
        )
        serviceScope.launch { openHandoffPages.collect { overlay.isHidden = it > 0 } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promote()
        val reply = HandoffReply.from(intent)
        serviceScope.launch {
            lock.withLock {
                handledStartId = startId
                try {
                    carryOut(intent, reply)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    val message = navigationFailureMessage(exception)
                    if (reply == null) report(message) else reply.failed(message)
                }
                if (trip == null) leave()
            }
        }
        return START_STICKY
    }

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
        stopWatching()
        overlay.remove()
        voice.close()
        trip?.let { running ->
            repository.clearRuntimeProgress(running.plan.id)
            NavigationRuntime.update { if (it.plan?.id == running.plan.id) it.copy(isRunning = false) else it }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onLocationChanged(location: Location) {
        val coordinate = GeoPoint(location.latitude, location.longitude)
        NavigationRuntime.update { it.copy(currentLocation = coordinate) }
        val fix = ExternalTripFix(
            coordinate = coordinate,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy.toDouble() else Double.MAX_VALUE,
            elapsedRealtimeMillis = location.elapsedRealtimeNanos / NANOS_PER_MILLI,
        )
        observe { running -> commit(running.engine.onLocation(running.state, fix)) }
    }

    @Deprecated("Required by LocationListener on Android 8")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    private fun tick() = observe { running ->
        if (!isUnderControl()) {
            commit(running.engine.pause(running.state, System.currentTimeMillis()))
            stopWatching()
            trip = null
            report(ExternalMapCopy.NEED_CONTROL)
        } else {
            commit(running.engine.onTick(running.state, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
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
                report(navigationFailureMessage(exception))
            } finally {
                lock.unlock()
            }
        }
    }

    private suspend fun begin(tourId: String?, resume: Boolean) {
        stopWatching()
        trip = null
        val loaded = load(tourId)
        val started = loaded.engine.start(loaded.state)
        val next = if (resume) loaded.engine.resume(started, System.currentTimeMillis()) else started
        // The trip is on screen even when it cannot start, so that the user can try again.
        publish(loaded, errorMessage = null, isRunning = false)
        if (!next.progress.isPaused) {
            requireTripCanRun()
            startLocationUpdates()
        }
        trip = loaded
        try {
            commit(next)
        } catch (exception: Exception) {
            stopWatching()
            trip = null
            throw exception
        }
        ActiveNavigationStore.set(this, loaded.plan.id)
        NavigationRestoreReceiver.cancelRestoreEntry(this)
        if (!next.progress.isPaused) startTicker()
    }

    private suspend fun load(tourId: String?): Trip {
        val saved = tourId?.let { repository.get(it) } ?: throw ExternalTripException(ExternalMapCopy.NO_TRIP)
        saved.routingError?.let { throw ExternalTripException(storedRoutingErrorMessage(it)) }
        if (saved.plan.externalMap == null) throw ExternalTripException(ExternalMapCopy.NO_TRIP)
        val progress = saved.progress ?: NavigationProgress(tourId = saved.plan.id)
        if (progress.isOver) throw ExternalTripException(ExternalMapCopy.ENDED)
        repository.noteRuntimeProgress(progress)
        return Trip(saved.plan, ExternalMapEngine(saved.plan), ExternalTripState(progress))
    }

    private suspend fun pause() {
        val running = trip ?: return
        commit(running.engine.pause(running.state, System.currentTimeMillis()))
        stopWatching()
    }

    private suspend fun end(tourId: String?) {
        // A paused trip may have been edited since; its saved state is the one to end.
        val running = trip?.takeIf { it.plan.id == tourId && !it.progress.isPaused }
        val ending = running ?: load(tourId)
        trip = ending
        try {
            commit(ending.engine.end(ending.state))
        } catch (exception: Exception) {
            if (running == null) trip = null
            throw exception
        }
    }

    private suspend fun handOff(request: HandoffRequest, reply: HandoffReply) {
        if (request.mode == HandoffMode.END) {
            end(request.tourId)
            reply.done()
            return
        }
        if (trip?.plan?.id != request.tourId || trip?.progress?.isPaused == true) begin(request.tourId, resume = false)
        val current = trip ?: throw ExternalTripException(ExternalMapCopy.NO_TRIP)
        if (current.progress.isPaused) throw ExternalTripException(ExternalMapCopy.IS_PAUSED)
        if (request.legIndex != null && request.legIndex != current.progress.legIndex) {
            throw ExternalTripException(ExternalMapCopy.CHANGED)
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
        if (!isPossible) throw ExternalTripException(ExternalMapCopy.NOT_NOW)
        commit(next)
        if (request.mode == HandoffMode.ARRIVE || next.progress.isOver) {
            reply.done()
        } else {
            reply.open(requireNotNull(current.plan.externalMap), legUrl(current.plan, next.progress))
        }
    }

    private fun legUrl(plan: TourPlan, progress: NavigationProgress): String {
        val leg = plan.legs[progress.legIndex]
        return externalMapUrl(
            app = requireNotNull(plan.externalMap),
            mode = leg.mode,
            destination = leg.to,
            destinationName = externalTripTarget(plan, progress),
            sourceApplication = packageName,
        )
    }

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
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: ConcurrentTourUpdateException) {
            // The trip was edited in the app; go on with what it is now.
            repository.noteRuntimeProgress(current.progress)
            trip = load(current.plan.id)
            throw ExternalTripException(ExternalMapCopy.CHANGED)
        } catch (exception: Exception) {
            repository.noteRuntimeProgress(current.progress)
            throw exception
        }
    }

    private fun finish(ended: Trip) {
        stopWatching()
        ActiveNavigationStore.clear(this, ended.plan.id)
        repository.clearRuntimeProgress(ended.plan.id, ended.progress)
        trip = null
    }

    /** Stops the service once nothing runs, unless a newer command is already waiting. */
    private fun leave() {
        serviceScope.launch {
            voice.letFinish()
            lock.withLock {
                if (trip != null) return@withLock
                overlay.remove()
                if (stopSelfResult(handledStartId)) stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }
    }

    private fun show(shown: Trip, errorMessage: String?) {
        val progress = shown.progress
        val instruction = externalTripInstruction(shown.plan, progress)
        publish(shown, errorMessage, isRunning = !progress.isPaused && !progress.isOver)
        notificationManager().notify(NOTIFICATION_ID, notification(shown, errorMessage ?: instruction))
        overlay.render(shown.plan, progress, shown.state.targetDistanceMeters)
        if (!progress.isPaused && progress.state in SPOKEN_STATES) {
            voice.speak(instruction, "${shown.plan.id}:${progress.state}:${progress.legIndex}")
        }
    }

    private fun publish(shown: Trip, errorMessage: String?, isRunning: Boolean) {
        NavigationRuntime.set(
            NavigationRuntimeState(
                plan = shown.plan,
                progress = shown.progress,
                currentLocation = NavigationRuntime.state.value.currentLocation,
                instruction = externalTripInstruction(shown.plan, shown.progress),
                remainingDistanceMeters = shown.state.targetDistanceMeters ?: 0.0,
                currentTargetDistanceMeters = shown.state.targetDistanceMeters,
                isRunning = isRunning,
                errorMessage = errorMessage,
            ),
        )
    }

    private fun report(message: String) {
        NavigationRuntime.update { it.copy(isRunning = trip?.progress?.isPaused == false, errorMessage = message) }
    }

    private fun requireTripCanRun() {
        if (!AndroidLocationProvider.hasFineLocationPermission(this)) {
            throw ExternalTripException(ExternalMapCopy.NEED_PRECISE_LOCATION)
        }
        if (!NavigationControlAvailability.hasExternalTripControl(this)) {
            throw ExternalTripException(ExternalMapCopy.NEED_CONTROL)
        }
        if (!promote()) throw ExternalTripException(ExternalMapCopy.REOPEN_APP)
    }

    /** Without the window or the notification the user could not stop this from the map app. */
    private fun isUnderControl(): Boolean = NavigationControlAvailability.notificationsVisible(this) ||
        NavigationControlAvailability.canShowOverlay(this) && overlay.isShowing

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter(locationManager::isProviderEnabled)
        if (providers.isEmpty()) throw LocationUnavailableException("No location provider is enabled")
        providers.forEach { provider ->
            // Standing still has to count as well, so every fix is wanted, however close to the last.
            locationManager.requestLocationUpdates(provider, LOCATION_INTERVAL_MILLIS, 0f, this, Looper.getMainLooper())
        }
    }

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
        locationManager.removeUpdates(this)
        ticker?.cancel()
        ticker = null
    }

    private fun promote(): Boolean = AndroidLocationProvider.hasLocationPermission(this) && tryLocationForegroundPromotion(
        promote = {
            val text = trip?.let { externalTripInstruction(it.plan, it.progress) } ?: ExternalMapCopy.READY
            startForeground(NOTIFICATION_ID, notification(trip, text))
        },
        onFailure = {},
    )

    private fun notification(shown: Trip?, text: String): Notification {
        val builder = NotificationCompat.Builder(this, NavigationService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_navigation_notification)
            .setContentTitle(ExternalMapCopy.NOTIFICATION_TITLE)
            .setContentText(text)
            .setContentIntent(userVisibleActivityPendingIntent(this, REQUEST_APP, appIntent()))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(navigationNotificationCategory())
        if (shown == null || shown.progress.isOver) return builder.build()

        externalTripStep(shown.progress)?.let { step ->
            builder.addAction(0, externalTripStepLabel(shown.progress), handoffPendingIntent(REQUEST_STEP, step, shown))
        }
        val (label, action) = if (shown.progress.isPaused) {
            ExternalMapCopy.RESUME to ACTION_RESUME
        } else {
            ExternalMapCopy.PAUSE to ACTION_PAUSE
        }
        return builder
            .addAction(0, label, servicePendingIntent(action, shown.plan.id))
            .addAction(0, ExternalMapCopy.END, handoffPendingIntent(REQUEST_END, HandoffMode.END, shown))
            .build()
    }

    private fun handoffPendingIntent(requestCode: Int, mode: HandoffMode, shown: Trip): PendingIntent =
        userVisibleActivityPendingIntent(
            this,
            requestCode,
            ExternalMapHandoffActivity.intent(this, mode, shown.plan.id, shown.progress.legIndex),
        )

    private fun servicePendingIntent(action: String, tourId: String): PendingIntent = PendingIntent.getService(
        this,
        REQUEST_PAUSE,
        intent(this, action, tourId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun appIntent(): Intent = Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun notificationManager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        const val ACTION_START = "cn.anitabi.navigator.navigation.external.START"
        const val ACTION_RESUME = "cn.anitabi.navigator.navigation.external.RESUME"
        const val ACTION_PAUSE = "cn.anitabi.navigator.navigation.external.PAUSE"
        const val ACTION_RELOAD = "cn.anitabi.navigator.navigation.external.RELOAD"
        const val ACTION_HAND_OFF = "cn.anitabi.navigator.navigation.external.HAND_OFF"
        const val EXTRA_TOUR_ID = NavigationService.EXTRA_TOUR_ID
        private const val NOTIFICATION_ID = 1003
        private const val REQUEST_APP = 0
        private const val REQUEST_STEP = 31
        private const val REQUEST_END = 32
        private const val REQUEST_PAUSE = 33
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val LOCATION_INTERVAL_MILLIS = 2_000L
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

/** Something the user should read as it is. */
internal class ExternalTripException(message: String) : Exception(message)
