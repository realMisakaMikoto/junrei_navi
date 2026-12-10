package cn.anitabi.navigator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.telemetry.TelemetryConsent
import cn.anitabi.navigator.telemetry.TelemetryConsentController
import cn.anitabi.navigator.telemetry.TelemetryConsentStore
import cn.anitabi.navigator.telemetry.TelemetryRuntime
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.settings.SettingsScreen
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.navigation.NavigationDetailPanel
import cn.anitabi.navigator.ui.planner.PlannerActions
import cn.anitabi.navigator.ui.planner.PlannerScreen
import cn.anitabi.navigator.ui.planner.PlannerUiState
import cn.anitabi.navigator.ui.planner.RoutePreviewDetails
import cn.anitabi.navigator.ui.planner.UnavailableRouteEndpoint
import cn.anitabi.navigator.ui.planner.UnavailableRouteSegment
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.WelcomeCopy
import cn.anitabi.navigator.ui.onboarding.WelcomeScreen

class UiRedesignContractTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun plannerSettings_centersModeContentAndKeepsGenerateRouteAction() {
        var generated = false
        val data = pilgrimageData()

        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = data.anime,
                        selectedPoints = data.points,
                        transitDate = LocalDate.of(2026, 8, 1),
                        transitTime = LocalTime.NOON,
                    ),
                    actions = PlannerActions(onGenerate = { generated = true }),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.PLANNER_SETTINGS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.PLANNER_SETTINGS).captureFrontendReview("planner-card")
        composeRule.onNodeWithText(PlannerCopy.TITLE).assertIsDisplayed()
        val driveCardBounds = composeRule
            .onNodeWithTag(TestTags.plannerMode("DRIVE"))
            .fetchSemanticsNode()
            .boundsInRoot
        val driveLabelBounds = composeRule
            .onNodeWithText(PlannerCopy.DRIVE, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(abs(driveCardBounds.center.y - driveLabelBounds.center.y) <= 2f)
        composeRule.onNodeWithText(PlannerCopy.GENERATE).performClick()
        composeRule.runOnIdle { assertTrue(generated) }
    }

    @Test
    fun plannerSettings_requiresExplicitClickForAmapFallback() {
        val data = pilgrimageData()
        var fallbackSelected = false

        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = data.anime,
                        selectedPoints = data.points,
                        transitDate = LocalDate.of(2026, 8, 1),
                        transitTime = LocalTime.NOON,
                        errorMessage = "路线服务暂时不可用",
                        amapExternalFallbackAvailable = true,
                    ),
                    actions = PlannerActions(onUseAmapExternalFallback = { fallbackSelected = true }),
                )
            }
        }

        composeRule.runOnIdle { assertEquals(false, fallbackSelected) }
        // The error sits below the settings rows, inside the card's scrolling body.
        composeRule.onNodeWithTag(TestTags.PLANNER_USE_AMAP_EXTERNAL_FALLBACK)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.runOnIdle { assertTrue(fallbackSelected) }
    }

    @Test
    fun plannerNoRouteDetails_showExactEndpointsAndGoogleMapsAction() {
        val origin = PilgrimagePoint("origin", "测试起点", GeoPoint(12.345678, -98.765432))
        val destination = PilgrimagePoint("destination", "测试终点", GeoPoint(-1.25, 2.5))
        val unavailableSegment = UnavailableRouteSegment(
            segmentNumber = 1,
            segmentCount = 2,
            origin = UnavailableRouteEndpoint(origin.name, origin.coordinate),
            destination = UnavailableRouteEndpoint(destination.name, destination.coordinate),
        )
        var openedSegment: UnavailableRouteSegment? = null

        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = Anime(subjectId = 8, name = "Route Detail Test"),
                        selectedPoints = listOf(origin, destination),
                        mode = TravelMode.TRANSIT,
                        transitDate = LocalDate.of(2026, 8, 1),
                        transitTime = LocalTime.NOON,
                        errorMessage = "第 1/2 段未找到路线",
                        unavailableRouteSegment = unavailableSegment,
                    ),
                    actions = PlannerActions(
                        onOpenGoogleMaps = {
                            openedSegment = it
                            false
                        },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.PLANNER_NO_ROUTE_DETAILS_ACTION).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("planner-no-route-details-sheet").assertIsDisplayed()
        composeRule.onNodeWithText("测试起点").assertIsDisplayed()
        composeRule.onNodeWithText("纬度 12.345678").assertIsDisplayed()
        composeRule.onNodeWithText("经度 -98.765432").assertIsDisplayed()
        composeRule.onNodeWithText("测试终点").assertIsDisplayed()
        composeRule.onNodeWithText("纬度 -1.250000").assertIsDisplayed()
        composeRule.onNodeWithText("经度 2.500000").assertIsDisplayed()
        composeRule.onNodeWithTag("planner-open-google-maps-route")
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle { assertEquals(unavailableSegment, openedSegment) }
        composeRule.onNodeWithTag("planner-google-maps-launch-error")
            .assertIsDisplayed()
            .assertTextContains(RouteErrorCopy.OPEN_GOOGLE_FAILED)
    }

    @Test
    fun routePreviewDetails_keepsSummaryOrderAndPrimaryAction() {
        val plan = tourPlan()
        var started = false

        composeRule.setContent {
            AnitabiTheme {
                RoutePreviewDetails(
                    state = PlannerUiState(
                        anime = plan.anime,
                        selectedPoints = plan.selectedPoints,
                        plan = plan,
                        draftOrder = plan.orderedPoints,
                    ),
                    plan = plan,
                    transitSections = emptyList(),
                    onMove = { _, _ -> },
                    onApplyOrder = {},
                    onStartNavigation = { started = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ROUTE_PREVIEW_DETAILS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ROUTE_PREVIEW_DETAILS).captureFrontendReview("route-preview")
        composeRule.onNodeWithText(PreviewCopy.ORDER).assertIsDisplayed()
        composeRule.onNodeWithText(PreviewCopy.START).performClick()
        composeRule.runOnIdle { assertTrue(started) }
    }

    @Test
    fun settingsScreen_keepsTelemetryOptInExplicitAndImmediate() {
        val store = FakeTelemetryConsentStore()
        val runtime = FakeTelemetryRuntime()
        val controller = TelemetryConsentController(store, runtime)

        composeRule.setContent {
            AnitabiTheme {
                SettingsScreen(onBack = {}, telemetryConsentController = controller)
            }
        }

        composeRule.onNodeWithTag(TestTags.SETTINGS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SETTINGS).captureFrontendReview("settings")
        composeRule.runOnIdle { assertFalse(store.consent.analyticsEnabled) }
        composeRule.onNodeWithTag(TestTags.SETTINGS_CONTENT).performScrollToNode(hasText(SettingsCopy.ANALYTICS))
        composeRule.onNodeWithText(SettingsCopy.ANALYTICS).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertTrue(store.consent.analyticsEnabled)
            assertTrue(runtime.analyticsEnabled)
        }
    }

    @Test
    fun settingsScreen_asksBeforeChangingAmapConsent() {
        val changes = mutableListOf<Boolean>()
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        composeRule.setContent {
            var consent by remember { mutableStateOf(true) }
            AnitabiTheme {
                SettingsScreen(
                    onBack = {},
                    telemetryConsentController = controller,
                    amapPrivacyConsentEnabled = consent,
                    onAmapPrivacyConsentChange = { changes += it; consent = it },
                )
            }
        }

        composeRule.onNodeWithText(SettingsCopy.AMAP_AGREED).assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.AMAP_PRIVACY).performClick()
        composeRule.onNodeWithText(SettingsCopy.REVOKE_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.CANCEL).performClick()
        composeRule.runOnIdle { assertTrue(changes.isEmpty()) }

        composeRule.onNodeWithText(SettingsCopy.AMAP_PRIVACY).performClick()
        composeRule.onNodeWithText(SettingsCopy.REVOKE).performClick()
        composeRule.onNodeWithText(SettingsCopy.AMAP_NOT_AGREED).assertIsDisplayed()

        composeRule.onNodeWithText(SettingsCopy.AMAP_PRIVACY).performClick()
        composeRule.onNodeWithText(SettingsCopy.AGREE_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.AGREE).performClick()
        composeRule.runOnIdle { assertEquals(listOf(false, true), changes) }
    }

    @Test
    fun welcomeScreen_isOneScreenWithOptionalLocation() {
        var allowed = 0
        var skipped = 0
        composeRule.setContent {
            AnitabiTheme { WelcomeScreen(saveFailed = false, onAllow = { allowed++ }, onSkip = { skipped++ }) }
        }

        composeRule.onNodeWithText(WelcomeCopy.LABEL).assertIsDisplayed()
        composeRule.onNodeWithText(WelcomeCopy.ALLOW).assertIsDisplayed()
        composeRule.onNodeWithText(WelcomeCopy.SKIP).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ONBOARDING_SKIP).performClick()
        composeRule.onNodeWithTag(TestTags.ONBOARDING_START).performClick()
        composeRule.runOnIdle {
            assertEquals(1, allowed)
            assertEquals(1, skipped)
        }
    }

    @Test
    fun navigationControlPanel_keepsImmediateStopAndArrivalActions() {
        val plan = tourPlan()
        var stopped = false
        var arrived = false
        val state = NavigationRuntimeState(
            plan = plan,
            progress = NavigationProgress(
                tourId = plan.id,
                state = NavigationState.NAVIGATING,
            ),
            instruction = "沿道路继续前行",
            remainingDistanceMeters = 850.0,
            isRunning = true,
        )

        composeRule.setContent {
            AnitabiTheme {
                NavigationDetailPanel(
                    plan = plan,
                    state = state,
                    onStop = { stopped = true },
                    onArrived = { arrived = true },
                    onRefreshTransit = {},
                    onOpenExternalLeg = {},
                    onStartNextExternalLeg = {},
                    onPauseExternal = {},
                    onResumeExternal = {},
                    onEditFuture = {},
                    modifier = Modifier.fillMaxSize(),
                    transitDetailsScrollable = false,
                    fillAvailableHeight = true,
                )
            }
        }

        composeRule.onNodeWithTag("navigation-control-panel").assertIsDisplayed()
        composeRule.onNodeWithTag("navigation-control-panel").captureFrontendReview("paper-navigation-controls")
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertIsEnabled().performClick()
        composeRule.onNodeWithText(NavigationCopy.END).performClick()
        composeRule.runOnIdle {
            assertTrue(arrived)
            assertTrue(stopped)
        }
    }

    @Test
    fun japanTransitDwelling_exposesEarlyLeaveAsAnImmediateUserAction() {
        val basePlan = tourPlan()
        val plan = basePlan.copy(
            mode = TravelMode.TRANSIT,
            legs = basePlan.legs.map { it.copy(mode = TravelMode.TRANSIT) },
            executionStrategy = TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN,
        )
        var leftEarly = false
        val state = NavigationRuntimeState(
            plan = plan,
            progress = NavigationProgress(
                tourId = plan.id,
                state = NavigationState.DWELLING,
                dwellingUntilEpochMillis = Long.MAX_VALUE,
            ),
            instruction = "正在停留",
            isRunning = true,
        )

        composeRule.setContent {
            AnitabiTheme {
                NavigationDetailPanel(
                    plan = plan,
                    state = state,
                    onStop = {},
                    onArrived = {},
                    onRefreshTransit = {},
                    onOpenExternalLeg = {},
                    onStartNextExternalLeg = { leftEarly = true },
                    onPauseExternal = {},
                    onResumeExternal = {},
                    onEditFuture = {},
                    modifier = Modifier.fillMaxSize(),
                    transitDetailsScrollable = false,
                    fillAvailableHeight = true,
                )
            }
        }

        composeRule.onNodeWithText(NavigationCopy.LEAVE_EARLY).assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.runOnIdle { assertTrue(leftEarly) }
    }

    private fun pilgrimageData(): PilgrimageData {
        val anime = Anime(subjectId = 7, name = "Pilgrimage Story", nameCn = "巡礼物语")
        return PilgrimageData(
            anime = anime,
            points = listOf(
                PilgrimagePoint("p1", "名场面一", GeoPoint(35.0116, 135.7681)),
                PilgrimagePoint("p2", "名场面二", GeoPoint(35.0122, 135.7692)),
            ),
            expectedPointCount = 2,
        )
    }

    private fun tourPlan(): TourPlan {
        val data = pilgrimageData()
        val leg = TourLeg(
            from = data.points[0].coordinate,
            to = data.points[1].coordinate,
            mode = TravelMode.WALK,
            geometry = data.points.map(PilgrimagePoint::coordinate),
            steps = listOf(RouteStep("继续直行", 900.0, 720.0)),
            distanceMeters = 900.0,
            durationSeconds = 720.0,
            source = "local-test",
            destinationPointId = data.points[1].id,
        )
        return TourPlan(
            id = "ui-contract-tour",
            anime = data.anime,
            selectedPoints = data.points,
            orderedPoints = data.points,
            legs = listOf(leg),
            mode = TravelMode.WALK,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 2520.0,
            attribution = listOf("Local UI fixture"),
        )
    }

    private class FakeTelemetryConsentStore : TelemetryConsentStore {
        var consent = TelemetryConsent()

        override fun telemetryConsent(): TelemetryConsent = consent

        override fun setAnalyticsConsent(enabled: Boolean) {
            consent = consent.copy(analyticsEnabled = enabled)
        }

        override fun setCrashlyticsConsent(enabled: Boolean) {
            consent = consent.copy(crashlyticsEnabled = enabled)
        }
    }

    private class FakeTelemetryRuntime : TelemetryRuntime {
        var analyticsEnabled = false

        override fun setAnalyticsCollectionEnabled(enabled: Boolean) {
            analyticsEnabled = enabled
        }

        override fun resetAnalyticsData() = Unit

        override fun setCrashlyticsCollectionEnabled(enabled: Boolean) = Unit

        override fun deleteUnsentCrashReports() = Unit
    }
}
