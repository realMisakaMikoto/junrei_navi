package cn.anitabi.navigator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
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
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.telemetry.TelemetryConsent
import cn.anitabi.navigator.telemetry.TelemetryConsentController
import cn.anitabi.navigator.telemetry.TelemetryConsentStore
import cn.anitabi.navigator.telemetry.TelemetryRuntime
import cn.anitabi.navigator.ui.copy.KeyCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.settings.SettingsScreen
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.navigation.NavigationDetailPanel
import cn.anitabi.navigator.ui.planner.PlannerActions
import cn.anitabi.navigator.ui.planner.PlannerProblem
import cn.anitabi.navigator.ui.planner.PlannerScreen
import cn.anitabi.navigator.ui.planner.PlannerUiState
import cn.anitabi.navigator.ui.planner.UnavailableRouteEndpoint
import cn.anitabi.navigator.ui.planner.UnavailableRouteSegment
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.update.UpdateFailure
import cn.anitabi.navigator.update.UpdateState
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.UpdateCopy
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
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(PlannerCopy.GENERATE).performClick()
        composeRule.runOnIdle { assertTrue(generated) }
    }

    @Test
    fun plannerNoRouteDetails_showExactEndpoints() {
        val origin = PilgrimagePoint("origin", "测试起点", GeoPoint(12.345678, -98.765432))
        val destination = PilgrimagePoint("destination", "测试终点", GeoPoint(-1.25, 2.5))
        val unavailableSegment = UnavailableRouteSegment(
            segmentNumber = 1,
            segmentCount = 2,
            origin = UnavailableRouteEndpoint(origin.name, origin.coordinate),
            destination = UnavailableRouteEndpoint(destination.name, destination.coordinate),
        )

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
                    actions = PlannerActions(),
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
        composeRule.onNodeWithTag("planner-open-google-maps-route").assertDoesNotExist()
    }

    @Test
    fun plannerQuotaError_leadsToTheRouteService() {
        val settled = mutableListOf<PlannerProblem>()
        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = Anime(subjectId = 8, name = "Allowance Test"),
                        selectedPoints = pilgrimageData().points,
                        errorMessage = "Synthetic allowance",
                        problem = PlannerProblem.ROUTE_SERVICE,
                    ),
                    actions = PlannerActions(onOpenSettings = { settled += it }),
                )
            }
        }

        composeRule.onNodeWithText("Synthetic allowance").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(KeyCopy.OPEN).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf(PlannerProblem.ROUTE_SERVICE), settled) }
    }

    @Test
    fun routePreview_keepsSummaryOrderAndPrimaryAction() {
        val plan = tourPlan()
        var started = false

        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = plan.anime,
                        selectedPoints = plan.selectedPoints,
                        plan = plan,
                        draftOrder = plan.orderedPoints,
                    ),
                    actions = PlannerActions(onStartNavigation = { started = true }),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ROUTE_PREVIEW_DETAILS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ROUTE_PREVIEW_DETAILS).captureFrontendReview("route-preview")
        composeRule.onNodeWithText(PreviewCopy.ORDER).assertIsDisplayed()
        composeRule.letButtonsSettle()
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
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.ANALYTICS).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertTrue(store.consent.analyticsEnabled)
            assertTrue(runtime.analyticsEnabled)
        }
    }

    /** A switch may lie where the entry of the menu was that opened the page. */
    @Test
    fun settingsScreen_theSecondOfTwoQuickTapsOnItsEntryChangesNothing() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        val chosen = mutableListOf<AppAppearance>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AnitabiTheme { SettingsScreen(onBack = {}, telemetryConsentController = controller, onAppearanceChange = { chosen += it }) }
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText(SettingsCopy.DARK).assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.runOnIdle { assertEquals(emptyList<AppAppearance>(), chosen) }

        composeRule.onNodeWithText(SettingsCopy.DARK).performClick()
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.runOnIdle { assertEquals(listOf(AppAppearance.DARK), chosen) }
    }

    /** Only taps have to wait: a slow swipe that begins in the page's first moment goes on after it. */
    @Test
    fun settingsScreen_aSwipeBegunWhileThePageTakesNoTapsMovesIt() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { AnitabiTheme { SettingsScreen(onBack = {}, telemetryConsentController = controller) } }
        composeRule.mainClock.advanceTimeBy(300)
        fun top() = composeRule.onNodeWithText(SettingsCopy.DARK).fetchSemanticsNode().positionInRoot.y
        val before = top()
        composeRule.onRoot().performTouchInput { swipe(center, center - Offset(0f, 400f), durationMillis = 960) }
        composeRule.mainClock.advanceTimeBy(100)
        assertTrue("moved by ${before - top()} px", before - top() > 300f)
    }

    @Test
    fun settingsScreen_aDoubleTapTurnsASwitchOnAndNotOffAgain() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        composeRule.setContent {
            AnitabiTheme { SettingsScreen(onBack = {}, telemetryConsentController = controller) }
        }

        composeRule.letButtonsSettle()
        val switch = composeRule.onNodeWithText(SettingsCopy.ANALYTICS)
        switch.performScrollTo().assertIsOff().performTouchInput { doubleClick() }
        switch.assertIsOn()

        composeRule.letButtonsSettle()
        switch.performClick().assertIsOff()
    }

    @Test
    fun settingsScreen_showsTheOldStateOfASwitchThePhoneCouldNotKeep() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(hasRoom = false), FakeTelemetryRuntime())
        composeRule.setContent {
            AnitabiTheme { SettingsScreen(onBack = {}, telemetryConsentController = controller) }
        }

        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.ANALYTICS).performScrollTo().assertIsOff().performClick()
        composeRule.onNodeWithText(SettingsCopy.NOT_KEPT).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.ANALYTICS).assertIsOff()
    }

    @Test
    fun settingsScreen_aSwitchGoesOffEvenWhenThePhoneCouldNotKeepIt() {
        val store = FakeTelemetryConsentStore(hasRoom = false).apply { consent = TelemetryConsent(crashlyticsEnabled = true) }
        composeRule.setContent {
            AnitabiTheme {
                SettingsScreen(onBack = {}, telemetryConsentController = TelemetryConsentController(store, FakeTelemetryRuntime()))
            }
        }

        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.CRASH_REPORTS).performScrollTo().assertIsOn().performClick()
        composeRule.onNodeWithText(SettingsCopy.NOT_KEPT).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.CRASH_REPORTS).assertIsOff()
    }

    @Test
    fun settingsScreen_creditsTheMapAndEveryRouteSource() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        composeRule.setContent {
            AnitabiTheme { SettingsScreen(onBack = {}, telemetryConsentController = controller) }
        }

        composeRule.letButtonsSettle()
        // The about group is the last one of the page, below the first screenful.
        composeRule.onNodeWithText(SettingsCopy.SOURCES).performScrollTo().performClick()
        listOf(
            SettingsCopy.SOURCE_MAPBOX, SettingsCopy.SOURCE_OSM, SettingsCopy.SOURCE_GOOGLE,
            SettingsCopy.SOURCE_BAIDU, SettingsCopy.SOURCE_BAIDU_LOCATION, SettingsCopy.SOURCE_TRANSITOUS,
        ).forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        cn.anitabi.navigator.ui.settings.PlaceSources.forEach { (label, _) ->
            composeRule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun settingsScreen_saysOnTheSpotWhenNoAppCanShowAWebPage() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        composeRule.setContent {
            AnitabiTheme {
                CompositionLocalProvider(LocalUriHandler provides NoWebApp) {
                    SettingsScreen(onBack = {}, telemetryConsentController = controller)
                }
            }
        }

        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.LICENSES).performScrollTo().performClick()
        composeRule.onNode(hasText(SettingsCopy.LICENSES) and hasText(SettingsCopy.NO_WEB_APP)).assertIsDisplayed()

        composeRule.onNodeWithText(SettingsCopy.SOURCES).performScrollTo().performClick()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.SOURCE_BANGUMI).performClick()
        composeRule.onNode(hasText(SettingsCopy.SOURCE_BANGUMI) and hasText(SettingsCopy.NO_WEB_APP)).assertIsDisplayed()
    }

    @Test
    fun settingsScreen_showsThatItAsksAgainWhenTheAnswerIsTheSame() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        var taps = 0
        composeRule.setContent {
            AnitabiTheme {
                SettingsScreen(
                    onBack = {},
                    telemetryConsentController = controller,
                    update = UpdateState.Failed(UpdateFailure.CHECK_FAILED),
                    onUpdate = { taps++ },
                )
            }
        }
        composeRule.onNodeWithText(UpdateCopy.CHECK_FAILED).performScrollTo().assertIsDisplayed()
        composeRule.letButtonsSettle()

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(TestTags.APP_UPDATE).performClick()
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithText(UpdateCopy.CHECKING).assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithText(UpdateCopy.CHECK_FAILED).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, taps) }
    }

    @Test
    fun settingsScreen_keepsWhatItsRowsSayWholeInTheLargestText() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        composeRule.setContentIn(360.dp, 640.dp, fontScale = 2f) {
            SettingsScreen(
                onBack = {},
                telemetryConsentController = controller,
                places = DiscoveryState(error = DiscoveryError.CACHE),
                onUpdatePlaces = {},
                update = UpdateState.Failed(UpdateFailure.NOT_INSTALLABLE),
                onUpdate = {},
            )
        }

        listOf(SettingsCopy.PLACES_NOT_KEPT, UpdateCopy.NOT_INSTALLABLE)
            .forEach { composeRule.onNodeWithText(it, useUnmergedTree = true).performScrollTo().assertIsWhole() }
    }

    @Test
    fun settingsScreen_keepsTheWayBackClearOfABarAtTheSide() {
        val controller = TelemetryConsentController(FakeTelemetryConsentStore(), FakeTelemetryRuntime())
        val barWidth = 120
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(barWidth, 0, 0, 0))
            .build()
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                AnitabiTheme { SettingsScreen(onBack = {}, telemetryConsentController = controller) }
            }
        }

        val arrow = composeRule.onNodeWithContentDescription(CommonCopy.BACK).assertIsDisplayed().fetchSemanticsNode()
        assertTrue(arrow.boundsInRoot.left >= barWidth)
    }

    @Test
    fun welcomeScreen_isOneScreenWithOptionalLocation() {
        var allowed = 0
        var skipped = 0
        composeRule.setContent {
            AnitabiTheme { WelcomeScreen(onAllow = { allowed++ }, onSkip = { skipped++ }) }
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
    fun welcomeScreen_showsEverythingAtOnceInAPhoneOnItsSide() {
        composeRule.setContentIn(780.dp, 360.dp) { WelcomeScreen(onAllow = {}, onSkip = {}) }

        listOf(WelcomeCopy.LABEL, WelcomeCopy.TITLE, WelcomeCopy.BODY, WelcomeCopy.ALLOW, WelcomeCopy.SKIP)
            .forEach { composeRule.onNodeWithText(it).assertIsDisplayed().assertIsWhole() }
    }

    @Test
    fun welcomeScreen_scrollsToBothWaysInWithTheLargestText() {
        composeRule.setContentIn(320.dp, 480.dp, fontScale = 2f) { WelcomeScreen(onAllow = {}, onSkip = {}) }

        listOf(WelcomeCopy.TITLE, WelcomeCopy.BODY, WelcomeCopy.ALLOW, WelcomeCopy.SKIP)
            .forEach { composeRule.onNodeWithText(it).performScrollTo().assertIsDisplayed().assertIsWhole() }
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
                    onEditFuture = {},
                    modifier = Modifier.fillMaxSize(),
                    transitDetailsScrollable = false,
                    fillAvailableHeight = true,
                )
            }
        }

        composeRule.onNodeWithTag("navigation-control-panel").assertIsDisplayed()
        composeRule.onNodeWithTag("navigation-control-panel").captureFrontendReview("paper-navigation-controls")
        // 850 m away the place can not be in sight, so arriving is a claim the user makes.
        composeRule.onNodeWithText(NavigationCopy.I_ARRIVED).assertIsEnabled().performClick()
        composeRule.onNodeWithText(NavigationCopy.END_NOW).performClick()
        composeRule.runOnIdle {
            assertTrue(arrived)
            assertTrue(stopped)
        }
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

    private class FakeTelemetryConsentStore(private val hasRoom: Boolean = true) : TelemetryConsentStore {
        var consent = TelemetryConsent()

        override fun telemetryConsent(): TelemetryConsent = consent

        override fun setAnalyticsConsent(enabled: Boolean): Boolean {
            if (hasRoom || !enabled) consent = consent.copy(analyticsEnabled = enabled)
            return hasRoom
        }

        override fun setCrashlyticsConsent(enabled: Boolean): Boolean {
            if (hasRoom || !enabled) consent = consent.copy(crashlyticsEnabled = enabled)
            return hasRoom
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
