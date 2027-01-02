package cn.anitabi.navigator.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isDisplayed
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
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
import cn.anitabi.navigator.data.journal.Favorite
import cn.anitabi.navigator.data.journal.StopStatus
import cn.anitabi.navigator.data.journal.Visit
import cn.anitabi.navigator.data.journal.savePhoto
import cn.anitabi.navigator.data.journal.saveNote
import cn.anitabi.navigator.data.journal.JournalNote
import cn.anitabi.navigator.data.journal.Shooting
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.JournalDay
import cn.anitabi.navigator.data.journal.Journey
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.data.journal.personalPlace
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
import cn.anitabi.navigator.ui.journal.BookPages
import cn.anitabi.navigator.ui.journal.Page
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
            composeRule.onRoot().captureFrontendReview("map-point")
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
            composeRule.onRoot().captureFrontendReview("app-trip-selected")
            composeRule.onNodeWithText(SyntheticDiscoveryFixture.FIRST_POINT_NAME).assertIsDisplayed()
            composeRule.onNodeWithContentDescription(CommonCopy.REMOVE).performClick()
            composeRule.onNodeWithText(TripCopy.EMPTY).assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertDoesNotExist()
        }
    }

    @Test
    fun addingAndRemovingAMapPointKeepsTheRouteForAnExistingDay() {
        val snapshot = SyntheticDiscoveryFixture.snapshot()
        val subject = snapshot.subjects.single()
        val first = snapshot.points.first().asScene(subject)
        val second = snapshot.points.last().asScene(subject)
        val day = JournalDay("2040-01-10").add(listOf(first))
        val trip = Journey("原有行程", listOf(day))
        val drafts = application.container.plannerDraftRepository
        val route = day.draft(trip.title)
        drafts.replace(route)
        val store = application.container.journal
        withJournal(Journal(journeys = listOf(trip))) {
            tapJournal("home_map")
            awaitHome()
            openSearchedPoint(second.name)
            tapJournal(TestTags.DISCOVERY_POINT_SELECT)
            composeRule.waitUntil(10_000) { store.state.value.collected.singleOrNull()?.id == second.id }
            composeRule.onNodeWithText(PointCopy.ADDED).assertIsDisplayed()
            assertEquals(route, drafts.state.value.draft)
            tapJournal(TestTags.DISCOVERY_POINT_SELECT)
            composeRule.waitUntil(10_000) { store.state.value.collected.isEmpty() }
            assertEquals(route, drafts.state.value.draft)
            assertEquals(trip, store.state.value.journeys.single())
        }
    }

    @Test
    fun legacyStationStaysSeparateInTheMapPillListAndClearDialog() {
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val source = fixture.points.first().asScene(fixture.subjects.single())
        val station = personalPlace("新宿駅", GeoPoint(35.6895, 139.7004))
        val shots = List(10) { source.copy(point = source.point.copy(id = "901::frame-$it", name = "镜头 ${it + 1}")) }
        val day = JournalDay("2040-01-10", start = station).add(shots)
        val draft = day.draft("原有的一天")
        val drafts = application.container.plannerDraftRepository
        drafts.replace(draft)
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitHome()
            composeRule.onNodeWithText("当天路线 · 10 镜头 + 1 自选").assertIsDisplayed()
            tapJournal(TestTags.TRIP_PILL)
            composeRule.onNodeWithText("10 个镜头，另有 1 个自选地点").assertIsDisplayed()
            composeRule.onNodeWithTag("trip_journal_menu").assertTextContains("更多操作")
            tapJournal(TestTags.TRIP_CLEAR)
            composeRule.onNodeWithText(TripCopy.clearBody(11, 1, true)).assertIsDisplayed()
            composeRule.onNode(isDialog()).captureFrontendReview("route-clear-count", nativeWindow = true)
            composeRule.letButtonsSettle()
            composeRule.onNodeWithText(CommonCopy.CANCEL).performClick()
            assertEquals(draft, drafts.state.value.draft)
            val row = hasTestTag(TestTags.pointRow(station.id))
            composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(row)
            composeRule.letButtonsSettle()
            composeRule.onNode(hasContentDescription(CommonCopy.REMOVE) and hasAnyAncestor(row)).performClick()
            composeRule.onNodeWithText("10 个镜头").assertIsDisplayed()
            assertEquals(shots.map { it.id }, drafts.state.value.draft?.selectedPoints?.map { it.id })
        }
    }

    @Test
    fun savedDayPlanningDoesNotReplaceMapPicksOnEitherExit() {
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val (first, second) = fixture.points.map { it.asScene(fixture.subjects.single()) }
        val day = JournalDay("2040-01-10").add(listOf(first))
        val trip = Journey("已存的一天", listOf(day))
        val initial = Journal(journeys = listOf(trip))
        val app = application.container
        val picks = day.add(listOf(second)).draft("选点草稿").copy(
            schedule = null, manualOrderPointIds = listOf(second.id, first.id),
        )
        app.plannerDraftRepository.replace(picks)
        withJournal(initial) { scenario ->
            repeat(2) { attempt ->
                tapJournal("journal_plans")
                revealJournalRow(hasText(trip.title))
                composeRule.onNodeWithText(trip.title).performClick()
                revealJournalRow(hasText("第 1 天 · ${day.date}"))
                composeRule.onNodeWithText("第 1 天 · ${day.date}").performClick()
                tapJournal("plan_day")
                composeRule.waitUntil(10_000) { composeRule.onNodeWithTag(TestTags.PLANNER_SETTINGS).isDisplayed() }
                assertEquals(day.id, app.routePreviewDrafts.state.value.draft?.schedule?.dayId)
                assertEquals(picks, app.plannerDraftRepository.state.value.draft)
                if (attempt == 0) Espresso.pressBack() else tapJournal(TestTags.SHEET_CLOSE)
                awaitHome()
                composeRule.waitUntil(10_000) { app.routePreviewDrafts.state.value.draft == null }
                scenario.recreate()
                composeRule.onNodeWithText(TripCopy.pill(2)).assertIsDisplayed()
                assertEquals(picks, app.plannerDraftRepository.state.value.draft)
                assertEquals(initial, app.journal.state.value)
            }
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
            pressBackInDialog()
            openJournalAction("离线准备")
            composeRule.onNodeWithText("以 ${SyntheticDiscoveryFixture.FIRST_POINT_NAME} 为中心", substring = true).assertIsDisplayed()
        }
    }

    @Test fun oneSelectionSurvivesAddingAndUndoingTheRestOfTheWork() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitHome()
            search(SyntheticDiscoveryFixture.SUBJECT_NAME)
            clickResult(SyntheticDiscoveryFixture.SUBJECT_NAME)
            assertLayer(SyntheticDiscoveryFixture.SUBJECT_NAME)
            val first = SyntheticDiscoveryFixture.snapshot().points.first()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.pointRow(first.id)))
            composeRule.onNodeWithTag(TestTags.pointRow(first.id)).performClick()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT).performClick()
            Espresso.pressBack()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).performClick()
            composeRule.onNodeWithText("撤销加入 1").assertIsDisplayed()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).performClick()
            composeRule.waitUntil(10_000) {
                application.container.plannerDraftRepository.state.value.draft?.selectedPoints?.map { it.id } == listOf(first.id)
            }
            composeRule.onNodeWithText(TripCopy.pill(1)).assertIsDisplayed()
        }
    }

    @Test fun revisitingAWorkShowsOnlyPersonalOutstandingRetakesFirst() {
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val first = fixture.points.first().asScene(fixture.subjects.single())
        val last = fixture.points.last().asScene(fixture.subjects.single())
        withJournal(Journal(visits = listOf(
            Visit(first, Shooting.RETAKE, 1L), Visit(first, Shooting.SHOT, 2L),
            Visit(last, Shooting.RETAKE, 3L), Visit(last, Shooting.SHOT, 4L, shared = true),
        ))) {
            tapJournal("home_map")
            awaitHome()
            search(SyntheticDiscoveryFixture.SUBJECT_NAME)
            clickResult(SyntheticDiscoveryFixture.SUBJECT_NAME)
            assertLayer(SyntheticDiscoveryFixture.SUBJECT_NAME)
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag("work_retakes").performClick()
            composeRule.onNodeWithText("待补拍 · 1").assertIsDisplayed()
            composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.pointRow(last.id)))
            composeRule.onNodeWithTag(TestTags.pointRow(last.id)).assertIsDisplayed()
        }
    }

    @Test fun localRecommendationIsOnlySavedAfterReviewAndSurvivesRecreation() {
        settings.setAppearance(AppAppearance.DARK)
        val store = application.container.journal
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val favorite = fixture.points.first().asScene(fixture.subjects.single())
        withJournal(Journal(favorites = listOf(Favorite(favorite)))) { scenario ->
            tapJournal("journal_plans")
            revealJournalRow(hasTestTag("journal_suggest"))
            tapJournal("journal_suggest")
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("suggest-dark", nativeWindow = true)
            revealJournalRow(hasTestTag("suggest_from_${favorite.id}"))
            tapJournal("suggest_from_${favorite.id}")
            revealJournalRow(hasTestTag("suggest_preview"))
            composeRule.onNodeWithTag("suggest_preview").assertIsDisplayed().assertIsEnabled()
            tapJournal("suggest_preview")
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodesWithTag("suggest_check").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(store.state.value.journeys.isEmpty())
            composeRule.letButtonsSettle()
            composeRule.onNodeWithText("修改偏好").performScrollTo().performClick()
            revealJournalRow(hasTestTag("suggest_preview"))
            assertTrue(store.state.value.journeys.isEmpty())
            tapJournal("suggest_preview")
            composeRule.waitUntil(15_000) { composeRule.onNodeWithTag("suggest_apply").isDisplayed() }
            scenario.recreate()
            composeRule.onNodeWithTag("suggest_apply").assertIsDisplayed()
            composeRule.onNodeWithTag("suggest_balance").assertIsDisplayed()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag("suggest_apply").assertIsEnabled().performTouchInput { doubleClick() }
            composeRule.waitUntil(10_000) { store.state.value.journeys.isNotEmpty() }
            val day = store.state.value.journeys.single().days.single()
            assertTrue(day.next.any { it.scene.id == favorite.id })
            assertTrue(day.start?.personal == true)
            assertTrue(store.state.value.favorites.single().scene.id == favorite.id)
        }
    }

    private fun withJournal(initial: Journal, test: (ActivityScenario<MainActivity>) -> Unit) {
        val store = application.container.journal
        composeRule.waitUntil(10_000) { store.ready.value }
        val previous = store.state.value
        try {
            kotlinx.coroutines.runBlocking { check(store.update { initial }) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitHome()
                tapJournal("home_journal")
                test(scenario)
            }
        } finally {
            kotlinx.coroutines.runBlocking { check(store.update { previous }) }
        }
    }

    private fun tapJournal(tag: String) {
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(tag).performClick()
    }

    private fun revealJournalRow(matcher: SemanticsMatcher) {
        composeRule.letButtonsSettle()
        if (!composeRule.onNode(matcher).isDisplayed()) {
            composeRule.onNodeWithTag("journal_list").performScrollToNode(matcher)
        }
    }

    @Test
    fun journalSwitchesDaysAndAddsFavoritesToTheDateThatOpenedThem() {
        val source = SyntheticDiscoveryFixture.snapshot()
        val (first, second) = source.points.map { it.asScene(source.subjects.single()) }
        val journey = Journey("分天巡礼", listOf(
            JournalDay("2040-01-08").add(listOf(first)), JournalDay("2040-01-09"),
        ))
        val store = application.container.journal
        withJournal(Journal(favorites = listOf(Favorite(second)), journeys = listOf(journey))) { scenario ->
            tapJournal("journal_plans")
            revealJournalRow(hasText(journey.title))
            composeRule.onNodeWithText(journey.title).performClick()
            revealJournalRow(hasText("第 1 天 · 2040-01-08"))
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("plans-days", nativeWindow = true)
            composeRule.onNodeWithText("第 1 天 · 2040-01-08").performClick()
            composeRule.onNodeWithTag("journal_day_map").assertIsDisplayed()
            composeRule.onNodeWithText(first.name).assertIsDisplayed()
            composeRule.onNodeWithText(SyntheticDiscoveryFixture.SUBJECT_NAME).assertIsDisplayed()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("plan-day")
            tapJournal("journal_date_1")
            composeRule.onNodeWithText(first.name).assertDoesNotExist()
            composeRule.onNodeWithText("这一天还没有安排地点").assertIsDisplayed()
            revealJournalRow(hasTestTag("journal_day_map_add"))
            tapJournal("journal_day_map_add")
            composeRule.onNodeWithTag("journal_picker").assertIsDisplayed()
            Espresso.pressBack()
            composeRule.onNodeWithTag("journal_date_1").assertIsSelected()
            revealJournalRow(hasTestTag("journal_day_favorites"))
            tapJournal("journal_day_favorites")
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("pick-favorites", nativeWindow = true)
            revealJournalRow(hasText("选取"))
            composeRule.onNodeWithText("选取").performClick()
            composeRule.onNodeWithText("添加 1 个地点到 2040-01-09").performClick()
            composeRule.waitUntil(10_000) {
                store.state.value.day(journey.days.last().id)?.stops?.size == 1 &&
                    composeRule.onAllNodesWithText("添加 1 个地点到 2040-01-09").fetchSemanticsNodes().isEmpty()
            }
            scenario.recreate()
            composeRule.onNodeWithTag("journal_date_1").assertIsSelected()
            composeRule.onNodeWithText(second.name).assertIsDisplayed()
            composeRule.onNodeWithTag("journal_feedback_action").assertIsDisplayed()
            tapJournal("journal_date_0")
            composeRule.onNodeWithTag("journal_feedback_action").assertDoesNotExist()
            composeRule.onNodeWithText(first.name).assertIsDisplayed()
            composeRule.onNodeWithText(second.name).assertDoesNotExist()
            tapJournal("journal_date_1")
            composeRule.onNodeWithTag("journal_feedback_action").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("收起手账").performClick()
            awaitHome()
            assertEquals(journey.days.first(), store.state.value.day(journey.days.first().id))
            assertEquals(second.id, store.state.value.day(journey.days.last().id)?.stops?.single()?.scene?.id)
            composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertDoesNotExist()
        }
    }

    @Test
    fun draggingTheLeftHandleReordersTheDayOnlyOnReleaseAndSurvivesReopening() {
        settings.setAppearance(AppAppearance.DARK)
        val data = SyntheticDiscoveryFixture.snapshot()
        val first = data.points.first().asScene(data.subjects.single())
        val names = listOf("原宿站西口", "神宫桥", "明治神宫大鸟居", "代代木公园", "竹下通入口", "表参道天桥", "神宫前", "涩谷站")
        val sites = names.mapIndexed { i, name ->
            first.copy(point = first.point.copy(id = first.id + "-$i", name = name))
        }
        val day = JournalDay("2040-05-01").add(sites)
        val other = JournalDay("2040-05-02").add(sites.take(1))
        val trip = Journey("原宿巡礼", listOf(day, other), pending = listOf(first))
        val store = application.container.journal
        val key = "journal_stop_${day.stops.first().id}"
        withJournal(Journal(journeys = listOf(trip))) { scenario ->
            tapJournal("journal_plans")
            revealJournalRow(hasText(trip.title))
            composeRule.onNodeWithText(trip.title).performClick()
            revealJournalRow(hasText("第 1 天 · ${day.date}"))
            composeRule.onNodeWithText("第 1 天 · ${day.date}").performClick()
            revealJournalRow(hasTestTag(key))
            composeRule.onNodeWithTag(key).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("day-drag", nativeWindow = true)
            fun pull() {
                composeRule.letButtonsSettle()
                val row = composeRule.onNodeWithTag(key).assertIsDisplayed()
                val bottom = composeRule.onNodeWithTag("journal_list").fetchSemanticsNode().boundsInRoot.bottom
                val distance = bottom - row.fetchSemanticsNode().boundsInRoot.center.y
                row.performTouchInput {
                    down(Offset(18.dp.toPx(), centerY))
                    repeat(20) { moveBy(Offset(0f, distance / 20)) }
                }
                row.assertIsDisplayed().assert(hasStateDescription("第 8 站，共 8 站"))
                assertEquals(day, store.state.value.day(day.id))
            }
            pull()
            composeRule.onNodeWithTag(key).performTouchInput { cancel() }
            composeRule.letButtonsSettle()
            assertEquals(day, store.state.value.day(day.id))
            revealJournalRow(hasTestTag(key))
            composeRule.onNodeWithTag(key).performScrollTo()
            pull()
            composeRule.onNodeWithTag(key).performTouchInput { up() }
            val expected = day.copy(stops = day.stops.drop(1) + day.stops.first())
            composeRule.waitUntil(10_000) { store.state.value.day(day.id) == expected }
            scenario.recreate()
            composeRule.onNodeWithTag("journal_date_0").assertIsSelected()
            assertEquals(trip.copy(days = listOf(expected, other)), store.state.value.journeys.single())
            revealJournalRow(hasTestTag(key))
            composeRule.onNodeWithTag(key).assertIsDisplayed()
        }
    }

    @Test
    fun singleAndMultiDeleteConfirmOnlyTheChosenDayAndKeepTheOriginalVisit() {
        val data = SyntheticDiscoveryFixture.snapshot()
        val (a, b) = data.points.map { it.asScene(data.subjects.single()) }
        val c = b.copy(point = b.point.copy(id = b.id + "-third", name = "站前广场"))
        val day = JournalDay("2040-05-01").add(listOf(a, b, c))
        val other = JournalDay("2040-05-02").add(listOf(a, b))
        val trip = Journey("周末巡礼", listOf(day, other))
        val visit = Visit(a, Shooting.SHOT, dayId = day.id, stopId = day.stops.first().id, note = "保留手记")
        val original = Journal(journeys = listOf(trip), favorites = listOf(Favorite(a))).record(visit)
        val store = application.container.journal
        val remove = "journal_confirm_delete_stop"
        fun confirmVisible() {
            composeRule.waitUntil(10_000) { composeRule.onNodeWithTag(remove).isDisplayed() }
            composeRule.letButtonsSettle()
            composeRule.onNodeWithText("从 ${day.date} 删除", substring = true).assertIsDisplayed()
        }
        fun clickVisible(tag: String) {
            revealJournalRow(hasTestTag(tag))
            composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        }
        withJournal(original) { scenario ->
            tapJournal("journal_plans")
            revealJournalRow(hasText(trip.title))
            composeRule.onNodeWithText(trip.title).performClick()
            revealJournalRow(hasText("第 1 天 · ${day.date}"))
            composeRule.onNodeWithText("第 1 天 · ${day.date}").performClick()
            val one = "journal_delete_${day.stops.last().id}"
            clickVisible(one)
            confirmVisible()
            composeRule.onNode(hasText(c.name, substring = true) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            composeRule.onNodeWithText("取消").performClick()
            assertEquals(original, store.state.value)
            clickVisible(one)
            confirmVisible()
            tapJournal(remove)
            composeRule.waitUntil(10_000) { store.state.value.day(day.id)?.stops?.size == 2 }
            assertEquals(StopStatus.REACHED, store.state.value.day(day.id)?.stops?.first()?.status)
            clickVisible("journal_move")
            val picked = "move_pick_${day.stops[1].id}"
            clickVisible(picked)
            composeRule.onNodeWithTag("move_choose_date").assertIsEnabled()
            composeRule.onNodeWithText("全选").performClick()
            scenario.recreate()
            composeRule.onNodeWithTag("move_choose_date").assertIsNotEnabled()
            val warning = composeRule.onNodeWithText("已到访或已跳过的地点不能改期").assertIsDisplayed()
            assertTrue(warning.fetchSemanticsNode().boundsInRoot.bottom <=
                composeRule.onNodeWithTag("delete_selected").fetchSemanticsNode().boundsInRoot.top)
            tapJournal("delete_selected")
            confirmVisible()
            composeRule.onNodeWithTag(remove).captureFrontendReview("day-remove", nativeWindow = true)
            composeRule.onNodeWithText("取消").performClick()
            composeRule.onNodeWithTag(picked).assertIsOn()
            tapJournal("delete_selected")
            confirmVisible()
            tapJournal(remove)
            composeRule.waitUntil(10_000) { store.state.value.day(day.id)?.stops?.isEmpty() == true }
            composeRule.onNodeWithTag("journal_date_0").assertIsSelected()
            assertEquals(original.editDay(day.id) { it.copy(stops = emptyList()) }, store.state.value)
        }
    }

    @Test
    fun journalSplitsMapPicksAcrossDaysThenMovesOneWithoutChangingRoutePicks() {
        val (first, second) = SyntheticDiscoveryFixture.snapshot().points
        val store = application.container.journal
        withJournal(Journal()) {
            tapJournal("journal_plans")
            composeRule.onNodeWithText("从地图选地点").performClick()
            composeRule.onNodeWithContentDescription("搜索地点").performTextReplacement(SyntheticDiscoveryFixture.SUBJECT_NAME)
            Espresso.closeSoftKeyboard()
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithTag("journal_pick_${first.id}").fetchSemanticsNodes().isNotEmpty()
            }
            tapJournal("journal_pick_${first.id}")
            composeRule.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("journal_pick_${second.id}"))
            tapJournal("journal_pick_${second.id}")
            tapJournal("journal_pick_done")
            composeRule.onNodeWithText("创建新行程").performClick()
            tapJournal("create_journey")
            composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("journal_assign").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(store.state.value.journeys.single().days.all { it.stops.isEmpty() })
            tapJournal("journal_check_${first.id}")
            tapJournal("journal_date_1")
            revealJournalRow(hasTestTag("journal_assign"))
            tapJournal("journal_assign")
            composeRule.waitUntil(10_000) { store.state.value.journeys.single().days.last().stops.isNotEmpty() }
            tapJournal("journal_date_0")
            tapJournal("journal_distribute")
            tapJournal("journal_check_${second.id}")
            revealJournalRow(hasTestTag("journal_assign"))
            tapJournal("journal_assign")
            composeRule.waitUntil(10_000) { store.state.value.journeys.single().days.first().stops.isNotEmpty() }
            val days = store.state.value.journeys.single().days
            assertEquals(listOf(second.id, first.id), days.map { it.stops.single().scene.id })
            val row = "journal_stop_${days.first().stops.single().id}"
            revealJournalRow(hasTestTag(row))
            composeRule.onNodeWithTag(row).performScrollTo().performClick()
            composeRule.onNodeWithText("改到另一天").performClick()
            composeRule.onNodeWithText(days.last().date).performClick()
            composeRule.waitUntil(10_000) { store.state.value.day(days.first().id)?.stops?.isEmpty() == true }
            // The write can finish before the edit dialog has given focus back to the day map.
            composeRule.waitUntil(10_000) { composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
            composeRule.onNodeWithTag("journal_day_map").assertIsDisplayed()
            composeRule.onNodeWithTag("journal_date_1").assertIsSelected()
            assertEquals(listOf(first.id, second.id), store.state.value.day(days.last().id)?.stops?.map { it.scene.id })
            composeRule.onNodeWithContentDescription("返回").assertIsDisplayed().performClick()
            val tripHeader = hasText("按天安排") and isHeading() and hasAnyAncestor(isDialog())
            composeRule.waitUntil(10_000) { composeRule.onAllNodes(tripHeader).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNode(tripHeader).assertIsDisplayed()
            composeRule.onNode(hasContentDescription("返回") and hasAnyAncestor(isDialog())).performClick()
            composeRule.onNodeWithTag("journal_picker").assertDoesNotExist()
            composeRule.onNodeWithTag("journal_plans").assertIsSelected()
            tapJournal("home_map")
            awaitHome()
            composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertDoesNotExist()
        }
    }

    @Test
    fun manyDraftSitesStayAvailableAfterCreatingASingleDayAndChoosingOnlyTwo() {
        settings.setAppearance(AppAppearance.DARK)
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val basis = fixture.points.first().asScene(fixture.subjects.single())
        val sample = basis.copy(work = requireNotNull(basis.work).copy(nameCn = "海边的夏日"))
        val sites = List(24) { i ->
            val name = listOf("海滨公园", "车站南口", "旧街区入口", "滨海步道").getOrNull(i) ?: "取景点 ${i + 1}"
            sample.copy(point = sample.point.copy(id = "42::spot-$i", name = name, imageUrl = null,
                coordinate = GeoPoint(35.45 + i * .001, 139.63 + i * .001)), episode = (i / 3 + 1).toString(),
                timecodeSeconds = 70.0 + (i % 3) * 183)
        }
        val start = sample.copy(point = sample.point.copy(id = "42::start", name = "中央车站",
            coordinate = GeoPoint(35.466, 139.622)))
        val today = java.time.LocalDate.now()
        val existing = Journey("海边的夏日 · 车站与旧街区", listOf(
            JournalDay(today.toString()).add(listOf(start)), JournalDay(today.plusDays(1).toString()),
        ))
        val store = application.container.journal
        withJournal(Journal(favorites = listOf(Favorite(start)), journeys = listOf(existing), collected = sites)) { scenario ->
            tapJournal("journal_plans")
            composeRule.onNodeWithTag("journal_root").captureFrontendReview("plans-full")
            revealJournalRow(hasTestTag("journal_suggest"))
            tapJournal("journal_suggest")
            revealJournalRow(hasTestTag("suggest_from_${start.id}"))
            tapJournal("suggest_from_${start.id}")
            revealJournalRow(hasText("半天"))
            composeRule.onNodeWithText("半天").assertIsSelected()
            composeRule.onNodeWithText("两小时").performClick()
            composeRule.onNodeWithText("两小时").assertIsSelected()
            Espresso.closeSoftKeyboard()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("suggest-start", nativeWindow = true)
            revealJournalRow(hasText("公共交通"))
            composeRule.onNodeWithText("公共交通").performClick()
            composeRule.onNodeWithText("公共交通").assertIsSelected()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("suggest-transport", nativeWindow = true)
            composeRule.onNodeWithContentDescription("返回").performClick()
            revealJournalRow(hasTestTag("plans_create"))
            tapJournal("plans_create")
            composeRule.onNodeWithContentDescription("行程天数").performTextReplacement("1")
            Espresso.closeSoftKeyboard()
            revealJournalRow(hasTestTag("create_journey"))
            tapJournal("create_journey")
            composeRule.waitUntil(10_000) { store.state.value.journeys.size == 2 }
            val fresh = store.state.value.journeys.first()
            assertTrue(fresh.days.single().stops.isEmpty())
            assertEquals(sites, fresh.pending)
            for (i in listOf(0, 23)) {
                val tag = "journal_check_${sites[i].id}"
                revealJournalRow(hasTestTag(tag))
                composeRule.onNodeWithTag(tag).assertIsOff()
                tapJournal(tag)
                composeRule.onNodeWithTag(tag).assertIsOn()
                if (i == 0) composeRule.onNodeWithTag("journal_card").captureFrontendReview("draft-many")
            }
            revealJournalRow(hasTestTag("journal_assign"))
            tapJournal("journal_assign")
            composeRule.waitUntil(10_000) { store.state.value.journeys.first().pending.size == 22 }
            scenario.recreate()
            composeRule.onNodeWithTag("journal_distribute").assertIsDisplayed()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("plan-pending")
            revealJournalRow(hasTestTag("plan_day"))
            composeRule.onNodeWithTag("plan_day").assertIsDisplayed().assertIsEnabled()
            assertEquals(listOf(sites.first(), sites.last()), store.state.value.day(fresh.days.single().id)?.stops?.map { it.scene })
            assertEquals(existing, store.state.value.journeys.last())
            revealJournalRow(hasTestTag("journal_move"))
            tapJournal("journal_move")
            composeRule.onNodeWithText("全选").performClick()
            tapJournal("move_choose_date")
            tapJournal("move_new_day")
            pressBackInDialog()
            assertEquals(1, store.state.value.journeys.first().days.size)
            tapJournal("move_choose_date")
            tapJournal("move_new_day")
            scenario.recreate()
            tapJournal("move_confirm")
            composeRule.waitUntil(10_000) { store.state.value.journeys.first().days.size == 2 }
            val changed = store.state.value.journeys.first()
            assertTrue(changed.days.first().stops.isEmpty())
            assertEquals(listOf(sites.first(), sites.last()), changed.days.last().stops.map { it.scene })
            assertEquals(22, changed.pending.size)
        }
    }

    @Test
    fun journalCollectsDraftThenAssignsAndMovesMultipleStopsTogether() {
        settings.setAppearance(AppAppearance.DARK)
        val source = SyntheticDiscoveryFixture.snapshot()
        val (a, b) = source.points.map { it.asScene(source.subjects.single()) }
        val c = b.copy(point = b.point.copy(id = b.id + "-third", name = "站前广场"))
        val store = application.container.journal
        withJournal(Journal(favorites = listOf(a, b, c).map { Favorite(it) })) { scenario ->
            tapJournal("journal_plans")
            composeRule.onNodeWithText("从收藏选地点").performClick()
            composeRule.onNodeWithText("全选").performClick()
            tapJournal("favorites_done")
            assertTrue(store.state.value.journeys.isEmpty())
            pressBackInDialog()
            scenario.recreate()
            composeRule.onNodeWithTag("journal_draft").assertIsDisplayed()
            composeRule.onNodeWithTag("journal_root").captureFrontendReview("draft-ready")
            revealJournalRow(hasTestTag("plans_create"))
            tapJournal("plans_create")
            revealJournalRow(hasTestTag("create_journey"))
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("create-form", nativeWindow = true)
            tapJournal("create_journey")
            composeRule.waitUntil(10_000) { store.state.value.journeys.singleOrNull()?.pending?.size == 3 }
            val journey = store.state.value.journeys.single()
            val (first, second) = journey.days
            assertTrue(journey.days.all { it.stops.isEmpty() })
            for (site in listOf(a, b)) {
                revealJournalRow(hasTestTag("journal_check_${site.id}"))
                tapJournal("journal_check_${site.id}")
            }
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("draft-selection")
            revealJournalRow(hasTestTag("journal_assign"))
            tapJournal("journal_assign")
            composeRule.waitUntil(10_000) { store.state.value.day(first.id)?.stops?.size == 2 }
            val pair = store.state.value.day(first.id)!!.stops
            assertEquals(listOf(c.id), store.state.value.journeys.single().pending.map { it.id })
            tapJournal("journal_date_1")
            tapJournal("journal_distribute")
            composeRule.onNodeWithTag("journal_check_${a.id}").assertDoesNotExist()
            revealJournalRow(hasTestTag("journal_check_${c.id}"))
            tapJournal("journal_check_${c.id}")
            revealJournalRow(hasTestTag("journal_assign"))
            tapJournal("journal_assign")
            composeRule.waitUntil(10_000) { store.state.value.day(second.id)?.stops?.size == 1 }
            assertTrue(store.state.value.journeys.single().pending.isEmpty())
            tapJournal("journal_date_0")
            revealJournalRow(hasTestTag("journal_move"))
            tapJournal("journal_move")
            for (stop in pair) {
                val tag = "move_pick_${stop.id}"
                revealJournalRow(hasTestTag(tag))
                tapJournal(tag)
                composeRule.onNodeWithTag(tag).assertIsOn()
            }
            scenario.recreate()
            composeRule.onNodeWithTag("move_choose_date").assertTextContains("批量改期 · 2")
            composeRule.onNodeWithTag("delete_selected").assertIsEnabled()
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("move-pick", nativeWindow = true)
            tapJournal("move_choose_date")
            composeRule.onNodeWithTag("move_confirm").assertIsNotEnabled()
            tapJournal("move_date_1")
            pressBackInDialog()
            assertEquals(pair, store.state.value.day(first.id)?.stops)
            tapJournal("move_choose_date")
            tapJournal("move_date_1")
            composeRule.onNodeWithTag("journal_card").captureFrontendReview("move-confirm", nativeWindow = true)
            tapJournal("move_confirm")
            composeRule.waitUntil(10_000) { store.state.value.day(first.id)?.stops?.isEmpty() == true }
            scenario.recreate()
            composeRule.onNodeWithTag("journal_date_1").assertIsSelected()
            val result = store.state.value.day(second.id)!!.stops
            assertEquals(c.id, result.first().scene.id)
            assertEquals(pair, result.drop(1))
            assertEquals(3, store.state.value.favorites.size)
        }
    }

    @Test
    fun rescheduleBlocksAConflictUntilOnlyEligibleStopsAreChecked() {
        val data = SyntheticDiscoveryFixture.snapshot()
        val (station, other) = data.points.map { it.asScene(data.subjects.single()) }
        val first = JournalDay("2040-01-10").add(listOf(station, other))
        val second = JournalDay("2040-01-11", station = station)
        val trip = Journey("返程安排", listOf(first, second))
        val store = application.container.journal
        withJournal(Journal(journeys = listOf(trip))) {
            tapJournal("journal_plans")
            revealJournalRow(hasText(trip.title))
            composeRule.onNodeWithText(trip.title).performClick()
            revealJournalRow(hasText("第 1 天 · ${first.date}"))
            composeRule.onNodeWithText("第 1 天 · ${first.date}").performClick()
            revealJournalRow(hasTestTag("journal_move"))
            tapJournal("journal_move")
            composeRule.onNodeWithText("全选").performClick()
            tapJournal("move_choose_date")
            composeRule.onNodeWithTag("move_date_1").assertIsNotEnabled()
            composeRule.onNodeWithTag("move_confirm").assertIsNotEnabled()
            pressBackInDialog()
            assertEquals(trip, store.state.value.journeys.single())
            val duplicate = "move_pick_${first.stops.first().id}"
            revealJournalRow(hasTestTag(duplicate))
            composeRule.onNodeWithTag(duplicate).assertIsOn()
            tapJournal(duplicate)
            tapJournal("move_choose_date")
            composeRule.onNodeWithTag("move_date_1").assertIsEnabled()
            tapJournal("move_date_1")
            tapJournal("move_confirm")
            composeRule.waitUntil(10_000) { store.state.value.day(second.id)?.stops?.size == 1 }
            assertEquals(first.stops.take(1), store.state.value.day(first.id)?.stops)
            assertEquals(second.copy(stops = first.stops.drop(1)), store.state.value.day(second.id))
        }
    }

    @Test
    fun journalRecordsTheChosenOccurrenceAndCanJumpToTheLastDay() {
        val source = SyntheticDiscoveryFixture.snapshot()
        val site = source.points.first().asScene(source.subjects.single())
        val days = List(12) { index ->
            val date = java.time.LocalDate.of(2040, 5, 1).plusDays(index.toLong()).toString()
            JournalDay(date).add(if (index == 0 || index == 11) listOf(site) else emptyList())
        }
        val trip = Journey("跨日重访", days)
        val store = application.container.journal
        withJournal(Journal(journeys = listOf(trip))) {
            tapJournal("journal_plans")
            composeRule.onNodeWithText(trip.title).performClick()
            composeRule.onNodeWithText("第 1 天 · 2040-05-01").performClick()
            composeRule.onNodeWithContentDescription("选择日期").performClick()
            composeRule.onNodeWithContentDescription("查找日期").performTextReplacement("05-12")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithText("第 12 天 · 2040-05-12").performClick()
            composeRule.onNodeWithTag("journal_date_11").assertIsSelected().assertIsDisplayed()
            revealJournalRow(hasText(site.name))
            composeRule.onNodeWithTag("journal_image_${site.id}").performScrollTo().performClick()
            composeRule.onNodeWithText("记一笔").performClick()
            tapJournal("journal_save")
            composeRule.waitUntil(10_000) { store.state.value.visits.size == 1 }
            val saved = store.state.value.visits.single()
            composeRule.onNode(hasTestTag("journal_list") and hasAnyAncestor(hasTestTag("journal_card")))
                .performScrollToNode(hasTestTag("journal_entry_${saved.id}"))
            tapJournal("journal_entry_${saved.id}")
            assertEquals(days.last().stops.single().id, store.state.value.visits.single().stopId)
            assertEquals(days.first(), store.state.value.day(days.first().id))
            assertEquals(1, store.state.value.day(days.last().id)?.finished)
            composeRule.onNodeWithText("查看当天安排", substring = true).performClick()
            composeRule.onNodeWithTag("journal_date_11").assertIsSelected()
            composeRule.onNodeWithText("已到访", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun journalSavesAndFindsARetakeWithoutMarkingAPlannedStop() {
        val source = SyntheticDiscoveryFixture.snapshot()
        val site = source.points.first().asScene(source.subjects.single())
        val day = JournalDay("2040-05-06").add(listOf(site))
        val initial = Journal(favorites = listOf(Favorite(site)), journeys = listOf(Journey("以后去", listOf(day))))
        val store = application.container.journal
        withJournal(initial) {
            tapJournal("home_favorites")
            revealJournalRow(hasText(site.name))
            composeRule.onNodeWithText(site.name).performClick()
            tapJournal("scene_note")
            composeRule.onNodeWithTag("journal_list").performScrollToNode(hasText("待补拍"))
            composeRule.onNodeWithText("待补拍").performClick()
            composeRule.onNodeWithTag("journal_list").performScrollToNode(hasContentDescription("个人笔记"))
            composeRule.onNodeWithContentDescription("个人笔记").performTextReplacement("Light after rain")
            Espresso.closeSoftKeyboard()
            tapJournal("journal_save")
            composeRule.waitUntil(10_000) { store.state.value.visits.singleOrNull()?.note == "Light after rain" }
            tapJournal("journal_feedback_action")
            composeRule.onNodeWithText("Light after rain").assertIsDisplayed()
            assertEquals(day, store.state.value.day(day.id))
            assertNull(store.state.value.visits.single().dayId)
            tapJournal("journal_history")
            composeRule.onNodeWithText("只看待补拍 · 1").performClick()
            revealJournalRow(hasText(site.name))
            composeRule.onNodeWithText(site.name).performClick()
            composeRule.onNodeWithText("Light after rain").assertIsDisplayed()
        }
    }

    @Test
    fun unfinishedJournalOffersContinueSaveAndDiscardOnlyWhenChanged() {
        val store = application.container.journal
        val text = "下雨了，在车站等一会儿。"
        fun answer(label: String) {
            composeRule.waitUntil(5_000) { composeRule.onNodeWithText(label).isDisplayed() }
            composeRule.letButtonsSettle()
            composeRule.onNodeWithText(label).performClick()
        }
        withJournal(Journal()) { scenario ->
            tapJournal("journal_record")
            composeRule.onNodeWithTag("journal_body").assertIsDisplayed()
            closeKeyboardInDialog()
            pressBackInDialog()
            composeRule.waitUntil(5_000) { composeRule.onNodeWithTag("journal_record").isDisplayed() }
            composeRule.onNodeWithText("继续编辑").assertDoesNotExist()
            tapJournal("journal_record")
            composeRule.onNodeWithTag("journal_body").performTextReplacement(text)
            closeKeyboardInDialog()
            tapJournal(TestTags.SHEET_CLOSE)
            answer("继续编辑")
            composeRule.onNodeWithTag("journal_body").assertTextContains(text)
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("继续编辑").fetchSemanticsNodes().isEmpty() }
            closeKeyboardInDialog()
            pressBackInDialog()
            answer("保存")
            composeRule.waitUntil(10_000) { store.state.value.notes.singleOrNull()?.note == text }
            scenario.recreate()
            composeRule.onNodeWithTag("journal_latest_note").assertIsDisplayed()
            tapJournal("journal_record")
            composeRule.onNodeWithTag("journal_body").performTextReplacement("不保存这一段")
            closeKeyboardInDialog()
            pressBackInDialog()
            answer("放弃")
            composeRule.onNodeWithTag("journal_latest_note").assertIsDisplayed()
            assertEquals(text, store.state.value.notes.single().note)
        }
    }

    @Test
    fun failedPhotoSaveKeepsTheAttachmentAndTextForRetry() {
        val store = application.container.journal
        val text = "留给下一次的记录"
        val file = java.io.File.createTempFile("unreadable-frame", ".jpg", application.cacheDir)
        try {
            file.writeText("unreadable")
            withJournal(Journal()) { scenario ->
                tapJournal("journal_record")
                composeRule.onNodeWithTag("journal_body").performTextReplacement(text)
                closeKeyboardInDialog()
                scenario.onActivity {
                    val note = ViewModelProvider(it)[BookPages::class.java].stack.last() as Page.Note
                    note.attachment.replace(file)
                }
                tapJournal(TestTags.SHEET_CLOSE)
                composeRule.letButtonsSettle()
                composeRule.onNodeWithText("保存").performClick()
                composeRule.waitUntil(10_000) { composeRule.onNodeWithText("未能保存", substring = true).isDisplayed() }
                assertTrue(store.state.value.notes.isEmpty())
                assertTrue(file.exists())
                scenario.recreate()
                composeRule.onNodeWithTag("journal_body").assertTextContains(text)
                revealJournalRow(hasText("移除配图"))
                composeRule.onNodeWithText("移除配图").performClick()
                assertFalse(file.exists())
                tapJournal("journal_save")
                composeRule.waitUntil(10_000) { store.state.value.notes.singleOrNull()?.note == text }
                assertNull(store.state.value.notes.single().photo)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun tabSwitchesKeepMapSearchSeparateFromEpisodeSearch() {
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val (first, last) = fixture.points.map { it.asScene(fixture.subjects.single()) }
        val initial = Journal(favorites = listOf(Favorite(first), Favorite(last)),
            visits = listOf(Visit(last, Shooting.SHOT, 1L)))
        withJournal(initial) {
            tapJournal("home_map")
            awaitHome()
            search("Synthetic")
            tapJournal("home_favorites")
            composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertDoesNotExist()
            for (query in listOf("EP02", "02", "2")) {
                revealJournalRow(hasContentDescription("搜索收藏"))
                composeRule.onNodeWithContentDescription("搜索收藏").performClick().performTextReplacement(query)
                // The first result and its status must be readable without hiding the IME or scrolling.
                composeRule.waitUntil(5_000) {
                    composeRule.onNodeWithText(last.name).isDisplayed() &&
                        composeRule.onNodeWithText("想去 · 已拍", substring = true).isDisplayed()
                }
                Espresso.closeSoftKeyboard()
                composeRule.waitUntil(5_000) { composeRule.onNodeWithTag("favorites_select").isDisplayed() }
                revealJournalRow(hasText(last.name))
                composeRule.onNodeWithText(last.name).assertIsDisplayed()
                composeRule.onNodeWithText("想去 · 已拍", substring = true).assertIsDisplayed()
                composeRule.onNodeWithText(first.name).assertDoesNotExist()
            }
            for (tab in listOf("journal_plans", "home_journal")) {
                tapJournal(tab)
                composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertDoesNotExist()
            }
            tapJournal("home_map")
            composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertTextContains("Synthetic")
            assertEquals(initial, application.container.journal.state.value)
        }
    }

    @Test
    fun journalKeepsUnlinkedTextThroughSelectionRotationAndHistory() {
        val store = application.container.journal
        withJournal(Journal()) { scenario ->
            composeRule.onNodeWithTag("home_journal").assertIsSelected()
            composeRule.onNodeWithTag("journal_root").captureFrontendReview("empty-journal")
            listOf("journal_record", "journal_camera", "journal_album", "journal_footprints").forEach {
                composeRule.onNodeWithTag(it).assertIsDisplayed()
            }
            tapJournal("journal_record")
            composeRule.onNodeWithTag("journal_body").performTextReplacement("雨停了，在车站前坐了一会儿。")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("journal_attach_scene"))
            tapJournal("journal_attach_scene")
            composeRule.onNodeWithContentDescription("搜索全部镜头").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("返回").performClick()
            composeRule.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("journal_body"))
            composeRule.onNodeWithTag("journal_body").assertTextContains("雨停了，在车站前坐了一会儿。")
            scenario.recreate()
            composeRule.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("journal_body"))
            composeRule.onNodeWithTag("journal_body").assertIsDisplayed().assertTextContains("雨停了，在车站前坐了一会儿。")
            tapJournal("journal_save")
            composeRule.waitUntil(10_000) { store.state.value.notes.singleOrNull()?.note == "雨停了，在车站前坐了一会儿。" }
            val saved = store.state.value.notes.single()
            assertTrue(store.state.value.visits.isEmpty())
            composeRule.onNodeWithTag("journal_latest_note").assertIsDisplayed()
            composeRule.onNodeWithTag("journal_root").captureFrontendReview("journal")
            tapJournal("journal_history")
            tapJournal("journal_by_work")
            tapJournal("journal_entry_${saved.id}")
            composeRule.onNodeWithTag("journal_read_body").assertIsDisplayed()
        }
    }

    @Test
    fun journalDraftSkipsAnExistingOccurrenceAndRestoresOnlyNewStops() {
        settings.setAppearance(AppAppearance.DARK)
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val (first, second) = fixture.points.map { it.asScene(fixture.subjects.single()) }
        val old = JournalDay("2040-06-01").add(listOf(first))
        val next = JournalDay("2040-06-02").add(listOf(second))
        val initial = Journal(journeys = listOf(Journey("两天", listOf(old, next))),
            favorites = listOf(Favorite(first), Favorite(second)))
        val store = application.container.journal
        withJournal(initial) {
            tapJournal("home_favorites")
            for (scene in listOf(first, second)) {
                revealJournalRow(hasText(scene.name))
                composeRule.onNodeWithText(scene.name).performClick()
                revealJournalRow(hasTestTag("scene_plan"))
                tapJournal("scene_plan")
                tapJournal("journal_stash")
                pressBackInDialog()
            }
            tapJournal("journal_plans")
            composeRule.letButtonsSettle()
            composeRule.onNodeWithTag("journal_root").captureFrontendReview("plans-dark")
            tapJournal("journal_draft")
            revealJournalRow(hasText("第 2 天 · 2040-06-02"))
            composeRule.onNodeWithText("第 2 天 · 2040-06-02").performClick()
            revealJournalRow(hasTestTag("journal_check_${second.id}"))
            composeRule.onNodeWithTag("journal_check_${second.id}").assertIsNotEnabled()
            revealJournalRow(hasTestTag("journal_check_${first.id}"))
            tapJournal("journal_check_${first.id}")
            revealJournalRow(hasTestTag("journal_assign"))
            tapJournal("journal_assign")
            composeRule.waitUntil(10_000) { store.state.value.day(next.id)?.stops?.size == 2 }
            tapJournal("journal_feedback_action")
            composeRule.waitUntil(10_000) { store.state.value == initial }
            composeRule.onNodeWithContentDescription("返回").performClick()
            pressBackInDialog()
            composeRule.onNodeWithTag("journal_draft").assertIsDisplayed()
        }
    }

    @Test
    fun anExplicitDayAddsAndUndoesOnlyThatDaysStop() {
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val site = fixture.points.first().asScene(fixture.subjects.single())
        val first = JournalDay("2040-06-01").add(listOf(site))
        val second = JournalDay("2040-06-02")
        val initial = Journal(journeys = listOf(Journey("周末巡礼", listOf(first, second))),
            favorites = listOf(Favorite(site)))
        val store = application.container.journal
        withJournal(initial) {
            tapJournal("journal_plans")
            revealJournalRow(hasText("周末巡礼"))
            composeRule.onNodeWithText("周末巡礼").performClick()
            revealJournalRow(hasText("第 2 天 · 2040-06-02"))
            composeRule.onNodeWithText("第 2 天 · 2040-06-02").performClick()
            revealJournalRow(hasTestTag("journal_day_favorites"))
            tapJournal("journal_day_favorites")
            composeRule.letButtonsSettle()
            revealJournalRow(hasText(site.name))
            composeRule.onNodeWithText(site.name).performScrollTo().performClick()
            revealJournalRow(hasTestTag("scene_plan"))
            tapJournal("scene_plan")
            composeRule.waitUntil(10_000) { store.state.value.day(second.id)?.stops?.size == 1 }
            assertEquals(first, store.state.value.day(first.id))
            tapJournal("journal_feedback_action")
            composeRule.waitUntil(10_000) { store.state.value == initial }
        }
    }

    @Test
    fun savedPhotoAndLaterTextHaveIndependentLinksAndOneWorkProgress() {
        val fixture = SyntheticDiscoveryFixture.snapshot()
        val site = fixture.points.first().asScene(fixture.subjects.single())
        val store = application.container.journal
        val original = java.io.File.createTempFile("test-view", ".jpg", application.cacheDir)
        val image = android.graphics.Bitmap.createBitmap(720, 360, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, 0f, 360f, 0xff588681.toInt(), 0xfff6d495.toInt(),
                android.graphics.Shader.TileMode.CLAMP)
        }
        android.graphics.Canvas(image).drawPaint(paint)
        original.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        image.recycle()
        val added = mutableListOf<java.io.File>()
        try {
            withJournal(Journal()) {
                val shot = kotlinx.coroutines.runBlocking {
                    val visit = store.savePhoto(site, null, original, null, "傍晚的站台")
                    added.add(store.media(requireNotNull(visit.photo)))
                    val travel = store.saveNote(JournalNote(dateMillis = visit.dateMillis - 1000), original)
                    added.add(store.media(requireNotNull(travel.photo)))
                    store.saveNote(JournalNote(note = "回去的路上，车站的灯亮了。", dateMillis = visit.dateMillis + 60_000))
                    visit
                }
                composeRule.waitUntil(10_000) {
                    composeRule.onAllNodesWithTag("journal_latest_photo").fetchSemanticsNodes().isNotEmpty()
                }
                tapJournal("journal_latest_note")
                composeRule.onNodeWithText("回去的路上，车站的灯亮了。").assertIsDisplayed()
                // Both sheets have their own window, which can take focus after the Activity.
                composeRule.onNodeWithContentDescription("返回").performClick()
                tapJournal("journal_latest_photo")
                composeRule.onNodeWithText("巡礼回顾").assertIsDisplayed()
                composeRule.onNodeWithContentDescription("返回").performClick()
                tapJournal("journal_album")
                composeRule.onNodeWithTag("journal_album_travel").assertIsDisplayed()
                tapJournal("journal_album_${site.work!!.subjectId}")
                tapJournal("journal_photo_${shot.id}")
                composeRule.onNodeWithText("巡礼回顾").assertIsDisplayed()
                composeRule.onNodeWithContentDescription("收起手账").performClick()
                tapJournal("home_journal")
                tapJournal("journal_footprints")
                composeRule.waitUntil(10_000) {
                    composeRule.onAllNodesWithText("已拍 1/2", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithTag("journal_footprints_0").assertIsSelected()
            }
        } finally {
            original.delete()
            added.forEach { it.delete() }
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
            // Unlike the search result, the second work row may only be composed after scrolling.
            val second = hasText(SyntheticDiscoveryFixture.SECOND_POINT_NAME)
            composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(second)
            composeRule.onNode(second and hasAnyAncestor(hasTestTag(TestTags.SHEET_LIST))).assertIsDisplayed().performClick()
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
        val journal = application.container.journal
        composeRule.waitUntil(10_000) { journal.ready.value }
        val previousJournal = journal.state.value
        val future = JournalDay("2041-03-14")
        val site = fixture.points.last().asScene(fixture.subjects.single())
        try {
            kotlinx.coroutines.runBlocking {
                check(journal.update { Journal(favorites = listOf(Favorite(site)), journeys = listOf(Journey("下次再来", listOf(future)))) })
            }
            NavigationRuntime.set(runtime)
            ActivityScenario.launch(MainActivity::class.java).use {
                assertNavigationVisible()
                Espresso.pressBack()
                awaitHome()
                composeRule.onNodeWithTag(TestTags.NAVIGATION_HEADER).assertDoesNotExist()
                assertRuntimePreserved()

                // The home card offers a way back; so does "my trips" in the menu.
                composeRule.onNodeWithTag("home_journal").performClick()
                tapJournal("journal_plans")
                composeRule.onNodeWithText("下次再来").performClick()
                composeRule.onNodeWithText("第 1 天 · 2041-03-14").performClick()
                tapJournal("journal_day_favorites")
                composeRule.onNodeWithText("选取").performClick()
                composeRule.onNodeWithText("添加 1 个地点到 2041-03-14").performClick()
                composeRule.waitUntil(10_000) {
                    journal.state.value.day(future.id)?.stops?.singleOrNull()?.scene?.id == site.id &&
                        composeRule.onAllNodesWithText("添加 1 个地点到 2041-03-14").fetchSemanticsNodes().isEmpty()
                }
                composeRule.onNodeWithContentDescription("收起手账").performClick()
                awaitHome()
                assertRuntimePreserved()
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
            kotlinx.coroutines.runBlocking { check(journal.update { previousJournal }) }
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
    fun aTripStoppedOnTheWayWaitsInDiscovery() {
        val trip = syntheticTrip("synthetic-app-shell-stopped-trip").let { it.copy(anime = it.anime.copy(name = "Synthetic Stopped Trip", nameCn = null)) }
        val trips = application.container.tourRepository
        val reached = NavigationProgress(
            tourId = trip.id, completedPointIds = setOf(trip.orderedPoints.first().id), state = NavigationState.PLANNED,
        )
        kotlinx.coroutines.runBlocking { trips.save(trip, reached) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                awaitHome()
                tapJournal("home_discover")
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

    /** The home map has no card until the user asks for a list or place. */
    private fun awaitHome() {
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag(TestTags.HOME_SEARCH).fetchSemanticsNodes().isNotEmpty()
        }
        awaitShell()
        composeRule.onNodeWithTag("home_map").assertIsSelected()
        composeRule.onNodeWithTag("main_tabs").assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SHEET).assertDoesNotExist()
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
