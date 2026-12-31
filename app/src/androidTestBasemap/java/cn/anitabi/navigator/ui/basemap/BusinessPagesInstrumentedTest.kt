package cn.anitabi.navigator.ui.basemap

import android.content.pm.PackageManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.network.baidu.BaiduPurposeConsent
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.design.SECOND_TAP_MILLIS
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.journal.Book
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Offline lab only. Real business sheets and textures, no provider calls or system permission grants. */
@OptIn(DelicateCoilApi::class)
class BusinessPagesInstrumentedTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var controls: PageControls
    private lateinit var book: Book
    private lateinit var previous: ImageLoader
    private lateinit var images: ImageLoader
    private val host: SampleController get() = requireNotNull(controls.current)
    private val discovery get() = book.discovery.state.value
    private val choice = BaiduPurposeConsent(true, { true }, {})

    @Before fun localImagesOnly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "cn.anitabi.navigator.baidutest")
        for (permission in listOf("INTERNET", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION")) {
            check(context.packageManager.checkPermission("android.permission.$permission", context.packageName)
                == PackageManager.PERMISSION_DENIED)
        }
        previous = SingletonImageLoader.get(context)
        images = studyImages(context)
        SingletonImageLoader.setUnsafe(images)
    }

    @After fun restoreLoader() {
        if (::previous.isInitialized) SingletonImageLoader.setUnsafe(previous)
        if (::images.isInitialized) images.shutdown()
    }

    private fun open(page: StudyPage, consent: BaiduPurposeConsent = choice) {
        rule.setContent {
            AnitabiTheme {
                StudyPages(onExit = {}, initial = page, testConsent = consent) { settings, journal ->
                    controls = settings
                    book = journal
                }
            }
        }
        ready(Engine.GLOBAL)
        click("page-master")
    }

    private fun click(tag: String) {
        // The newly opened dialog starts its double-tap guard only after attaching to the window.
        val button = rule.onNodeWithTag(tag)
        rule.waitUntil(timeoutMillis = 5_000) { runCatching { button.fetchSemanticsNode() }.isSuccess }
        rule.mainClock.advanceTimeBy(SECOND_TAP_MILLIS + 100)
        button.performClick()
    }

    private fun ready(engine: Engine) {
        try {
            rule.waitUntil(timeoutMillis = 12_000) {
                rule.runOnUiThread {
                    ::controls.isInitialized && controls.current?.status?.let {
                        it.engine == engine && !it.loading && it.ready
                    } == true
                }
            }
        } catch (error: ComposeTimeoutException) {
            val state = rule.runOnUiThread {
                val page = controls.current
                "${controls.status}, version=${page?.currentCamera?.version}, scene=${page?.scene}, " +
                    "touch=${page?.inGesture}, views=${page?.deck?.mounted}/${page?.deck?.released}"
            }
            throw AssertionError("Missing $engine, last state $state", error)
        }
        rule.runOnIdle {
            assertEquals(1, host.deck.count)
            assertEquals(1, host.deck.mounted - host.deck.released)
            assertTrue(host.lastAlignment?.acceptable == true)
        }
    }

    private fun waitForMapWindow() {
        // The viewer may be gone from the Compose tree one frame before the window returns input.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.runOnUiThread { controls.current?.deck?.hasWindowFocus() == true }
        }
    }

    private fun at(place: GeoPoint): Offset = rule.runOnIdle {
        check(host.deck.hasWindowFocus())
        val origin = IntArray(2).also(host.deck::getLocationOnScreen)
        val p = requireNotNull(host.deck.projected(place))
        check(requireNotNull(host.currentCamera).layout.content.contains(p))
        Offset(origin[0] + p.x, origin[1] + p.y)
    }

    @Test fun previewDragThenKillAndReenableKeepFreeLook() {
        open(StudyPage.PREVIEW)
        ready(Engine.MAINLAND)
        val page = rule.runOnIdle { host }
        val center = rule.runOnIdle { host.position.center }
        val point = at(center)
        val offset = Offset(rule.runOnIdle { host.deck.width * .18f }, 0f)
        NativeTouch.drag(point + offset, point - offset)
        ready(Engine.MAINLAND)
        val displaced = rule.runOnIdle { host.position }
        assertNotEquals(center, displaced.center)
        click("page-master")
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertSame(page, host); assertEquals(displaced, host.position) }
        click("page-master")
        ready(Engine.MAINLAND)
        rule.runOnIdle { assertEquals(displaced, host.position) }
    }

    @Test fun anUndecidedPageNeverMountsStreetUntilConsentAndCanCancelDuringLoading() {
        var withdrawals = 0
        val consent = BaiduPurposeConsent(null, { true }, { withdrawals++ })
        open(StudyPage.PREVIEW, consent)
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { controls.privacy } }
        val page = rule.runOnIdle { assertEquals(0, host.deck.streetMounts); host }
        click("page-deny")
        rule.runOnIdle { assertEquals(false, consent.agreed.value); host.zoom(1f) }
        ready(Engine.GLOBAL)
        rule.runOnIdle {
            assertFalse(controls.privacy)
            assertEquals(0, page.deck.streetMounts)
            controls.slow = true
        }
        click("page-options")
        rule.onNodeWithTag("page-privacy").performScrollTo()
        click("page-privacy")
        click("page-agree")
        rule.runOnIdle {
            assertEquals(true, consent.agreed.value)
            assertEquals(true, controls.consent)
            assertTrue(controls.master && controls.slow)
            assertSame(page, host)
        }
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { page.status.loading } }
        val position = rule.runOnIdle {
            assertEquals(Engine.GLOBAL, page.status.engine)
            assertEquals(2, page.deck.count)
            controls.switch(false)
            assertEquals(1, page.deck.count)
            assertFalse(page.status.loading)
            page.position
        }
        ready(Engine.GLOBAL)
        rule.runOnIdle { controls.slow = false; controls.switch(true) }
        ready(Engine.MAINLAND)
        click("page-options")
        rule.onNodeWithTag("page-privacy").performScrollTo()
        click("page-privacy")
        click("page-deny")
        ready(Engine.GLOBAL)
        rule.runOnIdle {
            assertSame(page, host)
            assertEquals(1, withdrawals)
            assertEquals(position, page.position)
            assertEquals(false, consent.agreed.value)
            assertFalse(controls.privacy)
        }
    }

    @Test fun savedTripRetainsCardAndSceneSwitchIsIndependent() {
        open(StudyPage.SAVED)
        ready(Engine.MAINLAND)
        val page = rule.runOnIdle { host }
        rule.runOnIdle {
            controls.toggle(Scene.DISCOVERY)
            assertSame(page, host)
            assertEquals(Engine.MAINLAND, host.status.engine)
            controls.toggle(Scene.WALK_PREVIEW)
            assertNull(host.status.engine)
        }
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertSame(page, host); assertTrue(controls.master) }
    }

    @Test fun journalHasOneSetOfMarkersAndOpensBothShotsInOrder() {
        open(StudyPage.DAY)
        ready(Engine.MAINLAND)
        val page = rule.runOnIdle { host }
        val before = rule.runOnIdle {
            assertTrue(book.active is Page.Day)
            assertEquals(Scene.WALK_PREVIEW, page.scene)
            requireNotNull(page.currentCamera).version
        }
        val tap = at(SampleScene.stop.coordinate)
        val sheet = rule.onNodeWithTag(TestTags.SHEET).fetchSemanticsNode().boundsInWindow
        val origin = rule.runOnIdle { IntArray(2).also(host.deck.rootView::getLocationOnScreen) }
        val local = tap - Offset(origin[0].toFloat(), origin[1].toFloat())
        assertFalse("Day marker is covered by the sheet, clearance=${(sheet.top - local.y).toInt()}px",
            sheet.contains(local))
        var touched = false
        rule.runOnIdle { page.onTouchStart = { touched = true } }
        NativeTouch.jitteredTap(tap)
        rule.runOnIdle { assertTrue("No touch received by day map", touched) }
        try {
            rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { book.active is Page.Overlap } }
        } catch (error: ComposeTimeoutException) {
            val summary = rule.runOnUiThread {
                "page=" + book.active?.javaClass?.simpleName + " versions=" + before + "/" + page.currentCamera?.version +
                    " engine=" + page.status.label() + " samePage=" + (page === controls.current)
            }
            throw AssertionError("Day tap did not open both shots, $summary", error)
        }
        rule.runOnIdle {
            val overlap = book.active as Page.Overlap
            assertEquals(StudyData.points.slice(1..2).map { it.id }, overlap.scenes.map { it.id })
            controls.switch(false)
        }
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertSame(page, host); assertTrue(book.active is Page.Overlap) }
    }

    @Test fun guidanceShowsOverviewReturnsAndRetainsGalleryThroughHandoff() {
        open(StudyPage.FOLLOW)
        ready(Engine.MAINLAND)
        click(TestTags.NAVIGATION_OVERVIEW)
        ready(Engine.MAINLAND)
        click(TestTags.NAVIGATION_RECENTER)
        ready(Engine.MAINLAND)
        click("page-next")
        click("page-next")
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.runOnUiThread { host.position.center == SampleScene.stop.coordinate && host.status.ready }
        }
        NativeTouch.jitteredTap(at(SampleScene.stop.coordinate))
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("scene_reference").fetchSemanticsNodes().isNotEmpty()
        }
        click("scene_reference")
        rule.onNodeWithContentDescription("下一张").performClick()
        rule.onNodeWithContentDescription(ImageCopy.CLOSE_VIEWER).performClick()
        rule.onNodeWithText("第 3 站 · 田子坊 · 北窗").assertIsDisplayed()
        click("page-master")
        ready(Engine.GLOBAL)
        rule.onNodeWithText("第 3 站 · 田子坊 · 北窗").assertIsDisplayed()
        rule.onNodeWithTag("page-step").assertTextContains("3 / 7", substring = true)
        rule.onNodeWithContentDescription("返回导航").performClick()
        click("page-master")
        ready(Engine.MAINLAND)
        rule.onNodeWithTag("page-step").assertTextContains("3 / 7", substring = true)
    }

    @Test fun navigationZoomAtTheEdgeKeepsTheMapButAPanCanLeaveTheArea() {
        open(StudyPage.FOLLOW)
        ready(Engine.MAINLAND)
        val map = rule.runOnIdle { host.deck.owner }
        val mask = StudyMap.coverage()
        val unsafe = mutableListOf<ViewVersion>()
        rule.runOnIdle {
            host.deck.onStreetCommand = { shot ->
                val bounds = shot.camera.footprint(64f * shot.camera.layout.density)
                if (mask.classify(bounds) != Coverage.INSIDE) unsafe += shot.camera.version
            }
            host.zoom(9f - host.position.zoom)
        }
        ready(Engine.MAINLAND)
        rule.runOnIdle {
            assertSame(map, host.deck.owner)
            assertTrue(host.position.zoom in 9.01f..15.99f)
            val atLimit = requireNotNull(host.currentCamera)
            assertEquals(Coverage.INSIDE, mask.classify(atLimit.footprint(64f * atLimit.layout.density)))
            host.place(host.position.copy(center = requireNotNull(SampleScene.find("沼津")).center))
        }
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertTrue(unsafe.isEmpty()) }
        rule.onNodeWithTag("page-step").assertTextContains("1 / 7", substring = true)
    }

    @Test fun discoveryKeepsIndexDraftAndFilterAndRejectsOldViewportOnDirectJapanSearch() {
        open(StudyPage.DISCOVERY)
        click("go-田子坊")
        ready(Engine.MAINLAND)
        rule.waitUntil(timeoutMillis = 8_000) {
            rule.runOnUiThread { discovery.visibleIds.containsAll(StudyData.points.slice(1..2).map { it.id }) }
        }
        val selected = rule.runOnIdle {
            assertTrue(book.discovery.selectViewport(book.search::addSelections))
            book.discovery.setPinned(listOf(StudyData.work.subjectId), true)
            book.search.state.value.selectedPointIds
        }
        assertTrue(selected.isNotEmpty())
        rule.waitUntil(timeoutMillis = 8_000) { rule.runOnUiThread { discovery.canSelectViewport } }
        val old = rule.runOnIdle { requireNotNull(discovery.viewportSnapshot) }
        val page = rule.runOnIdle { host }
        click("go-下北泽")
        ready(Engine.GLOBAL)
        rule.waitUntil(timeoutMillis = 6_000) { rule.runOnUiThread { discovery.cameraCommand == null } }
        rule.runOnIdle {
            assertSame(page, host)
            assertEquals(SampleScene.find("下北泽")?.center, host.position.center)
            assertFalse(book.discovery.viewportCalculated(old.token, old.visibleIds))
            assertEquals(selected, book.search.state.value.selectedPointIds)
            assertTrue(StudyData.work.subjectId in discovery.pinnedSubjectIds)
        }
        click("go-田子坊")
        ready(Engine.MAINLAND)
        click("go-沼津")
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertEquals(SampleScene.find("沼津")?.center, host.position.center) }
    }

    @Test fun emptyPinningBlocksStreetBeforeTheFirstPointAndReturnsToDay() {
        open(StudyPage.DAY)
        ready(Engine.MAINLAND)
        val prior = rule.runOnIdle {
            book.pages.pin = SampleScene.stop.coordinate
            book.pages.pinning = true
            host
        }
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { controls.current?.scene == Scene.PICK_EMPTY } }
        ready(Engine.GLOBAL)
        val pinMap = rule.runOnIdle {
            assertEquals(0, prior.deck.count)
            assertEquals(prior.deck.mounted, prior.deck.released)
            // Layout and first positioning can retire a pending global view. No street view may start.
            assertEquals(0, host.deck.streetMounts)
            assertEquals(1, host.deck.mounted - host.deck.released)
            host
        }
        val target = SampleScene.stop.coordinate.copy(longitude = SampleScene.stop.coordinate.longitude + .0009)
        NativeTouch.jitteredTap(at(target))
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { !book.pages.pinning } }
        ready(Engine.MAINLAND)
        rule.runOnIdle {
            val point = requireNotNull(book.pages.pin)
            assertEquals(target.longitude, point.longitude, .00005)
            assertEquals(target.latitude, point.latitude, .00005)
            assertEquals(0, pinMap.deck.count)
        }
    }

    @Test fun walkingLeavesOldCallbacksBehindWhenTheHostPausesAndRecreates() {
        open(StudyPage.FOLLOW)
        ready(Engine.MAINLAND)
        val page = rule.runOnIdle { host }
        val position = rule.runOnIdle { host.position }
        repeat(3) {
            rule.runOnUiThread {
                page.pause()
                assertEquals(0, page.deck.count)
                assertEquals(page.deck.mounted, page.deck.released)
                page.resume()
            }
            ready(Engine.MAINLAND)
            rule.runOnIdle { assertSame(page, host); assertEquals(position, host.position) }
        }
        click("page-options")
        rule.onNodeWithTag("page-theme").performScrollTo().assertIsDisplayed()
        click("page-theme")
        rule.runOnIdle { assertFalse("The theme control must close the dialog", controls.options) }
        rule.waitUntil(timeoutMillis = 6_000) { rule.runOnUiThread { controls.current != null && controls.current !== page } }
        ready(Engine.MAINLAND)
        rule.runOnIdle {
            assertEquals(0, page.deck.count)
            assertEquals(page.deck.mounted, page.deck.released)
            assertEquals(position, host.position)
        }
    }

    @Test fun bicycleAndDrivingNeverHandTiltToTheStreetRenderer() {
        open(StudyPage.CYCLE)
        for ((page, mode) in listOf(StudyPage.CYCLE to Scene.CYCLE, StudyPage.DRIVE to Scene.DRIVE)) {
            if (page == StudyPage.DRIVE) {
                click("page-menu")
                click("page-DRIVE")
            }
            ready(Engine.GLOBAL)
            val old = rule.runOnIdle {
                assertEquals(mode, host.scene)
                controls.toggle(mode)
                host
            }
            ready(Engine.MAINLAND)
            click("page-turn")
            rule.waitUntil(timeoutMillis = 6_000) { rule.runOnUiThread { controls.current == null && old.deck.count == 0 } }
            rule.runOnIdle {
                assertEquals(old.deck.mounted, old.deck.released)
                assertEquals(Reason.UNSUPPORTED, controls.status.reason)
            }
            click("page-turn")
            ready(Engine.MAINLAND)
            rule.runOnIdle { assertEquals(mode, host.scene) }
        }
    }

    @Test fun transitTransfersDoNotFallThroughToTheWalkGate() {
        open(StudyPage.TRANSIT)
        ready(Engine.GLOBAL)
        rule.runOnIdle {
            assertEquals(Scene.TRANSIT, host.scene)
            assertTrue(Scene.WALK_FOLLOW in controls.scenes)
            controls.toggle(Scene.TRANSIT)
        }
        ready(Engine.MAINLAND)
        val page = rule.runOnIdle { host }
        repeat(3) { click("page-next") }
        ready(Engine.MAINLAND)
        rule.runOnIdle { assertSame(page, host); assertEquals(Scene.TRANSIT, host.scene) }
        rule.onNodeWithTag("page-step").assertTextContains("4 / 7", substring = true)
        rule.runOnIdle { controls.toggle(Scene.TRANSIT) }
        ready(Engine.GLOBAL)
        rule.onNodeWithTag("page-step").assertTextContains("4 / 7", substring = true)
    }

    @Test fun referencePictureKeepsItsTapLongPressAndPassThroughDrag() {
        open(StudyPage.DISCOVERY)
        click("go-田子坊")
        ready(Engine.MAINLAND)
        fun picture(): Offset {
            val id = StudyData.points[1].id
            val tag = "map_scene_$id"
            val visible = hasTestTag(tag) and hasClickAction()
            rule.waitUntil(timeoutMillis = 6_000) { rule.onAllNodes(visible).fetchSemanticsNodes().isNotEmpty() }
            waitForMapWindow()
            val center = rule.onNode(visible).fetchSemanticsNode().boundsInWindow.center
            return rule.runOnIdle {
                val window = IntArray(2).also(host.deck.rootView::getLocationOnScreen)
                check(host.deck.hasWindowFocus())
                center + Offset(window[0].toFloat(), window[1].toFloat())
            }
        }
        NativeTouch.jitteredTap(picture())
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithContentDescription(ImageCopy.CLOSE_VIEWER).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription(ImageCopy.CLOSE_VIEWER).performClick()
        val from = picture()
        val where = rule.runOnIdle { host.position.center }
        NativeTouch.drag(from, from + Offset(70f, 0f))
        ready(Engine.MAINLAND)
        rule.runOnIdle { assertNotEquals(where, host.position.center) }
        rule.onNodeWithContentDescription(ImageCopy.CLOSE_VIEWER).assertDoesNotExist()
        val at = picture()
        NativeTouch.swipe(at, at, steps = 8, stepMillis = 100L)
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { discovery.panel.current is DiscoveryPanel.Point } }
        rule.runOnIdle {
            val opened = discovery.panel.current as DiscoveryPanel.Point
            assertTrue(opened.pointId in StudyData.points.slice(1..2).map { it.id })
        }
    }

    @Test fun anUnillustratedStopShowsTheNoPictureHintAndDoesNotAdvance() {
        open(StudyPage.FOLLOW)
        ready(Engine.MAINLAND)
        repeat(5) { click("page-next") }
        val bare = StudyData.points[3].coordinate
        rule.waitUntil(timeoutMillis = 6_000) { rule.runOnUiThread { host.position.center == bare && host.status.ready } }
        NativeTouch.jitteredTap(at(bare))
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("暂无参考图", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("page-step").assertTextContains("6 / 7", substring = true)
    }

    @Test fun discoveryDenseTapNeedsNoInverseAndCanBeRevoked() {
        open(StudyPage.DISCOVERY)
        click("go-田子坊")
        ready(Engine.MAINLAND)
        rule.waitUntil(timeoutMillis = 6_000) { rule.runOnUiThread { discovery.canSelectViewport } }
        val taps = StudyData.points.slice(1..2).map { it.id }
        rule.runOnIdle {
            val frame = requireNotNull((host.overlay as DiscoveryPageOverlay).screenDots)
            val ids = frame.points.filter { it.displayCoordinate == SampleScene.stop.coordinate }.map { it.id }
            assertEquals(taps, ids)
        }
        NativeTouch.jitteredTap(at(SampleScene.stop.coordinate))
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { discovery.overlapIds.size == 2 } }
        rule.runOnIdle {
            assertEquals(taps.reversed(), discovery.overlapIds)
            controls.agree(false)
            choice.change(false)
            assertNull(host.status.engine)
        }
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertEquals(taps.reversed(), discovery.overlapIds) }
    }
}
