package cn.anitabi.navigator.ui.journal

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.action.ViewActions
import androidx.test.espresso.matcher.RootMatchers
import androidx.test.espresso.matcher.ViewMatchers
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.MemoryDiscoveryCache
import cn.anitabi.navigator.SyntheticDiscoveryFixture
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.captureFrontendReview
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Uses a private temporary journal, an in-memory catalogue and no location or camera requests. */
class JournalTabsInstrumentedTest {
    @get:Rule val ui = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val folder by lazy { Files.createTempDirectory(context.cacheDir.toPath(), "test-journal").toFile() }
    private lateinit var openBook: Book

    @After fun removeFixture() { folder.deleteRecursively() }

    private fun hideCameraKeyboard() {
        // The note editor is in the camera dialog. The Activity behind it cannot
        // gain focus while the dialog is open, even if its own layout is settled.
        Espresso.onView(ViewMatchers.isRoot()).inRoot(RootMatchers.isDialog())
            .perform(ViewActions.closeSoftKeyboard())
    }

    private fun show(large: Boolean) {
        val data = SyntheticDiscoveryFixture.snapshot()
        val scene = data.points.first().asScene(data.subjects.single())
        val app = AppContainer(context, { TerritoryRegion.OTHER }, { "sample" }, SyntheticDiscoveryFixture,
            MemoryDiscoveryCache(data))
        val store = JournalStore(folder)
        runBlocking {
            check(store.update {
                Journal(favorites = listOf(Favorite(scene)), notes = listOf(JournalNote("雨后的站台")),
                    visits = listOf(Visit(scene, Shooting.SHOT)))
            })
        }
        ui.setContent {
            val pages: BookPages = viewModel()
            val discovery: DiscoveryViewModel = viewModel {
                DiscoveryViewModel(app.discoveryRepository, app.discoveryPreferences, app.locationProvider, SavedStateHandle())
            }
            val search: SearchViewModel = viewModel { SearchViewModel(app.bangumiApi, app.pilgrimageRepository) }
            val scope = rememberCoroutineScope()
            val book = remember {
                Book(app, pages, scope, discovery, search, { false }, {}, {}, store = store)
                    .also { it.switchTo(pages.library); openBook = it }
            }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalBook provides book,
                LocalDensity provides if (large) Density(density.density, 1.6f) else density) {
                AnitabiTheme(if (large) AppAppearance.DARK else AppAppearance.LIGHT) {
                    Box(Modifier.fillMaxSize()) { BookOverlay(book) }
                }
            }
        }
    }

    @Test fun quickActionsInLargeTypeRemainReachableWithBottomTabs() {
        show(large = true)
        val positions = listOf("journal_record", "journal_camera", "journal_album", "journal_footprints").map {
            ui.onNodeWithTag(it).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        assertTrue(positions[0].right <= positions[1].left)
        assertTrue(positions[0].bottom <= positions[2].top)
        assertTrue(positions[2].right <= positions[3].left)
        ui.onNodeWithTag("journal_root").captureFrontendReview("handbook-large")
        ui.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("journal_backup"))
        ui.onNodeWithTag("journal_backup").assertIsDisplayed()
        ui.onNodeWithTag("home_journal").assertIsSelected()
    }

    @Test fun draggingARecommendedPlaceOnlyChangesThePreviewAfterRelease() {
        show(large = false)
        val data = SyntheticDiscoveryFixture.snapshot()
        val sites = data.points.map { it.asScene(data.subjects.single()) }
        val day = JournalDay("2040-03-05").add(sites)
        val request = OutingRequest(day)
        val original = Suggestion(request, day.stops.map { Option(it, "必去") }, emptyList())
        val page = Page.Suggest(null, request).also { it.preview = original }
        ui.runOnIdle { openBook.open(page) }
        val key = "preview_stop_${day.stops.first().id}"
        ui.onNodeWithTag("journal_list").performScrollToNode(hasTestTag(key))
        val row = ui.onNodeWithTag(key).performScrollTo().assertIsDisplayed()
        val distance = row.fetchSemanticsNode().size.height.toFloat()
        row.performTouchInput {
            down(Offset(18.dp.toPx(), centerY))
            repeat(16) { moveBy(Offset(0f, distance / 16)) }
        }
        ui.runOnIdle { assertEquals(original, page.preview) }
        row.performTouchInput { up() }
        ui.runOnIdle {
            assertEquals(original.chosen.reversed(), page.preview?.chosen)
            assertTrue(openBook.store.state.value.journeys.isEmpty())
        }
    }

    @Test fun previewSavesTwoOriginalsButCollectsTheSecondFrameOnlyOnce() {
        show(large = false)
        val data = SyntheticDiscoveryFixture.snapshot()
        val scene = data.points.last().asScene(data.subjects.single())
        val store = openBook.store
        repeat(2) { index ->
            // Enter after capture with a synthetic JPEG. No hardware or photo library is opened.
            val original = folder.resolve("frame-$index.jpg")
            val image = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
            image.eraseColor(if (index == 0) 0xff417376.toInt() else 0xffd1a579.toInt())
            original.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            image.recycle()
            ui.runOnIdle {
                openBook.open(Page.View(scene))
                openBook.open(Page.Camera(scene, null).apply { capture.replace(original) })
            }
            ui.waitForIdle()
            hideCameraKeyboard()
            ui.onNodeWithTag("save_comparison").assertIsDisplayed().assertIsEnabled().performClick()
            ui.waitUntil(10_000) { store.state.value.visits.count { it.photo != null } == index + 1 }
            ui.onNodeWithTag("journal_feedback_action").performClick()
            ui.onNodeWithContentDescription("放大实拍照片").assertExists()
            ui.onNodeWithContentDescription("收起手账").performClick()
            ui.runOnIdle { openBook.switchTo(openBook.pages.library) }
            ui.onNodeWithTag("journal_latest_photo").assertIsDisplayed()
            ui.onNodeWithTag("journal_album").performClick()
            ui.onNodeWithTag("journal_album_${scene.work!!.subjectId}").performClick()
            val latest = store.state.value.visits.first()
            ui.onNodeWithTag("journal_photo_${latest.id}").performClick()
            ui.onNodeWithContentDescription("放大实拍照片").assertExists()
            if (index == 0) {
                ui.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("journal_toggle_retake"))
                ui.onNodeWithTag("journal_toggle_retake").performClick()
                ui.waitUntil(10_000) { scene.id in store.state.value.visits.pendingRetakeIds() }
            }
            ui.onNodeWithContentDescription("收起手账").performClick()
            ui.runOnIdle { openBook.switchTo(openBook.pages.library) }
            ui.onNodeWithTag("journal_footprints").performClick()
            ui.waitUntil(10_000) { ui.onAllNodesWithText("已拍 2/2", substring = true).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription("返回").performClick()
        }
        val saved = store.state.value.visits.mapNotNull { it.photo }
        assertEquals(2, saved.distinctBy { it.name }.size)
        assertTrue(saved.all { store.media(it).length() == it.bytes })
        assertTrue(store.state.value.visits.pendingRetakeIds().isEmpty())
    }

    @Test fun referenceLabelsFollowTheMapNotTheOrderOfNearbyThumbnails() {
        val data = SyntheticDiscoveryFixture.snapshot()
        val base = data.points.first().asScene(data.subjects.single())
        val site = base.copy(point = base.point.copy(name = "田子坊"), episode = "5", timecodeSeconds = 942.0)
        val next = site.copy(point = site.point.copy(id = "angle"), timecodeSeconds = 930.0)
        val extra = site.copy(point = site.point.copy(id = "outside", name = "田子坊3号门"))
        val route = NavigationFrames("walk", listOf(next, site))
        val current = mutableStateOf(site)
        ui.setContent {
            AnitabiTheme {
                FramePicker(listOf(site, next, extra), current.value, enabled = true, route = route) { current.value = it }
            }
        }
        ui.onNodeWithContentDescription("第 2 站，田子坊，第 5 话  15:42").assertIsDisplayed().assertIsSelected()
        ui.onNodeWithContentDescription("第 1 站，田子坊，第 5 话  15:30").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(next, current.value) }
        ui.onNodeWithContentDescription("行程外，田子坊3号门，第 5 话  15:42").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(extra, current.value) }
    }

    @Test fun oneHistoryRowCanOpenEveryPhotoAndSeparateAnActualReturn() {
        show(large = false)
        val data = SyntheticDiscoveryFixture.snapshot()
        val scene = data.points.last().asScene(data.subjects.single())
        val route = NavigationFrames("walk", listOf(scene))
        val stop = route.fallbackStop(scene)
        val store = openBook.store
        val arrival = Visit(scene, Shooting.VISITED, stopId = stop)
        runBlocking { check(store.update { Journal(visits = listOf(arrival)) }) }
        repeat(2) { index ->
            val file = folder.resolve("capture-$index.jpg")
            val image = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            image.eraseColor(if (index == 0) 0xff417376.toInt() else 0xffd1a579.toInt())
            file.outputStream().use { savePixels(image, it) }
            image.recycle()
            ui.runOnIdle { openBook.open(Page.Camera(scene, null, route).apply { capture.replace(file) }) }
            ui.onNodeWithTag("visit_separate").assertIsOff()
            val title = ui.onNodeWithText("第 1 站 · ${scene.name}")
            // On Android 8 the note field can open the IME as the dialog appears.
            // The camera deliberately hides its header while typing.
            hideCameraKeyboard()
            ui.waitUntil(5_000) { title.isDisplayed() }
            title.assertIsDisplayed()
            ui.onNodeWithTag("save_comparison").captureFrontendReview("camera-save", nativeWindow = true)
            ui.onNodeWithTag("save_comparison").assertIsDisplayed().assertIsEnabled().performClick()
            ui.waitUntil(10_000) { store.state.value.visits.count { it.photo != null } == index + 1 }
            // The file is saved before the camera dialog returns to the journal.
            ui.waitUntil(5_000) { ui.onNodeWithTag("journal_feedback_action").isDisplayed() }
        }
        val shots = store.state.value.visits.filter { it.photo != null }
        assertEquals(2, shots.size)
        ui.onNodeWithTag("journal_history").performClick()
        ui.onNodeWithText("已到访 · 已拍 2 张", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("journal_entry_${arrival.id}").assertDoesNotExist()
        ui.onNodeWithTag("journal_card").captureFrontendReview("visit-history", nativeWindow = true)
        ui.onNodeWithTag("journal_entry_${shots.first().id}").performClick()
        val review = ui.onNodeWithTag("journal_list")
        val choices = ui.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("journal_list")))
        for (shot in shots) {
            // Scrolling down to the original can dispose the chooser. Bring the header
            // back first, then scroll the nested row to this exact visit.
            review.performScrollToIndex(0)
            choices.performScrollToKey(shot.id)
            ui.onNodeWithTag("visit_member_${shot.id}").assertIsDisplayed().performClick().assertIsOn()
            val export = "export_${requireNotNull(shot.photo).name}"
            review.performScrollToNode(hasTestTag(export))
            ui.onNodeWithTag(export).assertIsDisplayed()
        }
        ui.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("visit_split"))
        ui.onNodeWithTag("visit_split").performClick()
        ui.waitUntil(5_000) { store.state.value.visits.visitRows().size == 2 }
        ui.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("visit_join"))
        ui.onNodeWithTag("visit_join").performClick()
        ui.mainClock.advanceTimeBy(600)
        val target = "visit_target_${shots.first().id}"
        ui.onNodeWithTag("journal_list").performScrollToNode(hasTestTag(target))
        ui.onNodeWithTag(target).performClick()
        ui.waitUntil(5_000) { store.state.value.visits.visitRows().size == 1 }
        assertEquals(shots.map { it.photo }, store.state.value.visits.mapNotNull { it.photo })
    }

    @Test fun favoritesAndJournalKeepIndependentState() {
        show(large = false)
        ui.onNodeWithTag("home_favorites").performClick()
        ui.onNodeWithTag("journal_root").captureFrontendReview("favorites")
        ui.onNodeWithContentDescription("搜索收藏").performTextReplacement("Alpha")
        Espresso.closeSoftKeyboard()
        ui.onNodeWithTag("home_journal").performClick()
        ui.onNodeWithText("雨后的站台").assertIsDisplayed()
        ui.onNodeWithTag("journal_root").captureFrontendReview("handbook")
        ui.onNodeWithTag("journal_camera").performClick()
        ui.onNodeWithContentDescription("搜索全部镜头").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithTag("journal_album").performScrollTo().performClick()
        ui.onNodeWithTag("journal_card").captureFrontendReview("album", nativeWindow = true)
        ui.onNodeWithTag("journal_list").performScrollToNode(hasTestTag("journal_album_travel"))
        ui.onNodeWithTag("journal_album_travel").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithTag("journal_footprints").performScrollTo().performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("已拍 1/2", substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithTag("home_favorites").performClick()
        ui.onNodeWithContentDescription("搜索收藏").assertTextContains("Alpha")
    }
}
