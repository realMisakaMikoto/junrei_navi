package cn.anitabi.navigator.ui.planner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.navigation.TripNeed
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog

/**
 * Asks for what the trip [tripId] needs in a map app, one thing after another: a precise location to
 * notice arrivals, and the floating window or at least the notification to go on without coming back
 * here. Turning the phone ends none of it, but the page is made anew, so [onStart] looks up the trip.
 * With none left the dialog stays away and nothing starts.
 */
@Composable
internal fun rememberExternalTripStarter(tripId: String?, onStart: () -> Unit, onDenied: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    // It belongs to this trip: the next one is not to begin with a question that was left open.
    var isOverlayExplained by rememberSaveable(tripId) { mutableStateOf(false) }

    val finish: () -> Unit = {
        isOverlayExplained = false
        val problem = externalTripProblem(context)
        when {
            tripId == null -> Unit
            problem == null -> onStart()
            else -> onDenied(problem)
        }
    }
    val askForOverlay: () -> Unit = {
        if (AndroidLocationProvider.hasFineLocationPermission(context) && asksForOverlay(context)) {
            isOverlayExplained = true
        } else {
            finish()
        }
    }

    val overlaySettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { finish() }
    val askForPermissions = rememberPermissionQuestion(askForOverlay)
    if (isOverlayExplained && tripId != null) {
        OverlayPermissionDialog(
            onOpenSettings = {
                isOverlayExplained = false
                runCatching { overlaySettings.launch(overlaySettingsIntent(context)) }.onFailure { finish() }
            },
            onSkip = { AppSettingsStore(context).markOverlayDeclined(); finish() }
                .takeIf { NavigationControlAvailability.hasExternalTripControl(context) },
            onDismiss = { isOverlayExplained = false },
        )
    }
    return {
        val missing = externalTripRuntimePermissions(
            hasPreciseLocation = AndroidLocationProvider.hasFineLocationPermission(context),
            hasNotifications = hasNotificationPermission(context),
        )
        if (missing.isEmpty()) askForOverlay() else askForPermissions(missing)
    }
}

/** Whoever was content with the notification is not asked at every start, only once there is none either. */
private fun asksForOverlay(context: Context): Boolean = !NavigationControlAvailability.canShowOverlay(context) &&
    !(NavigationControlAvailability.notificationsVisible(context) && AppSettingsStore(context).hasDeclinedOverlay())

/** [onSkip] starts without the floating window; it is missing where notifications are refused too. */
@Composable
private fun OverlayPermissionDialog(onOpenSettings: () -> Unit, onSkip: (() -> Unit)?, onDismiss: () -> Unit) = InkDialog(
    onDismissRequest = onDismiss,
    title = { Text(ExternalMapCopy.OVERLAY_TITLE) },
    text = { Text(ExternalMapCopy.OVERLAY_BODY) },
    confirmButton = { DialogAction(SettingsCopy.OPEN_SYSTEM_SETTINGS, onOpenSettings, primary = true) },
    dismissButton = {
        if (onSkip != null) DialogAction(ExternalMapCopy.OVERLAY_SKIP, onSkip) else DialogAction(CommonCopy.CANCEL, onDismiss)
    },
)

@SuppressLint("InlinedApi")
internal fun externalTripRuntimePermissions(hasPreciseLocation: Boolean, hasNotifications: Boolean): List<String> = buildList {
    if (!hasPreciseLocation) {
        // Android only offers the precise choice when both are asked for together.
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    if (!hasNotifications) add(Manifest.permission.POST_NOTIFICATIONS)
}

/** Why a trip can not start in a map app; null when it can. */
internal fun externalTripProblem(context: Context): String? = externalTripProblem(
    hasPreciseLocation = AndroidLocationProvider.hasFineLocationPermission(context),
    hasControl = NavigationControlAvailability.hasExternalTripControl(context),
)

/** What the user can allow after [externalTripProblem] has said what is missing. */
internal fun externalTripNeed(context: Context): TripNeed =
    if (AndroidLocationProvider.hasFineLocationPermission(context)) TripNeed.CONTROL else TripNeed.EXACT_LOCATION

internal fun externalTripProblem(hasPreciseLocation: Boolean, hasControl: Boolean): String? = when {
    !hasPreciseLocation -> ExternalMapCopy.NEED_PRECISE_LOCATION
    !hasControl -> ExternalMapCopy.NEED_CONTROL
    else -> null
}

internal fun overlaySettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())

internal fun notificationSettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
