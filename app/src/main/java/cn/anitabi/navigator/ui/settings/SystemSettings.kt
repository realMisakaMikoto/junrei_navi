package cn.anitabi.navigator.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.location.LocationManagerCompat
import androidx.core.net.toUri

/** True when the system already lets the app keep running in the background. */
internal fun ignoresBatteryOptimizations(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
        ?.isIgnoringBatteryOptimizations(context.packageName) == true

/** Whether the phone's own location switch is on, whatever the app is allowed. */
internal fun isLocationSwitchedOn(context: Context): Boolean =
    context.getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) == true

/**
 * Opens the system page where background running is allowed, or the app's own settings page
 * when that one is missing. Returns false when neither page opens.
 */
internal fun openBackgroundSettings(context: Context): Boolean =
    tryStart(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) || openAppSettings(context)

/**
 * Opens the app's own page in the system settings, the only place where a permission can still be
 * given once Android has stopped asking for it. Returns false when it does not open.
 */
internal fun openAppSettings(context: Context): Boolean =
    tryStart(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))

/** Opens the system page with the location switch, or the settings themselves when that one is missing. */
internal fun openLocationSettings(context: Context): Boolean =
    tryStart(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) || tryStart(context, Intent(Settings.ACTION_SETTINGS))

private fun tryStart(context: Context, intent: Intent): Boolean = runCatching {
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}.isSuccess
