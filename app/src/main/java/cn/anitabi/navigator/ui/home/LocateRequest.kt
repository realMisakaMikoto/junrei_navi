package cn.anitabi.navigator.ui.home

import android.Manifest
import android.app.Activity
import android.content.Context
import android.location.LocationManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.app.ActivityCompat
import androidx.core.location.LocationManagerCompat
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.settings.openAppSettings
import cn.anitabi.navigator.ui.settings.openLocationSettings

private val LOCATION_PERMISSIONS =
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/** What keeps the position from the app until the user changes it in the system settings. */
internal enum class LocateHelp(val title: String, val text: String) {
    /** Android no longer asks the user for the permission. */
    PERMISSION(HomeCopy.LOCATION_REFUSED, HomeCopy.LOCATION_REFUSED_HELP),

    /** The location is switched off for the whole phone. */
    SWITCH(HomeCopy.LOCATION_OFF, HomeCopy.LOCATION_OFF_HELP),
}

/** What 定位 does next. */
internal sealed interface LocateStep {
    /** Reads the position, or says in a message what is missing for it. */
    data object Locate : LocateStep

    /** Lets Android put its question. */
    data object Ask : LocateStep

    data class Help(val help: LocateHelp) : LocateStep
}

/** What the phone lets the app do about the position at this moment. */
internal data class LocateAccess(val isAllowed: Boolean, val isSwitchedOn: Boolean) {
    fun next(): LocateStep = when {
        !isAllowed -> LocateStep.Ask
        !isSwitchedOn -> LocateStep.Help(LocateHelp.SWITCH)
        else -> LocateStep.Locate
    }

    /**
     * What follows the answer to Android's question. Android wants a reason shown only between the
     * first refusal and the second; after that it refuses by itself, and the user sees nothing. So
     * a refusal without a reason due before or after it came from Android, and asking again would
     * lead nowhere.
     */
    fun afterAnswer(wasReasonDue: Boolean, isReasonDue: Boolean): LocateStep = when {
        isAllowed -> next()
        wasReasonDue || isReasonDue -> LocateStep.Locate
        else -> LocateStep.Help(LocateHelp.PERMISSION)
    }

    fun solves(help: LocateHelp): Boolean = when (help) {
        LocateHelp.PERMISSION -> isAllowed
        LocateHelp.SWITCH -> isSwitchedOn
    }
}

private fun locateAccess(context: Context) = LocateAccess(
    isAllowed = AndroidLocationProvider.hasLocationPermission(context),
    isSwitchedOn = context.getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) == true,
)

private fun isReasonDue(activity: Activity?): Boolean =
    activity != null && LOCATION_PERMISSIONS.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }

/**
 * What a tap on 定位 does: [onLocate] when nothing is in the way, Android's question while it
 * still puts one, and [onHelp] when only the system settings are left.
 */
@Composable
internal fun rememberLocateAction(onHelp: (LocateHelp) -> Unit, onLocate: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val help by rememberUpdatedState(onHelp)
    val locate by rememberUpdatedState(onLocate)
    var wasReasonDue by rememberSaveable { mutableStateOf(false) }
    val question = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        // A second tap while the question is on its way is answered with nothing; the first one still gets its answer.
        if (answers.isEmpty()) return@rememberLauncherForActivityResult
        val step = locateAccess(context).afterAnswer(wasReasonDue, isReasonDue(activity))
        if (step is LocateStep.Help) help(step.help) else locate()
    }
    return remember(context, activity, question) {
        {
            when (val step = locateAccess(context).next()) {
                LocateStep.Locate -> locate()
                LocateStep.Ask -> {
                    wasReasonDue = isReasonDue(activity)
                    question.launch(LOCATION_PERMISSIONS)
                }
                is LocateStep.Help -> help(step.help)
            }
        }
    }
}

/** Leads to the page in the system settings that [help] is about; [onSolved] once the user has changed it there. */
@Composable
internal fun LocateHelpPrompt(help: LocateHelp, onSolved: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LocateHelpDialog(
        help = help,
        isSolved = { locateAccess(context).solves(help) },
        onSolved = onSolved,
        onOpenSettings = { if (help == LocateHelp.SWITCH) openLocationSettings(context) else openAppSettings(context) },
        onDismiss = onDismiss,
    )
}

/**
 * [onOpenSettings] tells whether a page opened. The dialog waits behind it, so that a user who
 * comes back without having found the way can go there again.
 */
@Composable
internal fun LocateHelpDialog(
    help: LocateHelp,
    isSolved: () -> Boolean,
    onSolved: () -> Unit,
    onOpenSettings: () -> Boolean,
    onDismiss: () -> Unit,
) {
    var didNotOpen by rememberSaveable(help) { mutableStateOf(false) }
    InkDialog(
        onDismissRequest = onDismiss,
        title = { Text(help.title) },
        text = {
            SolvedWatch(isSolved, onSolved)
            Text(
                if (didNotOpen) SettingsCopy.OPEN_FAILED else help.text,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        confirmButton = { DialogAction(SettingsCopy.OPEN_SYSTEM_SETTINGS, { didNotOpen = !onOpenSettings() }, primary = true) },
        dismissButton = { DialogAction(PermissionCopy.NOT_NOW, onDismiss) },
    )
}

/**
 * Looks again whenever the dialog is in front again: after the system settings, and after the
 * quick settings, which have the location switch and never stop the app.
 */
@Composable
private fun SolvedWatch(isSolved: () -> Boolean, onSolved: () -> Unit) {
    val solved by rememberUpdatedState(isSolved)
    val goOn by rememberUpdatedState(onSolved)
    val isInFront = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(isInFront) { if (isInFront && solved()) goOn() }
}
