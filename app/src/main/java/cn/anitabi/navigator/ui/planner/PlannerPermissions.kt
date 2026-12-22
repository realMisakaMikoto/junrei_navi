package cn.anitabi.navigator.ui.planner

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.ui.copy.PermissionCopy

private val LOCATION_PERMISSIONS =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/**
 * What to ask for before guidance in the app starts. It cannot do without the position. The
 * notification only shows it on the lock screen, so a trip starts without that one as well.
 */
@SuppressLint("InlinedApi")
internal fun navigationRuntimePermissions(hasLocation: Boolean, asksForNotifications: Boolean): List<String> = buildList {
    if (!hasLocation) addAll(LOCATION_PERMISSIONS)
    if (asksForNotifications) add(Manifest.permission.POST_NOTIFICATIONS)
}

internal fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

/** The question is put once: after a refusal Android would show an explanation first, and this stays quiet. */
@SuppressLint("InlinedApi")
private fun asksForNotifications(activity: Activity?): Boolean =
    activity != null && !hasNotificationPermission(activity) &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)

/** Asks for the position if the app may not have it yet, and tells the block given to the result whether it may. */
@Composable
internal fun rememberLocationRequest(): ((isAllowed: Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val answer = pending
        pending = null
        answer?.invoke(AndroidLocationProvider.hasLocationPermission(context))
    }
    return { answer ->
        if (AndroidLocationProvider.hasLocationPermission(context)) {
            answer(true)
        } else {
            pending = answer
            launcher.launch(LOCATION_PERMISSIONS.toTypedArray())
        }
    }
}

/** Starts guidance in the app for the plan given to the result, after asking for what is missing. */
@Composable
internal fun rememberGuidanceStarter(onStart: (TourPlan) -> Unit, onDenied: (String) -> Unit): (TourPlan) -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var pending by remember { mutableStateOf<TourPlan?>(null) }
    fun startOrExplain(plan: TourPlan) =
        if (AndroidLocationProvider.hasLocationPermission(context)) onStart(plan) else onDenied(PermissionCopy.NAV_LOCATION)

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val plan = pending
        pending = null
        if (plan != null) startOrExplain(plan)
    }
    return { plan ->
        val missing = navigationRuntimePermissions(
            hasLocation = AndroidLocationProvider.hasLocationPermission(context),
            asksForNotifications = asksForNotifications(activity),
        )
        if (missing.isEmpty()) {
            startOrExplain(plan)
        } else {
            pending = plan
            launcher.launch(missing.toTypedArray())
        }
    }
}

/** Whether what the message about [problem] asked for has been allowed or switched on since. */
internal fun isSolved(context: Context, problem: PlannerProblem, plan: TourPlan?): Boolean = when (problem) {
    PlannerProblem.START_LOCATION -> AndroidLocationProvider.hasLocationPermission(context)
    PlannerProblem.LOCATION_OFF ->
        context.getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) == true
    PlannerProblem.NAVIGATION -> if (plan?.externalMap == null) {
        AndroidLocationProvider.hasLocationPermission(context)
    } else {
        externalTripProblem(
            hasPreciseLocation = AndroidLocationProvider.hasFineLocationPermission(context),
            hasControl = NavigationControlAvailability.hasExternalTripControl(context),
        ) == null
    }
    PlannerProblem.ROUTE, PlannerProblem.ROUTE_SERVICE, PlannerProblem.NO_POSITION, PlannerProblem.SAVE -> false
}
