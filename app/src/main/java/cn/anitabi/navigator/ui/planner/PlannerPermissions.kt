package cn.anitabi.navigator.ui.planner

import android.annotation.SuppressLint
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TravelMode
import androidx.core.net.toUri
import cn.anitabi.navigator.ui.copy.PermissionCopy

@SuppressLint("InlinedApi")
internal fun externalTransitRuntimePermissions(
    hasFineLocation: Boolean,
    requestNotificationPermission: Boolean,
): List<String> = buildList {
    if (!hasFineLocation) {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    if (requestNotificationPermission) add(Manifest.permission.POST_NOTIFICATIONS)
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun navigationPermissionError(
    hasLocation: Boolean,
    hasNotifications: Boolean,
): String? = when {
    !hasLocation && !hasNotifications -> PermissionCopy.NAV_LOCATION_AND_NOTIFICATIONS
    !hasLocation -> PermissionCopy.NAV_LOCATION
    !hasNotifications -> PermissionCopy.NAV_NOTIFICATIONS
    else -> null
}

internal fun externalTransitPermissionError(
    hasFineLocation: Boolean,
    hasVisibleControl: Boolean,
    strategy: TransitExecutionStrategy = TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN,
): String? = when {
    !hasFineLocation && !hasVisibleControl ->
        PermissionCopy.HANDOFF_BOTH
    !hasFineLocation -> when (strategy) {
        TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND -> PermissionCopy.HANDOFF_FINE_AMAP
        TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN -> PermissionCopy.HANDOFF_FINE_JAPAN
        TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES -> PermissionCopy.HANDOFF_FINE
    }
    !hasVisibleControl -> PermissionCopy.HANDOFF_CONTROL
    else -> null
}

internal fun requiresGoogleNavigationTerms(plan: TourPlan): Boolean =
    plan.mapProvider == MapProvider.GOOGLE &&
        plan.executionStrategy == TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES &&
        plan.mode != TravelMode.TRANSIT

internal fun externalMapControlMessage(strategy: TransitExecutionStrategy): String = when (strategy) {
    TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND ->
        PermissionCopy.CONTROL_AMAP
    TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN ->
        PermissionCopy.CONTROL_JAPAN
    TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES ->
        PermissionCopy.CONTROL
}

internal fun externalMapStartFailureMessage(strategy: TransitExecutionStrategy): String = when (strategy) {
    TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND -> PermissionCopy.START_FAILED_AMAP
    TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN -> PermissionCopy.START_FAILED_JAPAN
    TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES -> PermissionCopy.START_FAILED
}

internal fun overlaySettingsIntent(context: Context): Intent =
    Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        "package:${context.packageName}".toUri(),
    )
