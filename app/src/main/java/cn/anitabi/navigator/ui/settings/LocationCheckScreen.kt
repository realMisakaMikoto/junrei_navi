package cn.anitabi.navigator.ui.settings

import android.Manifest
import android.app.Activity
import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.app.ActivityCompat
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.LocationCheckConclusion
import cn.anitabi.navigator.navigation.LocationCheckReport
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.planner.rememberLocationRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Asks every system location provider once and says what came back: one plain sentence, the one
 * thing that helps, then details to copy. The check starts when the page opens and is cancelled
 * when the page leaves. The result is only on this page and in what the user copies. It ends with how
 * the sources did in the last hours, which the phone keeps without any position.
 */
@Composable
internal fun LocationCheckScreen(
    onBack: () -> Unit,
    check: suspend () -> LocationCheckReport = rememberPlatformLocationCheck(),
    access: () -> LocationAccess = rememberLocationAccess(),
) {
    var progress by rememberSaveable(stateSaver = LocationCheckProgress.Saver) { mutableStateOf(LocationCheckProgress()) }
    val currentCheck by rememberUpdatedState(check)
    val currentAccess by rememberUpdatedState(access)
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused

    BackHandler(onBack = onBack)
    LaunchedEffect(progress.requested) {
        // A finished check restored after a rotation stays on screen instead of running again.
        if (!progress.isRunning) return@LaunchedEffect
        val report = reportOrNull(currentCheck)
        progress = progress.finish(report)
    }
    // The quick settings with the location switch take the focus of the window but never stop the page.
    LaunchedEffect(isWindowFocused) { if (isWindowFocused) progress = progress.comeBack(currentAccess()) }

    SettingsPage(SettingsCopy.LOCATION_CHECK, onBack) {
        Text(
            if (progress.isRunning) SettingsCopy.LOCATION_CHECK_RUNNING else progress.sentence(),
            style = MaterialTheme.typography.bodyLarge,
            color = LocalAppColors.current.ink,
            modifier = Modifier.padding(vertical = Space.l).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!progress.isRunning) {
            LocationCheckHelpButton(progress, onProgress = { progress = it })
            LocationCheckResult(progress.details, onAgain = { progress = progress.again() })
        }
        Notice(SettingsCopy.LOCATION_CHECK_PRIVACY)
    }
}

/** Null when the check broke off. The page says so; nothing about it is logged. */
private suspend fun reportOrNull(check: suspend () -> LocationCheckReport): LocationCheckReport? = try {
    check()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** The way out of what the check found: the permission, or the system page where the rest is changed. */
@Composable
private fun LocationCheckHelpButton(progress: LocationCheckProgress, onProgress: (LocationCheckProgress) -> Unit) {
    val help = progress.help ?: return
    val context = LocalContext.current
    val activity = LocalActivity.current
    val requestLocation = rememberLocationRequest { isAllowed ->
        onProgress(if (isAllowed) progress.again() else progress.refuse(asksAgain = activity.asksForLocationAgain()))
    }
    InkButton(
        if (help == LocationCheckHelp.ASK) SettingsCopy.LOCATION_CHECK_ALLOW else SettingsCopy.OPEN_SYSTEM_SETTINGS,
        onClick = {
            when (help) {
                LocationCheckHelp.ASK -> requestLocation()
                LocationCheckHelp.APP_SETTINGS -> onProgress(progress.goToSettings(opened = openAppSettings(context)))
                LocationCheckHelp.LOCATION_SETTINGS -> onProgress(progress.goToSettings(opened = openLocationSettings(context)))
            }
        },
        modifier = Modifier.fillMaxWidth().padding(bottom = Space.s),
    )
    if (progress.settingsFailed) Notice(SettingsCopy.OPEN_FAILED, warning = true)
}

/** The two actions and, when the check produced one, the report to read, select or copy. */
@Composable
private fun LocationCheckResult(details: String, onAgain: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copyFailed by remember(details) { mutableStateOf(false) }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (details.isNotEmpty()) {
            OutlineButton(SettingsCopy.LOCATION_CHECK_COPY, onClick = {
                scope.launch {
                    copyFailed = try {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(SettingsCopy.LOCATION_CHECK, details)))
                        false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        true
                    }
                }
            })
        }
        OutlineButton(SettingsCopy.LOCATION_CHECK_AGAIN, onClick = onAgain)
    }
    if (copyFailed) Notice(SettingsCopy.LOCATION_CHECK_COPY_FAILED, warning = true)
    if (details.isNotEmpty()) {
        SectionTitle(SettingsCopy.LOCATION_CHECK_DETAILS)
        SelectionContainer {
            Text(details, style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.ink)
        }
    }
}

private fun LocationCheckProgress.sentence(): String = when (conclusion) {
    null -> SettingsCopy.LOCATION_CHECK_FAILED
    LocationCheckConclusion.NO_PERMISSION ->
        if (isRefused) SettingsCopy.LOCATION_CHECK_REFUSED else SettingsCopy.LOCATION_CHECK_NO_PERMISSION
    LocationCheckConclusion.LOCATION_OFF -> SettingsCopy.LOCATION_CHECK_OFF
    LocationCheckConclusion.NETWORK_WORKS -> SettingsCopy.LOCATION_CHECK_NETWORK_WORKS
    LocationCheckConclusion.APPROXIMATE_ONLY -> SettingsCopy.LOCATION_CHECK_APPROXIMATE
    LocationCheckConclusion.SATELLITE_ONLY -> SettingsCopy.LOCATION_CHECK_SATELLITE_ONLY
    LocationCheckConclusion.NOTHING -> SettingsCopy.LOCATION_CHECK_NOTHING
}

/** Whether Android will put the question to the user another time after a refusal. */
private fun Activity?.asksForLocationAgain(): Boolean =
    this != null && ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.ACCESS_FINE_LOCATION)

@Composable
private fun rememberLocationAccess(): () -> LocationAccess {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        {
            LocationAccess(
                isAllowed = AndroidLocationProvider.hasLocationPermission(context),
                isPrecise = AndroidLocationProvider.hasFineLocationPermission(context),
                isSwitchedOn = isLocationSwitchedOn(context),
            )
        }
    }
}

@Composable
private fun rememberPlatformLocationCheck(): suspend () -> LocationCheckReport {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        {
            // Both at once: the system providers take up to twenty seconds, Baidu up to ten.
            coroutineScope {
                val live = (context as? AnitabiApplication)?.container?.liveLocation
                // Read first: the check itself makes the sources answer once more.
                val trace = live?.trace?.recent().orEmpty()
                val services = async { live?.servicesCheck() }
                AndroidLocationProvider(context).checkLocation().copy(services = services.await(), trace = trace)
            }
        }
    }
}
