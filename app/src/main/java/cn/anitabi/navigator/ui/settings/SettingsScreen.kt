package cn.anitabi.navigator.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.telemetry.TelemetryConsentController
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.KeyCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.UpdateCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.PageBar
import cn.anitabi.navigator.ui.design.PageTitle
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.SwitchRow
import cn.anitabi.navigator.ui.design.ValueRow
import cn.anitabi.navigator.update.UpdateFailure
import cn.anitabi.navigator.update.UpdateState

internal const val REPOSITORY_URL = "https://github.com/realMisakaMikoto/junrei_navi/blob/main"
private const val LICENSE_URL = "$REPOSITORY_URL/LICENSE"
private const val PRIVACY_URL = "$REPOSITORY_URL/PRIVACY.md"
internal val CONTENT_MAX_WIDTH = 640.dp

private val AppearanceOrder = listOf(AppAppearance.SYSTEM, AppAppearance.LIGHT, AppAppearance.DARK)
private val AppearanceLabels = listOf(SettingsCopy.FOLLOW_SYSTEM, SettingsCopy.LIGHT, SettingsCopy.DARK)

/** Where each data source's terms live; the anitabi licence needs its attribution kept visible. */
private val Sources = listOf(
    SettingsCopy.SOURCE_ANITABI to "https://github.com/anitabi/anitabi.cn-document/blob/main/api.md",
    SettingsCopy.SOURCE_BANGUMI to "https://bangumi.github.io/api/",
    SettingsCopy.SOURCE_MAPBOX to "https://www.mapbox.com/about/maps/",
    SettingsCopy.SOURCE_OSM to "https://www.openstreetmap.org/copyright",
    SettingsCopy.SOURCE_GOOGLE to "https://developers.google.com/maps/documentation/routes",
    SettingsCopy.SOURCE_AMAP to "https://lbs.amap.com/api/webservice/summary",
    SettingsCopy.SOURCE_TRANSITOUS to "https://transitous.org/sources/",
    SettingsCopy.SOURCE_FIREBASE to "https://firebase.google.com/",
)

private enum class SettingsDialog { SOURCES }

