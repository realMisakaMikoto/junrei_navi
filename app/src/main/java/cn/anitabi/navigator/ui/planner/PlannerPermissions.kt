package cn.anitabi.navigator.ui.planner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import cn.anitabi.navigator.ui.copy.PermissionCopy

/** In-app guidance needs a location fix and a visible notification to keep running in the background. */
@SuppressLint("InlinedApi")
internal fun navigationRuntimePermissions(
    hasLocation: Boolean,
    hasNotifications: Boolean,
): List<String> = buildList {
    if (!hasLocation) {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    if (!hasNotifications) add(Manifest.permission.POST_NOTIFICATIONS)
}

internal fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

internal fun navigationPermissionError(
    hasLocation: Boolean,
    hasNotifications: Boolean,
): String? = when {
    !hasLocation && !hasNotifications -> PermissionCopy.NAV_LOCATION_AND_NOTIFICATIONS
    !hasLocation -> PermissionCopy.NAV_LOCATION
    !hasNotifications -> PermissionCopy.NAV_NOTIFICATIONS
    else -> null
}
