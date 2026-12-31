package cn.anitabi.navigator.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.telemetry.TelemetryConsentController
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.KeyCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.SwitchRow
import cn.anitabi.navigator.update.UpdateState

private val AppearanceOrder = listOf(AppAppearance.SYSTEM, AppAppearance.LIGHT, AppAppearance.DARK)
private val AppearanceLabels = listOf(SettingsCopy.FOLLOW_SYSTEM, SettingsCopy.LIGHT, SettingsCopy.DARK)

/** One plain page: appearance, map, routes, privacy, navigation, places and about. */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    telemetryConsentController: TelemetryConsentController,
    appearance: AppAppearance = AppAppearance.SYSTEM,
    onAppearanceChange: (AppAppearance) -> Unit = {},
    imageMarkersEnabled: Boolean = true,
    onImageMarkersEnabledChange: (Boolean) -> Unit = {},
    places: DiscoveryState = DiscoveryState(),
    onUpdatePlaces: (() -> Unit)? = null,
    update: UpdateState = UpdateState.Idle,
    onUpdate: (() -> Unit)? = null,
    /** Whether the user agreed to Baidu location; null on a build that cannot use it, which hides the switch. */
    baiduLocationEnabled: Boolean? = null,
    /** Returns false when the phone could not keep it. */
    onBaiduLocationChange: (Boolean) -> Boolean = { true },
    baiduRouteEnabled: Boolean? = null,
    onBaiduRouteChange: (Boolean) -> Boolean = { true },
    baiduStreetEnabled: Boolean? = null,
    onBaiduStreetChange: (Boolean) -> Boolean = { true },
    routeSource: RouteSource = RouteSource.OFFICIAL,
    onRouteService: () -> Unit = {},
) {
    var locationCheckOpen by rememberSaveable { mutableStateOf(false) }
    // Remembered outside the two pages so the list is where it was when the check closes.
    val listScroll = rememberScrollState()
    val density = LocalDensity.current

    // The check is a page of its own, pushed on top of the list and taken off again the same way.
    AnimatedContent(
        targetState = locationCheckOpen,
        modifier = Modifier.fillMaxSize().background(LocalAppColors.current.surface),
        transitionSpec = { Motion.pageEnter(density, forward = targetState) togetherWith Motion.pageExit(density, forward = targetState) },
        label = "settings page",
    ) { checking ->
        if (checking) {
            LocationCheckScreen(onBack = { locationCheckOpen = false })
            return@AnimatedContent
        }
        SettingsPage(
            SettingsCopy.TITLE,
            onBack,
            Modifier.testTag(TestTags.SETTINGS),
            listModifier = Modifier.testTag(TestTags.SETTINGS_CONTENT),
            scroll = listScroll,
        ) {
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

            PrivacySection(telemetryConsentController, baiduLocationEnabled, onBaiduLocationChange,
                baiduRouteEnabled, onBaiduRouteChange, baiduStreetEnabled, onBaiduStreetChange)

            NavigationSection(onLocationCheck = { locationCheckOpen = true })

            if (onUpdatePlaces != null) {
                SectionTitle(SettingsCopy.PLACES)
                RowGroup { PlacesRow(places, onUpdatePlaces) }
            }

            AboutSection(update, onUpdate)
        }
    }
}

/** What may leave the phone: nothing of it before the user has said yes. */
@Composable
private fun PrivacySection(
    controller: TelemetryConsentController,
    baiduEnabled: Boolean?,
    onBaiduChange: (Boolean) -> Boolean,
    routeEnabled: Boolean?,
    onRouteChange: (Boolean) -> Boolean,
    streetEnabled: Boolean?,
    onStreetChange: (Boolean) -> Boolean,
) {
    var askStreet by rememberSaveable { mutableStateOf(false) }
    var askRoute by rememberSaveable { mutableStateOf(false) }
    var askLocation by rememberSaveable { mutableStateOf(false) }
    var telemetry by remember(controller) { mutableStateOf(controller.currentConsent()) }
    var isKept by rememberSaveable { mutableStateOf(true) }
    SectionTitle(SettingsCopy.PRIVACY)
    RowGroup {
        SwitchRow(SettingsCopy.ANALYTICS, telemetry.analyticsEnabled, { enabled ->
            isKept = controller.setAnalyticsConsent(enabled)
            telemetry = controller.currentConsent()
        })
        SwitchRow(SettingsCopy.CRASH_REPORTS, telemetry.crashlyticsEnabled, { enabled ->
            isKept = controller.setCrashlyticsConsent(enabled)
            telemetry = controller.currentConsent()
        })
        if (streetEnabled != null) SwitchRow("在中国大陆范围内自动使用百度地图", streetEnabled, { enabled ->
            if (enabled) askStreet = true else isKept = onStreetChange(false)
        })
        if (routeEnabled != null) SwitchRow("使用百度规划国内路线", routeEnabled, { enabled ->
            if (enabled) askRoute = true else isKept = onRouteChange(false)
        })
        if (baiduEnabled != null) SwitchRow(SettingsCopy.BAIDU_LOCATION, baiduEnabled, { enabled ->
            if (enabled) askLocation = true else isKept = onBaiduChange(false)
        })
    }
    if (askStreet && streetEnabled != null) cn.anitabi.navigator.ui.baidu.BaiduStreetQuestion { agree ->
        askStreet = false
        if (agree) isKept = onStreetChange(true)
    }
    if (askRoute) cn.anitabi.navigator.ui.baidu.BaiduRouteQuestion { agree ->
        askRoute = false
        if (agree) isKept = onRouteChange(true)
    }
    if (askLocation) cn.anitabi.navigator.ui.home.BaiduLocationQuestion { agree ->
        askLocation = false
        if (agree) isKept = onBaiduChange(true)
    }
    if (!isKept) NotKeptNotice()
}

/** What keeps guidance going. The first row leads out of the app; back from there it says what is allowed now. */
@Composable
private fun NavigationSection(onLocationCheck: () -> Unit) {
    val context = LocalContext.current
    var isAllowed by remember { mutableStateOf(ignoresBatteryOptimizations(context)) }
    var openFailed by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        isAllowed = ignoresBatteryOptimizations(context)
        onPauseOrDispose { }
    }
    SectionTitle(SettingsCopy.NAVIGATION)
    RowGroup {
        SettingRow(
            SettingsCopy.BACKGROUND_NAV,
            onClick = { openFailed = !openBackgroundSettings(context) },
            value = if (isAllowed) SettingsCopy.BACKGROUND_ALLOWED else SettingsCopy.OPEN_SYSTEM_SETTINGS,
        )
        SettingRow(SettingsCopy.LOCATION_CHECK, onClick = onLocationCheck)
        cn.anitabi.navigator.navigation.DefaultMapSetting()
    }
    if (openFailed) Notice(SettingsCopy.OPEN_FAILED, warning = true)
}
