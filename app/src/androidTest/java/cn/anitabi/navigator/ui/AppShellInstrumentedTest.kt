package cn.anitabi.navigator.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.MainActivity
import cn.anitabi.navigator.SyntheticDiscoveryFixture
import cn.anitabi.navigator.TEST_REGION_DATA_VERSION
import cn.anitabi.navigator.TestAnitabiApplication
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.AMAP_WEB_SERVICE_SOURCE
import cn.anitabi.navigator.navigation.ActiveNavigationStore
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.trips.syntheticTrip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real activity/navigation tests with synthetic discovery data; no provider SDK map is created. */
@RunWith(AndroidJUnit4::class)
class AppShellInstrumentedTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val application: TestAnitabiApplication
        get() = ApplicationProvider.getApplicationContext()
    private val settings get() = application.container.appSettingsStore
    private var originalOnboarding = false
    private var originalAppearance = AppAppearance.SYSTEM
    private var originalCamera: DiscoveryCameraPosition? = null
    private var originalDraft: cn.anitabi.navigator.core.model.PlannerDraft? = null

    @Before
    fun prepareSyntheticApp() {
        // Each independent UI case starts empty; persistent-draft restoration is tested separately.
        kotlinx.coroutines.runBlocking {
            val drafts = application.container.plannerDraftRepository
            originalDraft = drafts.awaitLoaded().draft
            drafts.clear()
            check(drafts.flush())
        }
        originalOnboarding = settings.hasCompletedOnboarding()
        originalAppearance = settings.appearance()
        originalCamera = application.container.discoveryPreferences.lastCamera()
        settings.markOnboardingComplete()
        settings.setAppearance(AppAppearance.LIGHT)
        // A fixed saved view keeps each launch's first camera independent of earlier runs.
        application.container.discoveryPreferences.saveCamera(
            DiscoveryCameraPosition(GeoPoint(0.0, 0.0), 5f, 0f, 0f),
        )
    }

    @After
    fun restoreSettings() {
        kotlinx.coroutines.runBlocking {
            val drafts = application.container.plannerDraftRepository
            originalDraft?.let(drafts::replace) ?: drafts.clear()
            check(drafts.flush())
        }
        settings.setAppearance(originalAppearance)
        application.getSharedPreferences(AppSettingsStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(AppSettingsStore.PREFERENCE_ONBOARDING_COMPLETE, originalOnboarding).commit()
        val camera = originalCamera
        if (camera == null) {
            application.getSharedPreferences("discovery_view", Context.MODE_PRIVATE).edit().clear().commit()
        } else application.container.discoveryPreferences.saveCamera(camera)
    }

    @Test
    fun completedOnboardingOpensDiscoveryOnEachFreshActivityLaunch() {
        repeat(2) {
            ActivityScenario.launch(MainActivity::class.java).use {
                awaitHome()
                composeRule.onNodeWithTag("onboarding-start").assertDoesNotExist()
                composeRule.onRoot().captureFrontendReview("app-home")
            }
        }
        assertTrue(settings.hasCompletedOnboarding())
    }

    @Test
    fun cardLayersKeepQuerySpotAndSharedSelection() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitHome()
            openSearchedPoint(SyntheticDiscoveryFixture.FIRST_POINT_NAME)
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT).performClick()
            composeRule.onNodeWithText(PointCopy.ADDED).assertIsDisplayed()
            composeRule.onNodeWithText(TripCopy.pill(1)).assertIsDisplayed()

            // Back returns to search with the query and the row's selected state intact.
            Espresso.pressBack()
            composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertTextContains(SyntheticDiscoveryFixture.FIRST_POINT_NAME)
            composeRule.onNode(hasContentDescription(PointCopy.ADD) and hasAnyAncestor(hasTestTag(TestTags.SHEET_LIST))).assertIsOn()

            Espresso.pressBack()
            composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed().performClick()
            assertLayer(TripCopy.TITLE)
            composeRule.onNodeWithText(SyntheticDiscoveryFixture.FIRST_POINT_NAME).assertIsDisplayed()
            composeRule.onRoot().captureFrontendReview("app-trip-selected")
            composeRule.onNodeWithContentDescription(CommonCopy.REMOVE).performClick()
            composeRule.onNodeWithText(TripCopy.EMPTY).assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertDoesNotExist()
        }
    }

    @Test
    fun tripHeaderOpensDayPlanningAndOfflinePreparationWithCurrentSelection() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitHome()
            openSearchedPoint(SyntheticDiscoveryFixture.FIRST_POINT_NAME)
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT).performClick()
            composeRule.onNodeWithText(PointCopy.ADDED).assertIsDisplayed()
            Espresso.pressBack()
            Espresso.pressBack()
            composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed().performClick()

            fun openJournalAction(action: String) {
                assertLayer(TripCopy.TITLE)
                composeRule.letButtonsSettle()
                composeRule.onNodeWithTag("trip_journal_menu").assertIsDisplayed().performClick()
                composeRule.letButtonsSettle()
                composeRule.onNodeWithText(action).assertIsDisplayed().performClick()
                composeRule.onNodeWithTag("journal_card").assertIsDisplayed()
            }

            openJournalAction("安排多日")
            composeRule.onNodeWithText("已选 1 个地点", substring = true).assertIsDisplayed()
            Espresso.pressBack()
            openJournalAction("离线准备")
            composeRule.onNodeWithText("以 ${SyntheticDiscoveryFixture.FIRST_POINT_NAME} 为中心", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun selectedSourceCoordinatesSurviveRotationAndLateSameIdDiscoveryUpdate() {
        assertFalse(AndroidLocationProvider.hasLocationPermission(application))
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val source = fixture.points.single { it.displayName == SyntheticDiscoveryFixture.FIRST_POINT_NAME }
        val changedCoordinate = fixture.points.single { it.displayName == SyntheticDiscoveryFixture.SECOND_POINT_NAME }.coordinate
        assertTrue("The authored update must challenge coordinate retention", source.coordinate != changedCoordinate)
        val expectedIds = setOf(source.id)
        val expectedCoordinates = mapOf(source.id to source.coordinate)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            scenario.onActivity { originalOrientation = it.requestedOrientation }
            fun rotate(requested: Int, configuration: Int) {
                scenario.onActivity { it.requestedOrientation = requested }
                composeRule.waitUntil(timeoutMillis = 15_000) {
                    var ready = false
                    scenario.onActivity { activity ->
                        val decor = activity.window.decorView
                        ready = activity.resources.configuration.orientation == configuration &&
                            if (configuration == Configuration.ORIENTATION_LANDSCAPE) decor.width > decor.height
                            else decor.height > decor.width
                    }
                    ready
                }
                // The card keeps whichever layer was open, so wait for the home route rather than its search capsule.
                awaitShell()
            }
            try {
                rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
                openSearchedPoint(SyntheticDiscoveryFixture.FIRST_POINT_NAME)
                composeRule.letButtonsSettle()
                composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT).performClick()
                composeRule.onNodeWithText(PointCopy.ADDED).assertIsDisplayed()
                var selectedOwner: SearchViewModel? = null
                scenario.onActivity { selectedOwner = ViewModelProvider(it)[SearchViewModel::class.java] }
                fun assertSelectedSnapshot() {
                    scenario.onActivity { activity ->
                        val viewModel = ViewModelProvider(activity)[SearchViewModel::class.java]
                        assertSame("The real activity-scoped selection owner must survive rotation", selectedOwner, viewModel)
                        val state = viewModel.state.value
                        assertEquals(expectedIds, state.selectedPointIds)
                        val coordinates = state.combinedPilgrimageData?.points.orEmpty()
                            .filter { it.id in state.selectedPointIds }.associate { it.id to it.coordinate }
                        assertTrue("Selected source coordinates must remain exactly unchanged", coordinates == expectedCoordinates)
                    }
                    composeRule.onNodeWithText(PointCopy.ADDED).assertIsDisplayed()
                }
                assertSelectedSnapshot()
                rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
                assertSelectedSnapshot()
                scenario.onActivity { activity ->
                    ViewModelProvider(activity)[SearchViewModel::class.java].selectDiscoveryPoints(
                        fixture.subjects.single().anime,
                        listOf(source.toPilgrimagePoint().copy(id = source.rawId, coordinate = changedCoordinate)),
                    )
                }
                assertSelectedSnapshot()
                rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
                assertSelectedSnapshot()
            } finally {
                scenario.onActivity { it.requestedOrientation = originalOrientation }
            }
        }
    }

    @Test
    fun systemBackClosesSpotThenWorkThenSearchWithoutLeavingHome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitHome()
            search(SyntheticDiscoveryFixture.SUBJECT_NAME)
            clickResult(SyntheticDiscoveryFixture.SUBJECT_NAME)
            assertLayer(SyntheticDiscoveryFixture.SUBJECT_NAME)
            clickResult(SyntheticDiscoveryFixture.SECOND_POINT_NAME)
            assertLayer(SyntheticDiscoveryFixture.SECOND_POINT_NAME)
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT).performClick()

            Espresso.pressBack()
            assertLayer(SyntheticDiscoveryFixture.SUBJECT_NAME)
            composeRule.onNodeWithText(TripCopy.pill(1)).assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT).assertDoesNotExist()

            Espresso.pressBack()
            composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertIsDisplayed()
            Espresso.pressBack()
            composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
            composeRule.onNodeWithText(TripCopy.pill(1)).assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).assertDoesNotExist()
        }
    }

    @Test
    fun returningHomeKeepsActiveNavigationAndTripsReopensIt() {
        // No service is started: the running state only exercises the real navigation UI.
        assertFalse(AndroidLocationProvider.hasLocationPermission(application))
        val originalRuntime = NavigationRuntime.state.value
        val originalActiveTourId = ActiveNavigationStore.get(application)
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val points = fixture.points.map { it.toPilgrimagePoint() }
        val plan = TourPlan(
            id = "synthetic-app-shell-active-tour",
            anime = fixture.subjects.single().anime,
            selectedPoints = points,
            orderedPoints = points,
            legs = listOf(TourLeg(
                from = points.first().coordinate, to = points.last().coordinate,
                mode = TravelMode.WALK, geometry = emptyList(), steps = emptyList(),
                distanceMeters = 0.0, durationSeconds = 0.0, source = AMAP_WEB_SERVICE_SOURCE,
                provider = MapProvider.AMAP, destinationPointId = points.last().id,
            )),
            mode = TravelMode.WALK,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
            initialStart = points.first().coordinate,
            state = NavigationState.NAVIGATING,
            mapProvider = MapProvider.AMAP,
            regionDataVersion = TEST_REGION_DATA_VERSION,
        )
        val runtime = NavigationRuntimeState(
            plan = plan,
            progress = NavigationProgress(
                tourId = plan.id, completedPointIds = setOf(points.first().id),
                state = NavigationState.NAVIGATING,
            ),
            instruction = "Synthetic active navigation",
            isRunning = true,
            errorMessage = "Synthetic recoverable navigation state",
        )
        fun assertRuntimePreserved() {
            assertEquals(runtime, NavigationRuntime.state.value)
            assertEquals(plan.id, ActiveNavigationStore.get(application))
        }
        fun assertNavigationVisible() {
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag(TestTags.NAVIGATION_HEADER).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(TestTags.NAVIGATION_HEADER).assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertIsDisplayed()
                .assertContentDescriptionContains("Synthetic active navigation", substring = true)
            composeRule.onNodeWithText(NavigationCopy.nextStop(points.last().name)).assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.HOME).assertDoesNotExist()
            assertRuntimePreserved()
        }
        try {
            NavigationRuntime.set(runtime)
            ActivityScenario.launch(MainActivity::class.java).use {
                assertNavigationVisible()
                Espresso.pressBack()
                awaitHome()
                composeRule.onNodeWithTag(TestTags.NAVIGATION_HEADER).assertDoesNotExist()
                assertRuntimePreserved()

                // The home card offers a way back; so does "my trips" in the menu.
                composeRule.onNodeWithText(TripsCopy.progress(1, 2), substring = true).assertIsDisplayed()
                composeRule.onNodeWithText(HomeCopy.BACK_TO_NAV).performClick()
                assertNavigationVisible()
                Espresso.pressBack()
                awaitHome()
                openMenu(HomeCopy.MENU_TRIPS)
                assertLayer(TripsCopy.TITLE)
                composeRule.onNodeWithText(HomeCopy.BACK_TO_NAV).performClick()
                assertNavigationVisible()
            }
        } finally {
            NavigationRuntime.set(originalRuntime)
            if (originalActiveTourId == null) ActiveNavigationStore.clear(application)
            else ActiveNavigationStore.set(application, originalActiveTourId)
        }
    }

    /** A second tap on × lands while the page is still sliding away: it must not take home with it. */
    @Test
    fun aSecondTapOnBackLeavesHomeAndADeletedTripIsGone() {
        val trip = syntheticTrip("synthetic-app-shell-saved-trip").let { it.copy(anime = it.anime.copy(name = "Synthetic Saved Trip", nameCn = null)) }
        val trips = application.container.tourRepository
        kotlinx.coroutines.runBlocking { trips.save(trip) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                awaitHome()
                openMenu(HomeCopy.MENU_TRIPS)
                clickResult(trip.anime.name)
                composeRule.onNodeWithTag(TestTags.TRIP_DELETE).assertIsDisplayed()
                val close = requireNotNull(
                    composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).fetchSemanticsNode().config[SemanticsActions.OnClick].action,
                )
                composeRule.runOnUiThread { close(); close() }
                awaitShell()
                assertLayer(TripsCopy.TITLE)

                clickResult(trip.anime.name)
                composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performClick()
                composeRule.letButtonsSettle()
                composeRule.onNode(hasText(CommonCopy.DELETE) and hasAnyAncestor(isDialog())).performClick()
                awaitShell()
                assertLayer(TripsCopy.TITLE)
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodesWithText(trip.anime.name).fetchSemanticsNodes().isEmpty()
                }
                assertNull(kotlinx.coroutines.runBlocking { trips.get(trip.id) })
            }
        } finally {
            kotlinx.coroutines.runBlocking { trips.delete(trip.id) }
        }
    }

    /** What "结束" leaves behind is the first thing on the card, and one tap opens the page where it goes on. */
    @Test
    fun aTripStoppedOnTheWayWaitsOnTheFirstCard() {
        val trip = syntheticTrip("synthetic-app-shell-stopped-trip").let { it.copy(anime = it.anime.copy(name = "Synthetic Stopped Trip", nameCn = null)) }
        val trips = application.container.tourRepository
        val reached = NavigationProgress(
            tourId = trip.id, completedPointIds = setOf(trip.orderedPoints.first().id), state = NavigationState.PLANNED,
        )
        kotlinx.coroutines.runBlocking { trips.save(trip, reached) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                awaitHome()
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodesWithText(TripsCopy.UNFINISHED, substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithText(TripsCopy.progress(1, trip.selectedPoints.size), substring = true).assertIsDisplayed()
                composeRule.onNodeWithText(trip.anime.name).performClick()
                composeRule.onNodeWithText(SavedTripCopy.CONTINUE).assertIsDisplayed()
            }
        } finally {
            kotlinx.coroutines.runBlocking { trips.delete(trip.id) }
        }
    }

    @Test
    fun aReplannedTripKeepsStopNumbersAndAStoppedOneLeavesHome() {
        assertFalse(AndroidLocationProvider.hasLocationPermission(application))
        val originalRuntime = NavigationRuntime.state.value
        val originalActiveTourId = ActiveNavigationStore.get(application)
        val running = replannedRuntime()
        val stopNumber = { number: Int ->
            hasText("$number") and hasAnyAncestor(hasTestTag(TestTags.SHEET))
        }
        try {
            NavigationRuntime.set(running)
            ActivityScenario.launch(MainActivity::class.java).use {
                composeRule.waitUntil(timeoutMillis = 15_000) {
                    composeRule.onAllNodesWithTag(TestTags.NAVIGATION_HEADER).fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodes(stopNumber(2), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                // The place reached before that keeps its line and its number above the one that is left.
                composeRule.onAllNodes(stopNumber(1), useUnmergedTree = true).assertCountEquals(1)
                composeRule.onAllNodesWithText(NavigationCopy.STOP_DONE, useUnmergedTree = true).assertCountEquals(1)
                composeRule.onAllNodes(stopNumber(2), useUnmergedTree = true).assertCountEquals(1)

                // "结束" stops guidance; the trip waits in 我的行程, not on the home screen.
                NavigationRuntime.set(stopped(running))
                Espresso.pressBack()
                awaitHome()
                composeRule.onNodeWithText(HomeCopy.BACK_TO_NAV).assertDoesNotExist()
                composeRule.onNodeWithText(TripsCopy.progress(1, 2), substring = true).assertDoesNotExist()
            }
        } finally {
            NavigationRuntime.set(originalRuntime)
            if (originalActiveTourId == null) ActiveNavigationStore.clear(application)
            else ActiveNavigationStore.set(application, originalActiveTourId)
        }
    }

    /** The first place was reached, then the rest was planned again: only the last one is in the order. */
    private fun replannedRuntime(): NavigationRuntimeState {
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val points = fixture.points.map { it.toPilgrimagePoint() }
        val plan = TourPlan(
            id = "synthetic-app-shell-replanned-tour",
            anime = fixture.subjects.single().anime,
            selectedPoints = points,
            orderedPoints = listOf(points.last()),
            legs = listOf(TourLeg(
                from = points.first().coordinate, to = points.last().coordinate,
                mode = TravelMode.WALK, geometry = emptyList(), steps = emptyList(),
                distanceMeters = 0.0, durationSeconds = 0.0, source = AMAP_WEB_SERVICE_SOURCE,
                provider = MapProvider.AMAP, destinationPointId = points.last().id,
            )),
            mode = TravelMode.WALK,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
            initialStart = points.first().coordinate,
            state = NavigationState.NAVIGATING,
            mapProvider = MapProvider.AMAP,
            regionDataVersion = TEST_REGION_DATA_VERSION,
        )
        return NavigationRuntimeState(
            plan = plan,
            progress = NavigationProgress(
                tourId = plan.id, completedPointIds = setOf(points.first().id),
                state = NavigationState.NAVIGATING,
            ),
            instruction = "Synthetic replanned navigation",
            isRunning = true,
        )
    }

    /** What "结束" leaves: guidance off, the progress saved as planned with what was reached. */
    private fun stopped(running: NavigationRuntimeState) = running.copy(
        progress = running.progress?.copy(state = NavigationState.PLANNED),
        instruction = "Synthetic stopped navigation",
        isRunning = false,
    )

    @Test
    fun appearanceChangesImmediatelyAndPersistsAcrossFreshLaunch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitHome()
            openMenu(HomeCopy.MENU_SETTINGS)
            composeRule.onNodeWithTag(TestTags.SETTINGS).assertIsDisplayed()
            var activityBeforeChange: MainActivity? = null
            scenario.onActivity { activityBeforeChange = it }

            chooseAppearance(DARK)
            assertEquals(AppAppearance.DARK, settings.appearance())
            assertTrue(backgroundLuminance() < 0.2f)
            scenario.onActivity { activity ->
                assertSame(activityBeforeChange, activity)
                assertFalse(WindowCompat.getInsetsController(activity.window, activity.window.decorView).isAppearanceLightStatusBars)
            }
            composeRule.onNodeWithTag(TestTags.SETTINGS).captureFrontendReview("app-settings-dark")

            chooseAppearance(LIGHT)
            assertEquals(AppAppearance.LIGHT, settings.appearance())
            assertTrue(backgroundLuminance() > 0.7f)
            scenario.onActivity { activity ->
                assertSame(activityBeforeChange, activity)
                assertTrue(WindowCompat.getInsetsController(activity.window, activity.window.decorView).isAppearanceLightStatusBars)
            }
            chooseAppearance(DARK)
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            awaitHome()
            openMenu(HomeCopy.MENU_SETTINGS)
            composeRule.onNodeWithTag(TestTags.SETTINGS_CONTENT).performScrollToNode(hasText(DARK))
            composeRule.onNodeWithText(DARK).assertIsSelected()
            assertTrue(backgroundLuminance() < 0.2f)
        }
    }

    /** Home is up with its card over the map. */
    private fun awaitHome() {
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag(TestTags.HOME_SEARCH).fetchSemanticsNodes().isNotEmpty()
        }
        awaitShell()
    }

    private fun awaitShell() {
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag(TestTags.HOME).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(TestTags.HOME).assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag(TestTags.DISCOVERY_MAP).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertIsDisplayed()
        composeRule.onAllNodesWithTag(TestTags.SHEET).assertCountEquals(1)
    }

    private fun search(query: String) {
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).performClick()
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).performTextReplacement(query)
        Espresso.closeSoftKeyboard()
    }

    private fun clickResult(text: String) {
        val result = hasText(text) and hasAnyAncestor(hasTestTag(TestTags.SHEET_LIST))
        composeRule.waitUntil(timeoutMillis = 10_000) { composeRule.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(result)
        composeRule.onAllNodes(result).onFirst().performClick()
    }

    private fun openSearchedPoint(name: String) {
        search(name)
        clickResult(name)
        assertLayer(name)
    }

    /** The card shows exactly one layer, titled [title]. */
    private fun assertLayer(title: String) {
        composeRule.onAllNodesWithTag(TestTags.SHEET).assertCountEquals(1)
        composeRule.onNode(hasText(title) and isHeading()).assertIsDisplayed()
    }

    private fun openMenu(item: String) {
        composeRule.onNodeWithTag(TestTags.HOME_MENU).performClick()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(item).performClick()
        composeRule.letButtonsSettle()
    }

    private fun chooseAppearance(label: String) {
        composeRule.onNodeWithTag(TestTags.SETTINGS_CONTENT).performScrollToNode(hasText(label))
        composeRule.onNodeWithText(label).performClick().assertIsSelected()
    }

    private fun backgroundLuminance(): Float =
        composeRule.onNodeWithTag(TestTags.SETTINGS).captureToImage().toPixelMap()[0, 0].luminance()

    private companion object {
        const val LIGHT = SettingsCopy.LIGHT
        const val DARK = SettingsCopy.DARK
    }
}
