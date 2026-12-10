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
    !hasLocation && !hasNotifications -> "需要定位和通知权限才能开始导航"
    !hasLocation -> "需要定位权限才能开始导航"
    !hasNotifications -> "需要通知权限才能在锁屏和后台持续导航"
    else -> null
}

internal fun externalTransitPermissionError(
    hasFineLocation: Boolean,
    hasVisibleControl: Boolean,
    strategy: TransitExecutionStrategy = TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN,
): String? = when {
    !hasFineLocation && !hasVisibleControl ->
        "需要精确定位，并至少启用悬浮窗或可见的导航通知"
    !hasFineLocation -> when (strategy) {
        TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND -> "需要精确定位权限才能开始高德地图分段导航"
        TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN -> "需要精确定位权限才能开始日本公交分段导航"
        TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES -> "需要精确定位权限才能开始外部分段导航"
    }
    !hasVisibleControl -> "请至少启用悬浮窗或可见的导航通知"
    else -> null
}

internal fun requiresGoogleNavigationTerms(plan: TourPlan): Boolean =
    plan.mapProvider == MapProvider.GOOGLE &&
        plan.executionStrategy == TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES &&
        plan.mode != TravelMode.TRANSIT

internal fun externalMapControlMessage(strategy: TransitExecutionStrategy): String = when (strategy) {
    TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND ->
        "通知当前不可见，请授权悬浮窗作为高德地图分段导航控制入口"
    TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN ->
        "通知当前不可见，请授权悬浮窗作为日本公交控制入口"
    TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES ->
        "通知当前不可见，请授权悬浮窗作为外部分段导航控制入口"
}

internal fun externalMapStartFailureMessage(strategy: TransitExecutionStrategy): String = when (strategy) {
    TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND -> "无法开始高德地图分段导航"
    TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN -> "无法开始日本公交分段导航"
    TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES -> "无法开始外部分段导航"
}

internal fun overlaySettingsIntent(context: Context): Intent =
    Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        "package:${context.packageName}".toUri(),
    )
