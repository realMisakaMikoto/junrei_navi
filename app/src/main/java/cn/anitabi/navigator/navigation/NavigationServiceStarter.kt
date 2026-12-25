package cn.anitabi.navigator.navigation

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Why the service that guides a trip was not started. */
internal enum class StartRefusal {
    NO_LOCATION_PERMISSION,

    /** Android said no, as it does to an app in the background. */
    NOT_NOW,
}

/**
 * Starts a service that has to come to the foreground with the user's position. Without the
 * location permission it may not do so, and Android ends the whole app when a service that was
 * started for the foreground does not get there. So [start] is left out then, whoever asked.
 */
internal fun startLocationService(hasPermission: Boolean, start: () -> Unit): StartRefusal? {
    if (!hasPermission) return StartRefusal.NO_LOCATION_PERMISSION
    return try {
        start()
        null
    } catch (_: RuntimeException) {
        StartRefusal.NOT_NOW
    }
}

/**
 * As above for the service [intent] names; null when it was started. Every service that guides a
 * trip is started here and nowhere else. [beforeStart] only runs when nothing stands in the way.
 */
internal fun Context.startLocationService(intent: Intent, beforeStart: () -> Unit = {}): StartRefusal? =
    startLocationService(AndroidLocationProvider.hasLocationPermission(this)) {
        beforeStart()
        ContextCompat.startForegroundService(this, intent)
    }
