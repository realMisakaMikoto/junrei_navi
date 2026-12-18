package cn.anitabi.navigator.ui.settings

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.LocationCheckConclusion
import cn.anitabi.navigator.navigation.LocationCheckReport
import cn.anitabi.navigator.navigation.conclusion
import cn.anitabi.navigator.navigation.details
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Space
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** No check has finished yet; check numbers start at zero. */
private const val NONE_FINISHED = -1

/**
 * Asks every system location provider once and says what came back: one plain sentence, then
 * details to copy. The check starts when the page opens and is cancelled when the page leaves.
 * Nothing is logged, stored or sent; the result is only on this page and in what the user copies.
 */
@Composable
internal fun LocationCheckScreen(
    onBack: () -> Unit,
    check: suspend () -> LocationCheckReport = rememberPlatformLocationCheck(),
) {
    var requested by rememberSaveable { mutableIntStateOf(0) }
    var finished by rememberSaveable { mutableIntStateOf(NONE_FINISHED) }
    var conclusion by rememberSaveable { mutableStateOf<LocationCheckConclusion?>(null) }
    var details by rememberSaveable { mutableStateOf("") }
    val currentCheck by rememberUpdatedState(check)

    BackHandler(onBack = onBack)
    LaunchedEffect(requested) {
        // A finished check restored after a rotation stays on screen instead of running again.
        if (finished == requested) return@LaunchedEffect
        val report = try {
            currentCheck()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The page says the check did not finish; nothing about it is logged.
            null
        }
        conclusion = report?.conclusion()
        details = report?.details().orEmpty()
        finished = requested
    }

    val running = finished != requested
    val c = LocalAppColors.current
    Column(Modifier.fillMaxSize().background(c.surface)) {
        LocationCheckHeader(onBack)
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = Space.l, end = Space.l, bottom = Space.xxl),
            ) {
                Text(
                    if (running) SettingsCopy.LOCATION_CHECK_RUNNING else conclusion.sentence(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.ink,
                    modifier = Modifier.padding(vertical = Space.l).semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (!running) LocationCheckResult(details, onAgain = { requested++ })
                Notice(SettingsCopy.LOCATION_CHECK_PRIVACY)
            }
        }
    }
}

@Composable
private fun LocationCheckHeader(onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(Icons.AutoMirrored.Rounded.ArrowBack, CommonCopy.BACK, onBack)
        Text(
            SettingsCopy.LOCATION_CHECK,
            style = MaterialTheme.typography.titleLarge,
            color = LocalAppColors.current.ink,
            modifier = Modifier.padding(start = Space.xs).semantics { heading() },
        )
    }
}

/** The two actions and, when the check produced one, the report to read, select or copy. */
@Composable
private fun LocationCheckResult(details: String, onAgain: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copyFailed by remember(details) { mutableStateOf(false) }

    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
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

private fun LocationCheckConclusion?.sentence(): String = when (this) {
    null -> SettingsCopy.LOCATION_CHECK_FAILED
    LocationCheckConclusion.NO_PERMISSION -> SettingsCopy.LOCATION_CHECK_NO_PERMISSION
    LocationCheckConclusion.LOCATION_OFF -> SettingsCopy.LOCATION_CHECK_OFF
    LocationCheckConclusion.NETWORK_WORKS -> SettingsCopy.LOCATION_CHECK_NETWORK_WORKS
    LocationCheckConclusion.APPROXIMATE_ONLY -> SettingsCopy.LOCATION_CHECK_APPROXIMATE
    LocationCheckConclusion.SATELLITE_ONLY -> SettingsCopy.LOCATION_CHECK_SATELLITE_ONLY
    LocationCheckConclusion.NOTHING -> SettingsCopy.LOCATION_CHECK_NOTHING
}

@Composable
private fun rememberPlatformLocationCheck(): suspend () -> LocationCheckReport {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        {
            // Both at once: the system providers take up to twenty seconds, AMap up to ten.
            coroutineScope {
                val services = async { (context as? AnitabiApplication)?.container?.liveLocation?.servicesCheck() }
                AndroidLocationProvider(context).checkLocation().copy(services = services.await())
            }
        }
    }
}