/** One plain page: appearance, map, routes, privacy, navigation, places and about. */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    telemetryConsentController: TelemetryConsentController,
    appearance: AppAppearance = AppAppearance.SYSTEM,
    onAppearanceChange: (AppAppearance) -> Unit = {},
    imageMarkersEnabled: Boolean = true,
    onImageMarkersEnabledChange: (Boolean) -> Unit = {},
    placesUpdating: Boolean = false,
    onUpdatePlaces: (() -> Unit)? = null,
    update: UpdateState = UpdateState.Idle,
    onUpdate: (() -> Unit)? = null,
    /** Whether the user agreed to AMap location; null on a build that cannot use it, which hides the switch. */
    amapLocationEnabled: Boolean? = null,
    onAmapLocationChange: (Boolean) -> Unit = {},
    routeSource: RouteSource = RouteSource.OFFICIAL,
    onRouteService: () -> Unit = {},
) {
    val c = LocalAppColors.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val openLink: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }
    var telemetry by remember(telemetryConsentController) { mutableStateOf(telemetryConsentController.currentConsent()) }
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    var openFailed by rememberSaveable { mutableStateOf(false) }
    var locationCheckOpen by rememberSaveable { mutableStateOf(false) }
    // Remembered outside the two pages so the list is where it was when the check closes.
    val listScroll = rememberScrollState()
    val density = LocalDensity.current

    // The check is a page of its own, pushed on top of the list and taken off again the same way.
    AnimatedContent(
        targetState = locationCheckOpen,
        modifier = Modifier.fillMaxSize().background(c.surface),
        transitionSpec = { Motion.pageEnter(density, forward = targetState) togetherWith Motion.pageExit(density, forward = targetState) },
        label = "settings page",
    ) { checking ->
    if (checking) {
        LocationCheckScreen(onBack = { locationCheckOpen = false })
        return@AnimatedContent
    }

    Column(Modifier.fillMaxSize().background(c.surface).testTag(TestTags.SETTINGS)) {
        PageBar(CommonCopy.BACK, onBack)
        Box(Modifier.fillMaxSize().verticalScroll(listScroll).testTag(TestTags.SETTINGS_CONTENT), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = Space.l, end = Space.l, bottom = Space.xxl),
            ) {
                PageTitle(SettingsCopy.TITLE)
                SectionTitle(SettingsCopy.LOOK)
                Segmented(
                    options = AppearanceLabels,
                    selected = AppearanceOrder.indexOf(appearance).coerceAtLeast(0),
                    onSelect = { index -> onAppearanceChange(AppearanceOrder[index]) },
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.APPEARANCE_SETTINGS),
                )

                SectionTitle(SettingsCopy.MAP)
                RowGroup { SwitchRow(SettingsCopy.SHOW_SCREENSHOTS, imageMarkersEnabled, onImageMarkersEnabledChange) }

                SectionTitle(SettingsCopy.ROUTES)
                RowGroup {
                    SettingRow(
                        KeyCopy.TITLE,
                        onClick = onRouteService,
                        value = KeyCopy.name(routeSource),
                        modifier = Modifier.testTag(TestTags.ROUTE_SERVICE_ENTRY),
                    )
                }

                SectionTitle(SettingsCopy.PRIVACY)
                RowGroup {
                    SwitchRow(SettingsCopy.ANALYTICS, telemetry.analyticsEnabled, { enabled ->
                        telemetryConsentController.setAnalyticsConsent(enabled)
                        telemetry = telemetry.copy(analyticsEnabled = enabled)
                    })
                    SwitchRow(SettingsCopy.CRASH_REPORTS, telemetry.crashlyticsEnabled, { enabled ->
                        telemetryConsentController.setCrashlyticsConsent(enabled)
                        telemetry = telemetry.copy(crashlyticsEnabled = enabled)
                    })
                    if (amapLocationEnabled != null) {
                        SwitchRow(SettingsCopy.AMAP_LOCATION, amapLocationEnabled, onAmapLocationChange)
                    }
                }

                SectionTitle(SettingsCopy.NAVIGATION)
                RowGroup {
                    SettingRow(
                        SettingsCopy.BACKGROUND_NAV,
                        onClick = { openFailed = !openBackgroundSettings(context) },
                        value = SettingsCopy.OPEN_SYSTEM_SETTINGS,
                    )
                    SettingRow(SettingsCopy.LOCATION_CHECK, onClick = { locationCheckOpen = true })
                }
                if (openFailed) Notice(SettingsCopy.OPEN_FAILED, warning = true)

                if (onUpdatePlaces != null) {
                    SectionTitle(SettingsCopy.PLACES)
                    RowGroup {
                        SettingRow(
                            SettingsCopy.UPDATE_PLACES,
                            onClick = { if (!placesUpdating) onUpdatePlaces() },
                            value = CommonCopy.LOADING.takeIf { placesUpdating },
                        )
                    }
                }

                SectionTitle(SettingsCopy.ABOUT)
                RowGroup {
                    ValueRow(SettingsCopy.version(BuildConfig.VERSION_NAME))
                    if (onUpdate != null) {
                        SettingRow(UpdateCopy.CHECK, onClick = onUpdate, value = updateValue(update), modifier = Modifier.testTag(TestTags.APP_UPDATE))
                    }
                    SettingRow(SettingsCopy.SOURCES, onClick = { dialog = SettingsDialog.SOURCES }, value = SettingsCopy.SOURCES_VALUE)
                    SettingRow(SettingsCopy.LICENSES, onClick = { openLink(LICENSE_URL) })
                    SettingRow(SettingsCopy.PRIVACY_POLICY, onClick = { openLink(PRIVACY_URL) })
                }
            }
        }
    }
    }

    when (dialog) {
        SettingsDialog.SOURCES -> InkDialog(
            onDismissRequest = { dialog = null },
            title = { Text(SettingsCopy.SOURCES) },
            text = {
                // Eight links are taller than a small screen at a large font size.
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                    Sources.forEach { (label, url) -> SourceLink(label) { openLink(url) } }
                }
            },
            confirmButton = { DialogAction(CommonCopy.CLOSE, onClick = { dialog = null }) },
        )
        null -> Unit
    }
}

/** What the update row says next to its label. */
internal fun updateValue(state: UpdateState): String? = when (state) {
    UpdateState.Idle -> null
    UpdateState.Checking -> UpdateCopy.CHECKING
    UpdateState.UpToDate -> UpdateCopy.LATEST
    is UpdateState.Available -> UpdateCopy.available(state.version.toString(), (state.sizeBytes + HALF_MEGABYTE) / MEGABYTE)
    is UpdateState.Downloading -> UpdateCopy.downloading(state.percent)
    is UpdateState.Ready -> UpdateCopy.ready(state.version.toString())
    is UpdateState.Failed -> when (state.failure) {
        UpdateFailure.CHECK_FAILED -> UpdateCopy.CHECK_FAILED
        UpdateFailure.DOWNLOAD_FAILED -> UpdateCopy.DOWNLOAD_FAILED
        UpdateFailure.BROKEN_DOWNLOAD -> UpdateCopy.BROKEN_DOWNLOAD
        UpdateFailure.NOT_INSTALLABLE -> UpdateCopy.NOT_INSTALLABLE
        UpdateFailure.NO_SPACE -> UpdateCopy.NO_SPACE
        UpdateFailure.INSTALLER_UNAVAILABLE -> UpdateCopy.INSTALLER_UNAVAILABLE
    }
}

private const val MEGABYTE = 1L shl 20
private const val HALF_MEGABYTE = MEGABYTE / 2

@Composable
private fun SourceLink(label: String, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Size.touch)
            .clip(Shapes.badge)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = c.inkFaint, modifier = Modifier.size(18.dp))
    }
}
