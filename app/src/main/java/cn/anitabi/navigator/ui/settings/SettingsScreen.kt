package cn.anitabi.navigator.ui.settings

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.telemetry.TelemetryConsentController
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.SwitchRow
import cn.anitabi.navigator.ui.design.TextAction

private const val REPOSITORY_URL = "https://github.com/realMisakaMikoto/junrei_navi/blob/main"
private const val LICENSE_URL = "$REPOSITORY_URL/LICENSE"
private const val PRIVACY_URL = "$REPOSITORY_URL/PRIVACY.md"
private const val AMAP_POLICY_URL = "https://lbs.amap.com/api/android-sdk/summary"
private val CONTENT_MAX_WIDTH = 640.dp

private val AppearanceOrder = listOf(AppAppearance.SYSTEM, AppAppearance.LIGHT, AppAppearance.DARK)
private val AppearanceLabels = listOf(SettingsCopy.FOLLOW_SYSTEM, SettingsCopy.LIGHT, SettingsCopy.DARK)

/** Where each data source's terms live; the anitabi licence needs its attribution kept visible. */
private val Sources = listOf(
    SettingsCopy.SOURCE_ANITABI to "https://github.com/anitabi/anitabi.cn-document/blob/main/api.md",
    SettingsCopy.SOURCE_BANGUMI to "https://bangumi.github.io/api/",
    SettingsCopy.SOURCE_GOOGLE to "https://developers.google.com/maps/documentation/navigation/android-sdk",
    SettingsCopy.SOURCE_AMAP to AMAP_POLICY_URL,
    SettingsCopy.SOURCE_FIREBASE to "https://firebase.google.com/",
)

private enum class SettingsDialog { AMAP_AGREE, AMAP_REVOKE, SOURCES }

/** One plain page: appearance, map, privacy, navigation, places and about. */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    telemetryConsentController: TelemetryConsentController,
    amapPrivacyConsentEnabled: Boolean = false,
    onAmapPrivacyConsentChange: (Boolean) -> Unit = {},
    appearance: AppAppearance = AppAppearance.SYSTEM,
    onAppearanceChange: (AppAppearance) -> Unit = {},
    imageMarkersEnabled: Boolean = true,
    onImageMarkersEnabledChange: (Boolean) -> Unit = {},
    placesUpdating: Boolean = false,
    onUpdatePlaces: (() -> Unit)? = null,
) {
    val c = LocalAppColors.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val openLink: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }
    var telemetry by remember(telemetryConsentController) { mutableStateOf(telemetryConsentController.currentConsent()) }
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    var openFailed by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(c.surface).testTag(TestTags.SETTINGS)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(Icons.AutoMirrored.Rounded.ArrowBack, CommonCopy.BACK, onBack)
            Text(
                SettingsCopy.TITLE,
                style = MaterialTheme.typography.titleLarge,
                color = c.ink,
                modifier = Modifier.padding(start = Space.xs).semantics { heading() },
            )
        }
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag(TestTags.SETTINGS_CONTENT), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = Space.l, end = Space.l, bottom = Space.xxl),
            ) {
                SectionTitle(SettingsCopy.LOOK)
                Segmented(
                    options = AppearanceLabels,
                    selected = AppearanceOrder.indexOf(appearance).coerceAtLeast(0),
                    onSelect = { index -> onAppearanceChange(AppearanceOrder[index]) },
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.APPEARANCE_SETTINGS),
                )

                SectionTitle(SettingsCopy.MAP)
                SwitchRow(SettingsCopy.SHOW_SCREENSHOTS, imageMarkersEnabled, onImageMarkersEnabledChange)

                SectionTitle(SettingsCopy.PRIVACY)
                SettingRow(
                    SettingsCopy.AMAP_PRIVACY,
                    onClick = { dialog = if (amapPrivacyConsentEnabled) SettingsDialog.AMAP_REVOKE else SettingsDialog.AMAP_AGREE },
                    value = if (amapPrivacyConsentEnabled) SettingsCopy.AMAP_AGREED else SettingsCopy.AMAP_NOT_AGREED,
                )
                SwitchRow(SettingsCopy.ANALYTICS, telemetry.analyticsEnabled, { enabled ->
                    telemetryConsentController.setAnalyticsConsent(enabled)
                    telemetry = telemetry.copy(analyticsEnabled = enabled)
                })
                SwitchRow(SettingsCopy.CRASH_REPORTS, telemetry.crashlyticsEnabled, { enabled ->
                    telemetryConsentController.setCrashlyticsConsent(enabled)
                    telemetry = telemetry.copy(crashlyticsEnabled = enabled)
                })

                SectionTitle(SettingsCopy.NAVIGATION)
                SettingRow(
                    SettingsCopy.BACKGROUND_NAV,
                    onClick = { openFailed = !openBackgroundSettings(context) },
                    value = SettingsCopy.OPEN_SYSTEM_SETTINGS,
                )
                if (openFailed) Notice(SettingsCopy.OPEN_FAILED, warning = true)

                if (onUpdatePlaces != null) {
                    SectionTitle(SettingsCopy.PLACES)
                    SettingRow(
                        SettingsCopy.UPDATE_PLACES,
                        onClick = { if (!placesUpdating) onUpdatePlaces() },
                        value = CommonCopy.LOADING.takeIf { placesUpdating },
                    )
                }

                SectionTitle(SettingsCopy.ABOUT)
                Text(
                    SettingsCopy.version(BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.ink,
                    modifier = Modifier.heightIn(min = 56.dp).padding(vertical = Space.l),
                )
                HorizontalDivider(color = c.hairline)
                SettingRow(SettingsCopy.SOURCES, onClick = { dialog = SettingsDialog.SOURCES }, value = SettingsCopy.SOURCES_VALUE)
                SettingRow(SettingsCopy.LICENSES, onClick = { openLink(LICENSE_URL) })
                SettingRow(SettingsCopy.PRIVACY_POLICY, onClick = { openLink(PRIVACY_URL) })
            }
        }
    }

    when (dialog) {
        SettingsDialog.AMAP_AGREE -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(SettingsCopy.AGREE_TITLE) },
            text = {
                Column {
                    Text(HomeCopy.AMAP_CONSENT, color = c.inkMuted)
                    TextAction(HomeCopy.AMAP_POLICY, { openLink(AMAP_POLICY_URL) }, Modifier.padding(top = Space.s))
                }
            },
            confirmButton = {
                TextButton(onClick = { dialog = null; onAmapPrivacyConsentChange(true) }) { Text(SettingsCopy.AGREE) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(CommonCopy.CANCEL) } },
        )
        SettingsDialog.AMAP_REVOKE -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(SettingsCopy.REVOKE_TITLE) },
            text = { Text(SettingsCopy.REVOKE_BODY, color = c.inkMuted) },
            confirmButton = {
                TextButton(onClick = { dialog = null; onAmapPrivacyConsentChange(false) }) { Text(SettingsCopy.REVOKE) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(CommonCopy.CANCEL) } },
        )
        SettingsDialog.SOURCES -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(SettingsCopy.SOURCES) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                    Sources.forEach { (label, url) -> SourceLink(label) { openLink(url) } }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text(CommonCopy.CLOSE) } },
        )
        null -> Unit
    }
}

@Composable
private fun SourceLink(label: String, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = c.inkFaint, modifier = Modifier.size(18.dp))
    }
}
