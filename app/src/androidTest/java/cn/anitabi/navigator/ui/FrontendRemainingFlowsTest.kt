package cn.anitabi.navigator.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import cn.anitabi.navigator.SyntheticDiscoveryFixture
import cn.anitabi.navigator.TestAnitabiApplication
import cn.anitabi.navigator.data.network.backend.BackendTransitLiveResponse
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.ActiveNavigationStore
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
import cn.anitabi.navigator.ui.navigation.NavigationRoute
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.home.MapHomeScreen
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.trips.SavedTripRoute
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.FutureStopsCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.trips.MemoryTourDao
import cn.anitabi.navigator.ui.trips.SavedTripActions
import cn.anitabi.navigator.ui.trips.SavedTripsViewModel
import cn.anitabi.navigator.ui.trips.memoryTourRepository
import cn.anitabi.navigator.ui.trips.syntheticTrip
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Production UI with shared synthetic points; no SDK views, route requests or public image fetches. */
class FrontendRemainingFlowsTest {
    @get:Rule val composeRule = createComposeRule()
    private val application = ApplicationProvider.getApplicationContext<TestAnitabiApplication>()

    @Test
    fun savedTripsEntryKeepsOrderAndProgressAndResumesOnlyOnExplicitAction() = runBlocking<Unit> {
        val repository = repository()
        val plan = fixturePlan()
        val progress = NavigationProgress(
            tourId = plan.id, completedPointIds = setOf(plan.selectedPoints.first().id),
            state = NavigationState.DWELLING,
        )
        repository.save(plan, progress)
        val expected = requireNotNull(repository.get(plan.id))
        var recordId by mutableStateOf<String?>(null)
        var resumed: SavedTour? = null
        val savedTrips = SavedTripsViewModel(repository::getSavedTrips)
        val owner = ViewModelStore().apply { put("saved-trips", savedTrips) }
        // The home card on its "my trips" layer; a plain box stands in for the map.
        val tripsLayer = DiscoveryUiState().let { it.copy(panel = it.panel.open(DiscoveryPanel.Trips)) }
        composeRule.setContent {
            AnitabiTheme {
                val saved by savedTrips.state.collectAsState()
                if (recordId == null) MapHomeScreen(
                    ui = HomeUi(discovery = tripsLayer, saved = saved),
                    actions = HomeActions(onSavedTrip = { recordId = it }),
                    mapContent = { Box(it) },
                ) else SavedTripRoute(
                    repository, requireNotNull(recordId),
                    SavedTripActions(
                        onBack = { recordId = null }, onResume = { resumed = it },
                        onReplan = { error("Unexpected replan") },
                    ),
                    map = { _, _ -> },
                )
            }
        }
        composeRule.runOnIdle { savedTrips.refresh() }
        composeRule.waitUntil(5_000) { savedTrips.state.value.loaded }
        composeRule.onNodeWithText(TripsCopy.progress(1, plan.selectedPoints.size), substring = true).assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SyntheticDiscoveryFixture.SUBJECT_NAME).performClick()
        composeRule.onNodeWithText(CONTINUE).assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithText(plan.orderedPoints.first().name).assertIsDisplayed()
        composeRule.onNodeWithText(plan.orderedPoints.last().name).assertIsDisplayed()
        assertTrue(
            composeRule.onNodeWithText(plan.orderedPoints.first().name).fetchSemanticsNode().boundsInRoot.top <
                composeRule.onNodeWithText(plan.orderedPoints.last().name).fetchSemanticsNode().boundsInRoot.top,
        )
        composeRule.onRoot().captureFrontendReview("saved-record-progress")
        composeRule.runOnIdle { assertEquals(null, resumed) }
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(CONTINUE).performClick()
        composeRule.runOnIdle { assertEquals(expected, resumed) }
        assertEquals(expected, repository.get(plan.id))
        Espresso.pressBack()
        composeRule.onNodeWithTag(TestTags.HOME).assertIsDisplayed()
        composeRule.onNodeWithText(SyntheticDiscoveryFixture.SUBJECT_NAME).assertIsDisplayed()
        composeRule.runOnIdle { owner.clear() }
    }

    @Test
    fun savedRecordReplanIsExplicitAndReadFailureKeepsBackAvailable() = runBlocking<Unit> {
        val dao = MemoryTourDao()
        val repository = repository(dao)
        val plan = fixturePlan()
        repository.save(plan)
        val expected = requireNotNull(repository.get(plan.id))
        var recordId by mutableStateOf(plan.id)
        var replanned: SavedTour? = null
        var backCount = 0
        composeRule.setContent {
            AnitabiTheme {
                SavedTripRoute(
                    repository, recordId,
                    SavedTripActions(
                        onBack = { backCount++ }, onResume = { error("Unexpected resume") },
                        onReplan = { replanned = it },
                    ),
                    map = { _, _ -> },
                )
            }
        }
        composeRule.onNodeWithText(REPLAN).assertIsEnabled()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(REPLAN).performClick()
        composeRule.runOnIdle { assertEquals(expected, replanned) }
        assertEquals(expected, repository.get(plan.id))
        composeRule.runOnIdle { dao.failReads = true; recordId = "synthetic-load-failure" }
        composeRule.onNodeWithText(RECOVERY_FAILED).assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("saved-record-read-failure")
        Espresso.pressBack()
        composeRule.runOnIdle { assertEquals(1, backCount) }
    }

    @Test
    fun aTripStoppedPartWayOffersGoingOnAndPlanningAgain() = runBlocking<Unit> {
        val repository = repository()
        val plan = fixturePlan()
        // What "结束" saves: planned again, with the first place reached.
        repository.save(plan, NavigationProgress(plan.id, completedPointIds = setOf(plan.orderedPoints.first().id)))
        val expected = requireNotNull(repository.get(plan.id))
        var resumed: SavedTour? = null
        var replanned: SavedTour? = null
        composeRule.setContent {
            AnitabiTheme {
                SavedTripRoute(
                    repository, plan.id,
                    SavedTripActions(onBack = {}, onResume = { resumed = it }, onReplan = { replanned = it }),
                    map = { _, _ -> },
                )
            }
        }
        composeRule.onNodeWithText(REPLAN).assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithText(CONTINUE).assertIsDisplayed().assertIsEnabled()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(CONTINUE).performClick()
        composeRule.runOnIdle { assertEquals(expected, resumed); assertEquals(null, replanned) }
        composeRule.onNodeWithText(REPLAN).performClick()
        composeRule.runOnIdle { assertEquals(expected, replanned) }
        assertEquals(expected, repository.get(plan.id))
    }

    @Test
    fun futureEditorKeepsFixedEndAndShowsConcurrentStateFailureWithoutSaving() = runBlocking<Unit> {
        val repository = repository()
        val base = fixturePlan()
        val fixedEnd = base.selectedPoints.last().copy(id = "synthetic-fixed-end", name = "Synthetic fixed end")
        val plan = base.copy(
            selectedPoints = base.selectedPoints + fixedEnd,
            orderedPoints = listOf(base.selectedPoints.last(), fixedEnd), endPolicy = EndPolicy.FIXED,
        )
        val progress = NavigationProgress(
            tourId = plan.id, legIndex = -1, state = NavigationState.DWELLING,
            completedPointIds = setOf(plan.selectedPoints.first().id),
        )
        repository.save(plan, progress)
        val expected = requireNotNull(repository.get(plan.id))
        withStoppedTrip(repository, plan, progress) { viewModel ->
            // The dialog is private; enter through its real public ViewModel action, not reflection.
            composeRule.runOnIdle { viewModel.openFutureEditor(plan.selectedPoints) }
            composeRule.onNodeWithText(EDITOR_TITLE).assertIsDisplayed()
            composeRule.letButtonsSettle()
            // One place is behind the user, so the numbers go on from there.
            composeRule.onNode(hasText("2") and hasText(plan.orderedPoints.first().name)).assertExists()
            composeRule.onNode(hasText("3") and hasText(fixedEnd.name)).assertExists()
            // The chosen end has nothing to press.
            composeRule.onAllNodes(hasText(DELETE)).assertCountEquals(1)
            composeRule.onNode(isDialog()).captureFrontendReview("future-editor-fixed-end", nativeWindow = true)
            composeRule.onNode(hasText(DELETE) and isEnabled()).performScrollTo().performClick()
            composeRule.runOnIdle {
                assertEquals(listOf(fixedEnd.id), viewModel.editState.value.futurePoints.map { it.id })
                // Ending navigation during editing is rejected before the planner can request a route.
                NavigationRuntime.update { it.copy(progress = progress.copy(state = NavigationState.ENDED)) }
            }
            composeRule.onNodeWithText(SAVE).performClick()
            composeRule.onNodeWithText(EDIT_FAILED).assertIsDisplayed()
            composeRule.onNodeWithText(SAVE).assertIsEnabled()
            composeRule.onNode(isDialog()).captureFrontendReview("future-editor-save-failure", nativeWindow = true)
            assertEquals(expected, repository.get(plan.id))
            composeRule.onNodeWithText(CANCEL).performClick()
            composeRule.runOnIdle { assertFalse(viewModel.editState.value.isOpen) }
        }
    }

    @Test
    fun futureEditorOfOneTripIsNotSeenOnTheNext() = runBlocking<Unit> {
        val repository = repository()
        val plan = fixturePlan()
        val progress = NavigationProgress(tourId = plan.id, legIndex = -1, state = NavigationState.DWELLING)
        repository.save(plan, progress)
        withStoppedTrip(repository, plan, progress) { viewModel ->
            composeRule.runOnIdle { viewModel.openFutureEditor(plan.selectedPoints) }
            composeRule.onNodeWithText(EDITOR_TITLE).assertIsDisplayed()
            val next = plan.copy(id = "synthetic-next")
            composeRule.runOnIdle { NavigationRuntime.update { it.copy(plan = next, progress = progress.copy(tourId = next.id)) } }
            composeRule.onNodeWithText(EDITOR_TITLE).assertDoesNotExist()
        }
    }

    /** Shows the page of a trip that was stopped before it had a route: no map and no SDK is created for it. */
    private suspend fun withStoppedTrip(
        repository: TourRepository,
        plan: TourPlan,
        progress: NavigationProgress,
        check: suspend (NavigationViewModel) -> Unit,
    ) {
        val previousRuntime = NavigationRuntime.state.value
        val previousActiveId = ActiveNavigationStore.get(application)
        val store = ViewModelStore()
        lateinit var viewModel: NavigationViewModel
        try {
            composeRule.runOnIdle {
                // A trip that seems to run keeps the model from looking for one to recover.
                NavigationRuntime.set(NavigationRuntimeState(plan = plan, progress = progress, isRunning = true))
                viewModel = NavigationViewModel(application, repository, application.container.tourPlanner) { BackendTransitLiveResponse() }
                store.put("remaining-editor", viewModel)
                NavigationRuntime.update { it.copy(isRunning = false) }
            }
            composeRule.setContent {
                AnitabiTheme { NavigationRoute(viewModel, plan.selectedPoints, onBack = {}) }
            }
            check(viewModel)
        } finally {
            composeRule.runOnIdle {
                store.clear()
                NavigationRuntime.set(previousRuntime)
                if (previousActiveId == null) ActiveNavigationStore.clear(application)
                else ActiveNavigationStore.set(application, previousActiveId)
            }
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun fullscreenImageClosesWithBackAndFailureKeepsCloseAction() {
        val previousLoader = SingletonImageLoader.get(application)
        val requests = AtomicInteger()
        val loader = ImageLoader.Builder(application).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    val url = chain.request.data
                    check(url == "$IMAGE_OK?plan=h360" || url == "$IMAGE_FAIL?plan=h360") { "Unexpected image fixture request or size" }
                    requests.incrementAndGet()
                    return if (url == "$IMAGE_FAIL?plan=h360") ErrorResult(
                        image = null, request = chain.request, throwable = IOException("Synthetic image failure"),
                    ) else SuccessResult(
                        image = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
                            .apply { eraseColor(Color.rgb(66, 107, 98)) }.asImage(),
                        request = chain.request, dataSource = DataSource.MEMORY,
                    )
                }
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        try {
            var image by mutableStateOf<String?>(null)
            composeRule.setContent {
                AnitabiTheme {
                    Column {
                        Button(onClick = { image = IMAGE_OK }) { Text("Open fixture image") }
                        Button(onClick = { image = IMAGE_FAIL }) { Text("Open failed fixture image") }
                    }
                    image?.let { DiscoveryImageViewer(it, onClose = { image = null }) }
                }
            }
            composeRule.onNodeWithText("Open fixture image").performClick()
            composeRule.waitUntil(5_000) { requests.get() == 1 }
            composeRule.onNodeWithContentDescription(CLOSE_IMAGE).assertIsDisplayed()
            composeRule.onNode(isDialog()).captureFrontendReview("fullscreen-image", nativeWindow = true)
            pressBackInDialog()
            composeRule.onNodeWithContentDescription(CLOSE_IMAGE).assertDoesNotExist()
            composeRule.onNodeWithText("Open failed fixture image").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(IMAGE_FAILED).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(IMAGE_FAILED).assertIsDisplayed()
            composeRule.onNode(isDialog()).captureFrontendReview("fullscreen-image-failure", nativeWindow = true)
            composeRule.onNodeWithContentDescription(CLOSE_IMAGE).performClick()
            composeRule.runOnIdle { assertEquals(null, image); assertEquals(2, requests.get()) }
        } finally {
            SingletonImageLoader.setUnsafe(previousLoader)
            loader.shutdown()
        }
    }

    private fun fixturePlan(): TourPlan = syntheticTrip("synthetic-remaining-flows")

    private fun repository(dao: MemoryTourDao = MemoryTourDao()) = memoryTourRepository(dao)

    private companion object {
        const val CONTINUE = SavedTripCopy.CONTINUE
        const val REPLAN = SavedTripCopy.REPLAN
        const val RECOVERY_FAILED = SavedTripCopy.FAILED
        const val EDITOR_TITLE = FutureStopsCopy.TITLE
        const val DELETE = CommonCopy.REMOVE
        const val SAVE = FutureStopsCopy.SAVE
        const val CANCEL = CommonCopy.CANCEL
        const val EDIT_FAILED = NavigationMessageCopy.EDIT_CLOSED
        const val CLOSE_IMAGE = "\u5173\u95ed\u56fe\u7247"
        const val IMAGE_FAILED = "\u56fe\u7247\u8fde\u63a5\u5931\u8d25\uff0c\u8bf7\u68c0\u67e5\u7f51\u7edc\u540e\u91cd\u8bd5"
        const val IMAGE_OK = "https://image.anitabi.cn/synthetic-frontend-image.png"
        const val IMAGE_FAIL = "https://image.anitabi.cn/synthetic-frontend-failed.png"
    }
}
