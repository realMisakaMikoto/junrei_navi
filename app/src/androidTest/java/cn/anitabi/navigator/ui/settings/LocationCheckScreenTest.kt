package cn.anitabi.navigator.ui.settings

import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import cn.anitabi.navigator.navigation.LocationCheckAnswer
import cn.anitabi.navigator.navigation.LocationCheckDevice
import cn.anitabi.navigator.navigation.LocationCheckReport
import cn.anitabi.navigator.navigation.LocationCheckSkip
import cn.anitabi.navigator.navigation.LocationPermissionState
import cn.anitabi.navigator.navigation.LocationSourceCheck
import cn.anitabi.navigator.navigation.LocationSourceKind
import cn.anitabi.navigator.navigation.details
import cn.anitabi.navigator.telemetry.TelemetryConsent
import cn.anitabi.navigator.telemetry.TelemetryConsentController
import cn.anitabi.navigator.telemetry.TelemetryConsentStore
import cn.anitabi.navigator.telemetry.TelemetryRuntime
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The location check page. Every case but the last answers for the platform with a made-up
 * report; the last one opens the page from Settings and lets the device's own providers answer,
 * so it only asserts what holds on any device.
 */
class LocationCheckScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun showsOneSentenceThenDetailsThatCanBeCopied() {
        val clipboard = RecordingClipboard()
        val report = report(networkAnswers = true)
        composeRule.setContent {
            AnitabiTheme {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    LocationCheckScreen(onBack = {}, check = { report })
                }
            }
        }

        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_NETWORK_WORKS).assertIsDisplayed()
        composeRule.onNodeWithText(report.details()).assertIsDisplayed()
        // The note sits under the details, which can be taller than a small screen.
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_PRIVACY).performScrollTo().assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_COPY).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(report.details(), clipboard.entry?.clipData?.getItemAt(0)?.text?.toString())
        }
    }

    @Test
    fun checkingAgainAsksAgainAndShowsTheNewAnswer() {
        var calls = 0
        composeRule.setContent {
            AnitabiTheme { LocationCheckScreen(onBack = {}, check = { report(networkAnswers = ++calls > 1) }) }
        }

        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_NOTHING).assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_AGAIN).performClick()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_NETWORK_WORKS).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(2, calls) }
    }

    @Test
    fun aCheckThatBreaksSaysSoAndCanBeRunAgain() {
        var calls = 0
        composeRule.setContent {
            AnitabiTheme {
                LocationCheckScreen(onBack = {}, check = {
                    if (++calls == 1) error("the platform refused") else report(networkAnswers = true)
                })
            }
        }

        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_FAILED).assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_COPY).assertDoesNotExist()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_AGAIN).performClick()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_NETWORK_WORKS).assertIsDisplayed()
    }

    @Test
    fun withoutThePermissionThePageOffersToAskForIt() {
        composeRule.setContent {
            AnitabiTheme {
                LocationCheckScreen(
                    onBack = {},
                    check = { report(networkAnswers = false, isAllowed = false) },
                    access = { LocationAccess(isAllowed = false, isPrecise = false, isSwitchedOn = true) },
                )
            }
        }

        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_NO_PERMISSION).assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_ALLOW).assertIsDisplayed().assertHasClickAction()
    }

    @Test
    fun theCheckStartsByItselfOnceThePhoneHasLocationSwitchedOn() {
        var isSwitchedOn by mutableStateOf(false)
        val window = FakeWindow()
        composeRule.setContent {
            AnitabiTheme {
                CompositionLocalProvider(LocalWindowInfo provides window) {
                    LocationCheckScreen(
                        onBack = {},
                        check = { report(networkAnswers = isSwitchedOn, isSwitchedOn = isSwitchedOn) },
                        access = { LocationAccess(isAllowed = true, isPrecise = true, isSwitchedOn = isSwitchedOn) },
                    )
                }
            }
        }
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_OFF).assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).assertIsDisplayed()

        composeRule.runOnIdle { window.isWindowFocused = false }
        composeRule.runOnIdle { isSwitchedOn = true }
        composeRule.runOnIdle { window.isWindowFocused = true }

        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK_NETWORK_WORKS).assertIsDisplayed()
    }

    @Test
    fun backButtonLeavesThePage() {
        var left = 0
        composeRule.setContent {
            AnitabiTheme { LocationCheckScreen(onBack = { left++ }, check = { report(networkAnswers = true) }) }
        }

        composeRule.onNodeWithContentDescription(CommonCopy.BACK).performClick()
        composeRule.runOnIdle { assertEquals(1, left) }
    }

    @Test fun streetsCanBeDeclinedEnabledAndRevokedWithoutChangingLocationOrRouting() {
        val controller = TelemetryConsentController(SilentConsentStore(), SilentTelemetryRuntime())
        var enabled by mutableStateOf(false)
        val decisions = mutableListOf<Boolean>()
        composeRule.setContent {
            AnitabiTheme {
                SettingsScreen(
                    onBack = {}, telemetryConsentController = controller,
                    baiduStreetEnabled = enabled,
                    onBaiduStreetChange = { value -> decisions += value; enabled = value; true },
                    baiduRouteEnabled = true, onBaiduRouteChange = { error("unrelated route consent") },
                    baiduLocationEnabled = false, onBaiduLocationChange = { error("unrelated location consent") },
                )
            }
        }
        val title = "在中国大陆范围内自动使用百度地图"
        fun toggle() {
            composeRule.onNodeWithTag(TestTags.SETTINGS_CONTENT).performScrollToNode(hasText(title))
            composeRule.letButtonsSettle()
            composeRule.onNodeWithText(title).performClick()
            composeRule.letButtonsSettle()
        }
        toggle()
        composeRule.onNodeWithTag("baidu-street-consent").assertIsDisplayed()
        composeRule.onNodeWithText("整幅地图和必要的边距", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("不用").performClick()
        composeRule.runOnIdle { assertEquals(emptyList<Boolean>(), decisions) }
        toggle()
        composeRule.onNodeWithText("同意使用").performClick()
        composeRule.runOnIdle { assertEquals(listOf(true), decisions) }
        toggle()
        composeRule.runOnIdle { assertEquals(listOf(true, false), decisions) }
    }

    @Test
    fun settingsRowOpensTheCheckOnTheDevicesOwnProvidersAndBackReturns() {
        val controller = TelemetryConsentController(SilentConsentStore(), SilentTelemetryRuntime())
        composeRule.setContent {
            AnitabiTheme { SettingsScreen(onBack = {}, telemetryConsentController = controller) }
        }

        composeRule.onNodeWithTag(TestTags.SETTINGS_CONTENT).performScrollToNode(hasText(SettingsCopy.LOCATION_CHECK))
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.LOCATION_CHECK).performClick()
        // What the providers say depends on the device; that all four are listed does not.
        composeRule.waitUntil(REAL_CHECK_TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("PASSIVE", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        LocationSourceKind.entries.forEach { kind ->
            composeRule.onNodeWithText(kind.name, substring = true).assertIsDisplayed()
        }
        composeRule.onNodeWithContentDescription(CommonCopy.BACK).performClick()
        composeRule.onNodeWithTag(TestTags.SETTINGS).assertIsDisplayed()
    }

    private fun report(networkAnswers: Boolean, isAllowed: Boolean = true, isSwitchedOn: Boolean = true) = LocationCheckReport(
        device = LocationCheckDevice(apiLevel = 34, manufacturer = "Acme", model = "Test Phone"),
        locationEnabled = isSwitchedOn,
        permission = LocationPermissionState(approximate = isAllowed, precise = isAllowed),
        sources = LocationSourceKind.entries.map { kind ->
            val answer = when {
                kind == LocationSourceKind.PASSIVE -> LocationCheckAnswer.NotAsked(LocationCheckSkip.CACHE_ONLY)
                kind == LocationSourceKind.NETWORK && networkAnswers ->
                    LocationCheckAnswer.Fix(accuracyMeters = 25.0, ageMillis = 0, tookMillis = 800)
                else -> LocationCheckAnswer.TimedOut(waitedMillis = 20_000)
            }
            LocationSourceCheck(kind, exists = true, enabled = true, cache = null, answer = answer)
        },
    )

    /** The quick settings over the page and the system settings both take this away and give it back. */
    private class FakeWindow : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
    }

    private class RecordingClipboard : Clipboard {
        var entry: ClipEntry? = null

        override suspend fun getClipEntry(): ClipEntry? = entry
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            entry = clipEntry
        }
        override val nativeClipboard: ClipboardManager
            get() = error("The page only writes through setClipEntry")
    }

    private class SilentConsentStore : TelemetryConsentStore {
        override fun telemetryConsent() = TelemetryConsent()
        override fun setAnalyticsConsent(enabled: Boolean) = true
        override fun setCrashlyticsConsent(enabled: Boolean) = true
    }

    private class SilentTelemetryRuntime : TelemetryRuntime {
        override fun setAnalyticsCollectionEnabled(enabled: Boolean) = Unit
        override fun resetAnalyticsData() = Unit
        override fun setCrashlyticsCollectionEnabled(enabled: Boolean) = Unit
        override fun deleteUnsentCrashReports() = Unit
    }

    private companion object {
        /** Longer than the 20 seconds one provider may take, with room for a slow emulator. */
        const val REAL_CHECK_TIMEOUT_MILLIS = 40_000L
    }
}
