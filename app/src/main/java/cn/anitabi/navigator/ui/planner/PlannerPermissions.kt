package cn.anitabi.navigator.ui.planner

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.settings.isLocationSwitchedOn

private val LOCATION_PERMISSIONS =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/**
 * What to ask for before guidance in the app starts. It follows the exact position, so that is asked
 * for also where a rough one is allowed. The notification only shows it on the lock screen, so a trip
 * starts without that one as well.
 */
@SuppressLint("InlinedApi")
internal fun navigationRuntimePermissions(hasPreciseLocation: Boolean, asksForNotifications: Boolean): List<String> = buildList {
    if (!hasPreciseLocation) addAll(LOCATION_PERMISSIONS)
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

/**
 * Lets Android put its question about permissions, and calls [onAnswered] once the user has answered.
 * The question stays open when the phone is turned, but the page is made anew and gets the answer
 * without knowing any longer what it was for. So everything that is asked for has a question of its own.
 *
 * [onAnswered] has to be a lambda. References to a local function are equal whatever it has captured,
 * and Compose would keep the first one, which knows of no trip where the page was there before it.
 */
@Composable
internal fun rememberPermissionQuestion(onAnswered: () -> Unit): (List<String>) -> Unit {
    val question = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        // Android answers a question put while one is open with nothing, at once. The open one is answered later.
        if (answers.isNotEmpty()) onAnswered()
    }
    return { permissions -> question.launch(permissions.toTypedArray()) }
}

/**
 * Asks for the position if the app may not have it yet, and tells [onAnswer] whether it may. Where the
 * exact one is better ([wantsExact]), a user who allowed a rough one is asked for that as well, and may
 * keep to it. That never goes on for long: after two refusals Android gives the answer by itself.
 */
@Composable
internal fun rememberLocationRequest(wantsExact: Boolean = false, onAnswer: (isAllowed: Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val ask = rememberPermissionQuestion { onAnswer(AndroidLocationProvider.hasLocationPermission(context)) }
    return {
        val hasIt = if (wantsExact) {
            AndroidLocationProvider.hasFineLocationPermission(context)
        } else {
            AndroidLocationProvider.hasLocationPermission(context)
        }
        if (hasIt) onAnswer(true) else ask(LOCATION_PERMISSIONS)
    }
}

/**
 * Starts guidance in the app for the trip [tripId], after asking for what is missing. A rough position
 * is enough to start: the timetable and the user lead through such a trip. The page may have been made
 * anew by the time of the answer, so [onStart] looks up the trip. With none left nothing starts.
 */
@Composable
internal fun rememberGuidanceStarter(tripId: String?, onStart: () -> Unit, onDenied: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val startOrExplain: () -> Unit = {
        when {
            tripId == null -> Unit
            AndroidLocationProvider.hasLocationPermission(context) -> onStart()
            else -> onDenied(PermissionCopy.NAV_LOCATION)
        }
    }
    val ask = rememberPermissionQuestion(startOrExplain)
    return {
        val missing = navigationRuntimePermissions(
            hasPreciseLocation = AndroidLocationProvider.hasFineLocationPermission(context),
            asksForNotifications = asksForNotifications(activity),
        )
        if (missing.isEmpty()) startOrExplain() else ask(missing)
    }
}

/**
 * Looks whether what the page tells [about] still holds, each time the user may have changed it: when
 * the page is resumed, and when its window gets the focus back. The quick settings only take the focus.
 */
@Composable
internal fun LookAgain(vararg about: Any?, look: () -> Unit) {
    val latestLook by rememberUpdatedState(look)
    LifecycleResumeEffect(*about, LocalWindowInfo.current.isWindowFocused) {
        latestLook()
        onPauseOrDispose { }
    }
}

/** Whether what the message about [problem] asked for has been allowed or switched on since. */
internal fun isSolved(context: Context, problem: PlannerProblem, plan: TourPlan?): Boolean = when (problem) {
    PlannerProblem.START_LOCATION -> AndroidLocationProvider.hasLocationPermission(context)
    PlannerProblem.LOCATION_OFF -> isLocationSwitchedOn(context)
    PlannerProblem.NAVIGATION -> mayStartTrip(context, isForMapApp = plan?.externalMap != null)
    PlannerProblem.ROUTE, PlannerProblem.ROUTE_SERVICE, PlannerProblem.NO_POSITION, PlannerProblem.SAVE -> false
}

/** Whether the app has all it needs to lead a trip, by itself or together with a map app. */
internal fun mayStartTrip(context: Context, isForMapApp: Boolean): Boolean =
    if (isForMapApp) externalTripProblem(context) == null else AndroidLocationProvider.hasLocationPermission(context)
