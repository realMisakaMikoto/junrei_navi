package cn.anitabi.navigator.ui.basemap

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.design.SECOND_TAP_MILLIS
import cn.anitabi.navigator.ui.discovery.DiscoveryCity
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.journal.Book
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Public controls and in-memory artwork only. Native tiles require a separate map-purpose opt-in. */
class LivePagesInstrumentedTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var controls: PageControls
    private lateinit var book: Book
    private val host get() = requireNotNull(controls.current)
    private val discovery get() = book.discovery.state.value

    private fun open(initial: StudyPage, search: (suspend () -> TourPlan)? = null) {
        val requested = InstrumentationRegistry.getArguments().getString("liveMap")
        val fallback = requested == "global-only" && initial == StudyPage.TRANSIT &&
            !BuildConfig.TRIAL_SCOPE && !BuildConfig.BAIDU_API_KEY_CONFIGURED
        assumeTrue(requested == "reviewed" || fallback)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BasemapApplication
        check(app.packageName == "cn.anitabi.navigator.baidutest" && isLiveMap)
        if (!fallback) check(app.container.baiduStreetConsent.agreed.value == true)
        check(!cn.anitabi.navigator.navigation.AndroidLocationProvider.hasFineLocationPermission(app))
        rule.setContent {
            val activity = requireNotNull(LocalActivity.current)
            DisposableEffect(activity) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            AnitabiTheme {
                StudyPages(onExit = {}, initial = initial, walkSource = search) { params, journal ->
                    controls = params
                    book = journal
                }
            }
        }
        ready(Engine.GLOBAL)
        click("page-master")
    }

    private fun click(tag: String) {
        val node = rule.onNodeWithTag(tag)
        rule.waitUntil(timeoutMillis = 5_000) { runCatching { node.fetchSemanticsNode() }.isSuccess }
        rule.mainClock.advanceTimeBy(SECOND_TAP_MILLIS + 100)
        node.performClick()
    }

    private fun ready(engine: Engine) {
        try {
            rule.waitUntil(timeoutMillis = 15_000) {
                rule.runOnUiThread {
                    ::controls.isInitialized && controls.current?.status?.let {
                        it.engine == engine && it.ready && !it.loading
                    } == true
                }
            }
            rule.runOnIdle {
                assertEquals(engine == Engine.MAINLAND, host.deck.nativeStreet)
                assertTrue(host.lastAlignment?.acceptable == true)
                assertEquals(1, host.deck.count)
                if (engine == Engine.MAINLAND) assertFalse(host.status.copyright.isNullOrBlank())
            }
        } finally {
            if (::controls.isInitialized) rule.runOnUiThread {
                val h = controls.current ?: return@runOnUiThread
                val stat = h.status
                val f = h.deck.nativeFrames
                val line = "LIVE stage=${h.scene} engine=${stat.engine} reason=${stat.reason} ready=${stat.ready}" +
                    " ms=${stat.elapsed} auth=${stat.auth} views=${h.deck.mounted}/${h.deck.released}" +
                    " gaps=${h.deck.drawsWithoutMap} first=${f.firstFrame} tried=${h.deck.streetMounts} released=${f.released}" +
                    " loaded=${f.loaded} tile=${f.tile} render=${f.rendered} draw=${f.drawn} match=${f.matched}" +
                    " loadMs=${f.loadMs} tileMs=${f.tileMs} renderMs=${f.renderMs} mismatch=${f.mismatch}" +
                    " correction=${f.corrected} anchorDp=${f.lastAlignment?.anchorDp} scale=${f.lastAlignment?.scaleError}"
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                    putString("stream", "\n$line\n")
                })
            }
        }
    }

    private fun atStop(): Offset = rule.runOnIdle {
        check(host.deck.hasWindowFocus())
        val origin = IntArray(2).also(host.deck::getLocationOnScreen)
        val point = requireNotNull(host.deck.projected(SampleScene.stop.coordinate))
        check(requireNotNull(host.currentCamera).layout.content.contains(point))
        Offset(origin[0] + point.x, origin[1] + point.y)
    }

    private fun checkLine(visible: Boolean) {
        rule.waitUntil(timeoutMillis = 6_000) {
            rule.runOnUiThread { (host.overlay as? RoutePageOverlay)?.let { (it.baiduLinesDrawn > 0) == visible } == true }
        }
        if (visible) rule.onNodeWithText(RouteMapCopy.BAIDU_TILES_REQUIRED).assertDoesNotExist()
        else rule.onNodeWithText(RouteMapCopy.BAIDU_TILES_REQUIRED).assertExists()
    }

    @Test fun restrictedFixtureOnlyDrawsOnCommittedNativeTiles() {
        var requests = 0
        // Exercise the same source controls without borrowing the device owner's search consent.
        open(StudyPage.PREVIEW) {
            requests++
            val sample = StudyData.plan()
            sample.copy(legs = sample.legs.map { it.copy(provider = MapProvider.BAIDU) },
                mapProvider = MapProvider.BAIDU)
        }
        ready(Engine.MAINLAND)
        click("walk-request")
        click("walk-dismiss")
        rule.runOnIdle { assertEquals(0, requests) }
        click("walk-request")
        click("walk-confirm")
        checkLine(true)
        val previewZoom = rule.runOnIdle { host.position.zoom }
        rule.runOnIdle { host.zoom(7f - previewZoom) }
        ready(Engine.GLOBAL)
        checkLine(false)
        rule.runOnIdle { host.zoom(previewZoom - 7f) }
        ready(Engine.MAINLAND)
        checkLine(true)
        click("page-master")
        ready(Engine.GLOBAL)
        checkLine(false)
        click("page-master")
        ready(Engine.MAINLAND)
        checkLine(true)
        val preview = rule.runOnIdle { host }
        click("page-menu")
        click("page-FOLLOW")
        rule.waitUntil(timeoutMillis = 6_000) { rule.runOnUiThread { controls.current != null && host !== preview } }
        ready(Engine.MAINLAND)
        click("page-next")
        checkLine(true)
        click("page-master")
        ready(Engine.GLOBAL)
        checkLine(false)
        rule.onNodeWithTag("page-step").assertTextContains("2 / 7", substring = true)
        rule.runOnIdle {
            assertEquals(1, requests)
            assertNull(book.app.baiduRouteConsent.agreed.value)
        }
    }

    /** Separate opt-in. Never inferred from the liveMap argument, camera motion or a CI task. */
    @Test fun oneAuthorizedSdkWalkStaysOnNativeTiles() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("walkPurpose") == "one-approved-walk")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BasemapApplication
        var requests = 0
        open(StudyPage.PREVIEW) {
            check(++requests == 1)
            compareAuthorizedWalk(app, host.deck)
        }
        ready(Engine.MAINLAND)
        click("walk-request")
        click("walk-confirm")
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("百度步行 · 仅本次").fetchSemanticsNodes().isNotEmpty()
        }
        ready(Engine.MAINLAND)
        checkLine(true)
        rule.runOnIdle { assertEquals(false, book.app.baiduRouteConsent.agreed.value) }
        click("page-master")
        ready(Engine.GLOBAL)
        checkLine(false)
        click("page-master")
        ready(Engine.MAINLAND)
        checkLine(true)
        click("walk-clear")
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.runOnUiThread { (host.overlay as RoutePageOverlay).baiduLinesDrawn == 0 }
        }
        assertEquals(1, requests)
    }

    @Test fun transitUsesTheAppTimelineAcrossWalkingRidingAndTransfer() {
        open(StudyPage.TRANSIT)
        ready(Engine.GLOBAL)
        val initial = rule.runOnIdle { host }
        repeat(3) { click("page-next") }
        ready(Engine.GLOBAL)
        rule.onNodeWithTag("page-step").assertTextContains("4 / 7", substring = true)
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("示例 1 号线", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        click("page-master")
        ready(Engine.GLOBAL)
        rule.onNodeWithTag("page-step").assertTextContains("4 / 7", substring = true)
        repeat(2) { click("page-next") }
        ready(Engine.GLOBAL)
        rule.onNodeWithTag("page-step").assertTextContains("6 / 7", substring = true)
        rule.runOnIdle {
            assertSame(initial, host)
            assertEquals(Scene.TRANSIT, host.scene)
            assertNull(book.app.baiduRouteConsent.agreed.value)
            assertEquals(0, host.deck.streetMounts)
        }
    }

    @Test fun previewAndSavedTripKeepThePageAndCamera() {
        open(StudyPage.PREVIEW)
        ready(Engine.MAINLAND)
        val start = rule.runOnIdle { host.position.center }
        val point = atStop()
        val dx = rule.runOnIdle { Offset(host.deck.width * .16f, 0f) }
        NativeTouch.drag(point + dx, point - dx)
        ready(Engine.MAINLAND)
        val moved = rule.runOnIdle { host.position }
        assertTrue(start != moved.center)
        click("page-master")
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertTrue(moved == host.position) }
        click("page-master")
        ready(Engine.MAINLAND)
        rule.runOnIdle { assertTrue(moved == host.position) }
        val preview = rule.runOnIdle { host }
        click("page-menu")
        click("page-SAVED")
        // The old preview is still ready while Compose is closing its dropdown. Wait for the
        // actual saved-journey host and verify disposal before accepting any new frame.
        rule.waitUntil(timeoutMillis = 6_000) {
            rule.runOnUiThread { controls.current != null && host !== preview && preview.deck.count == 0 }
        }
        rule.runOnIdle { assertEquals(preview.deck.mounted, preview.deck.released) }
        ready(Engine.MAINLAND)
        val owner = rule.runOnIdle { host }
        rule.runOnIdle { controls.toggle(Scene.WALK_PREVIEW) }
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertSame(owner, host) }
    }

    @Test fun discoveryAndJournalRetireOldSelectionsAndResumeTheirOwnViewports() {
        open(StudyPage.DAY)
        ready(Engine.MAINLAND)
        val day = rule.runOnIdle { host }
        val texture = rule.runOnIdle { requireNotNull(day.deck.streetView) }
        val scenario = rule.activityRule.scenario
        fun awayAndBack(page: SampleController) {
            val at = rule.runOnIdle { page.position }
            val gaps = rule.runOnIdle { page.deck.drawsWithoutMap }
            scenario.moveToState(Lifecycle.State.CREATED)
            rule.runOnUiThread {
                assertTrue(page.deck.streetPaused)
                assertFalse(page.deck.performClick())
                assertFalse(page.status.ready)
                assertFalse(discovery.canSelectViewport)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            ready(Engine.MAINLAND)
            rule.runOnIdle {
                assertSame(page, host)
                assertSame(texture, host.deck.streetView)
                assertEquals(at, page.position)
                assertEquals(gaps, page.deck.drawsWithoutMap)
                assertTrue(page.deck.isEnabled)
            }
        }
        awayAndBack(day)
        val id = rule.runOnIdle {
            val id = (book.active as Page.Day).id
            book.discovery.showAt(SampleScene.stop.coordinate)
            book.back()
            id
        }
        rule.waitUntil(10_000) { rule.runOnUiThread { controls.current?.scene == Scene.DISCOVERY } }
        ready(Engine.MAINLAND)
        rule.waitUntil(10_000) { rule.runOnUiThread { discovery.canSelectViewport } }
        val page = rule.runOnIdle {
            assertSame(texture, host.deck.streetView)
            assertTrue(book.discovery.selectViewport(book.search::addSelections))
            host
        }
        val chosen = rule.runOnIdle { book.search.state.value.selectedPointIds.also { assertTrue(it.isNotEmpty()) } }
        val old = rule.runOnIdle { requireNotNull(discovery.viewportToken) }
        awayAndBack(page)
        rule.waitUntil(10_000) { rule.runOnUiThread { discovery.canSelectViewport } }
        val home = rule.runOnIdle {
            assertFalse(book.discovery.viewportCalculated(old, emptySet()))
            val at = host.position
            book.open(Page.Day(id))
            at
        }
        rule.waitUntil(10_000) { rule.runOnUiThread { controls.current?.scene == Scene.WALK_PREVIEW } }
        ready(Engine.MAINLAND)
        rule.runOnIdle {
            assertSame(texture, host.deck.streetView)
            assertEquals(0, page.deck.count)
            assertFalse(page.deck.performClick())
            assertFalse(discovery.canSelectViewport)
            assertEquals(chosen, book.search.state.value.selectedPointIds)
            book.back()
        }
        rule.waitUntil(10_000) { rule.runOnUiThread { controls.current?.scene == Scene.DISCOVERY } }
        ready(Engine.MAINLAND)
        rule.runOnIdle {
            assertSame(texture, host.deck.streetView)
            assertEquals(home, host.position)
            assertEquals(chosen, book.search.state.value.selectedPointIds)
            assertNull(book.app.baiduRouteConsent.agreed.value)
        }
    }

    @Test fun pageThemeReplacesOnlyTheOwnedSurfaceAndRestoresCamera() {
        open(StudyPage.PREVIEW)
        ready(Engine.MAINLAND)
        val first = rule.runOnIdle { host }
        val start = rule.runOnIdle { first.position }
        click("page-options")
        click("page-theme")
        rule.waitUntil(timeoutMillis = 6_000) {
            rule.runOnUiThread { controls.current != null && host !== first && first.deck.count == 0 }
        }
        ready(Engine.MAINLAND)
        rule.runOnIdle {
            assertTrue(first.deck.owner == null)
            assertEquals(first.deck.mounted, first.deck.released)
            assertTrue(kotlin.math.abs(start.center.latitude - host.position.center.latitude) < 1e-5)
            assertTrue(kotlin.math.abs(start.center.longitude - host.position.center.longitude) < 1e-5)
            assertEquals(1, host.deck.count)
        }
    }

    @Test fun dayOverlapRemainsOpenOnReturnToGlobal() {
        open(StudyPage.DAY)
        ready(Engine.MAINLAND)
        val owner = rule.runOnIdle { host }
        NativeTouch.jitteredTap(atStop())
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { book.active is Page.Overlap } }
        rule.runOnIdle {
            val overlap = book.active as Page.Overlap
            assertEquals(StudyData.points.slice(1..2).map { it.id }, overlap.scenes.map { it.id })
            controls.switch(false)
        }
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertSame(owner, host); assertTrue(book.active is Page.Overlap) }
    }

    @Test fun walkingOverviewAndGalleryRetainStepAndPhoto() {
        open(StudyPage.FOLLOW)
        ready(Engine.MAINLAND)
        click(TestTags.NAVIGATION_OVERVIEW)
        ready(Engine.MAINLAND)
        click(TestTags.NAVIGATION_RECENTER)
        ready(Engine.MAINLAND)
        repeat(2) { click("page-next") }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.runOnUiThread { host.position.center == SampleScene.stop.coordinate && host.status.ready }
        }
        NativeTouch.jitteredTap(atStop())
        click("scene_reference")
        rule.onNodeWithContentDescription("下一张").performClick()
        rule.onNodeWithContentDescription(ImageCopy.CLOSE_VIEWER).performClick()
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { host.deck.hasWindowFocus() } }
        click("page-master")
        ready(Engine.GLOBAL)
        rule.onNodeWithText("第 3 站 · 田子坊 · 北窗").assertIsDisplayed()
        rule.onNodeWithTag("page-step").assertTextContains("3 / 7", substring = true)
        rule.onNodeWithContentDescription("返回导航").performClick()
        click("page-master")
        ready(Engine.MAINLAND)
        rule.onNodeWithTag("page-step").assertTextContains("3 / 7", substring = true)
    }

    @Test fun homeLocateUsesRealStreetTilesAndKeepsThemAcrossWeakFixesAndJapanReturn() {
        open(StudyPage.DISCOVERY)
        val gapCount = rule.runOnIdle { host.deck.drawsWithoutMap }
        fun locate() {
            click(TestTags.MAP_LOCATE)
            rule.waitUntil(timeoutMillis = 15_000) {
                rule.runOnUiThread {
                    discovery.isLocationApproximate && discovery.locationAccuracyMeters == 2600.0 &&
                        discovery.cameraCommand == null && host.position.center == SampleScene.stop.coordinate
                }
            }
            ready(Engine.MAINLAND)
            rule.runOnIdle {
                assertTrue(host.onVerifiedStreet)
                assertEquals(gapCount, host.deck.drawsWithoutMap)
                assertNull(book.app.baiduRouteConsent.agreed.value)
            }
        }
        locate()
        val original = rule.runOnIdle { host.deck.owner to host.deck.mounted }
        val repeats = if (InstrumentationRegistry.getArguments().getString("locateRepeats") == "12") 12 else 3
        fun memory(index: Int) {
            if (repeats != 12 || index % 4 != 0) return
            val line = "LIVE stage=locate count=$index nativeKiB=${android.os.Debug.getNativeHeapAllocatedSize() / 1024}" +
                " pssKiB=${android.os.Debug.getPss()}"
            InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                putString("stream", "\n$line\n")
            })
        }
        memory(0)
        repeat(repeats) { index ->
            val at = rule.runOnIdle {
                val origin = IntArray(2).also(host.deck::getLocationOnScreen)
                Offset(origin[0] + host.deck.width * .42f, origin[1] + host.deck.height * .43f)
            }
            NativeTouch.drag(at, at + Offset(130f, 70f))
            rule.waitUntil(timeoutMillis = 8_000) {
                rule.runOnUiThread { host.position.center != SampleScene.stop.coordinate && host.status.ready }
            }
            locate()
            rule.runOnIdle {
                assertSame(original.first, host.deck.owner)
                assertEquals(original.second, host.deck.mounted)
            }
            memory(index + 1)
        }
        val issued = rule.runOnIdle { host.deck.nativeFrames.issued }
        click("go-下北泽")
        ready(Engine.GLOBAL)
        rule.runOnIdle { assertEquals(issued, host.deck.nativeFrames.issued) }
        locate()
    }

    @Test fun discoveryUsesTheWholeViewportAtOneScaleInBothDirections() {
        open(StudyPage.DISCOVERY)
        val page = rule.runOnIdle { host }
        val inland = requireNotNull(SampleScene.find("西安")).copy(zoom = 10f)
        val sichuan = requireNotNull(SampleScene.find("成都")).copy(zoom = inland.zoom)
        val city = inland.copy(center = GeoPoint(31.14, 121.43))
        val sea = city.copy(center = GeoPoint(31.6, 122.6))
        val initialGaps = rule.runOnIdle { page.deck.drawsWithoutMap }
        for (target in listOf(inland, sichuan, city, city.copy(zoom = 10.5f))) {
            rule.runOnIdle { host.place(target) }
            ready(Engine.MAINLAND)
            rule.runOnIdle {
                assertEquals(target, host.position)
                assertTrue(host.onVerifiedStreet)
            }
        }
        val issued = rule.runOnIdle { host.deck.nativeFrames.issued }
        rule.runOnIdle { host.place(sea) }
        ready(Engine.GLOBAL)
        rule.runOnIdle {
            assertEquals(sea, host.position)
            assertEquals(issued, host.deck.nativeFrames.issued)
            host.place(city)
        }
        ready(Engine.MAINLAND)
        rule.runOnIdle {
            assertSame(page, host)
            assertEquals(city, host.position)
            assertTrue(host.onVerifiedStreet)
            assertEquals("No intermediate empty deck", initialGaps, host.deck.drawsWithoutMap)
        }
    }

    @Test fun chengduProvinceAndStreetReturnWithoutTouchingTheMapOrRemovingTheOldFrame() {
        open(StudyPage.DISCOVERY)
        val inland = requireNotNull(SampleScene.find("成都"))
        val wide = inland.copy(zoom = 5f)
        rule.runOnIdle { host.place(wide) }
        ready(Engine.GLOBAL)
        val gaps = rule.runOnIdle { host.deck.drawsWithoutMap }
        for (level in listOf(7.5f, 9f, 12f, 15f, 10f, 8f)) {
            val target = inland.copy(zoom = level)
            rule.runOnIdle { host.place(target) }
            ready(Engine.MAINLAND)
            rule.runOnIdle {
                assertTrue(host.onVerifiedStreet)
                assertEquals(target, host.position)
                assertEquals(gaps, host.deck.drawsWithoutMap)
            }
        }
        val before = rule.runOnIdle { host.deck.nativeFrames.issued }
        rule.runOnIdle { host.place(wide) }
        ready(Engine.GLOBAL)
        rule.runOnIdle {
            assertEquals(before, host.deck.nativeFrames.issued)
            assertEquals(gaps, host.deck.drawsWithoutMap)
            assertNull(book.app.baiduRouteConsent.agreed.value)
        }
    }

    @Test fun closingSearchKeepsTheOldViewForADomesticCityAndThenJapan() {
        open(StudyPage.DISCOVERY)
        val page = rule.runOnIdle { host }
        val inland = requireNotNull(SampleScene.find("成都"))
        rule.runOnIdle { host.place(inland) }
        ready(Engine.MAINLAND)

        val surfaceSize = rule.runOnIdle { host.deck.width to host.deck.height }
        val gaps = rule.runOnIdle { host.deck.drawsWithoutMap }
        fun choose(name: String, engine: Engine) {
            rule.runOnIdle { book.discovery.openSearch() }
            rule.waitForIdle()
            rule.waitUntil(timeoutMillis = 10_000) {
                rule.runOnUiThread {
                    discovery.panel.current == DiscoveryPanel.Search && host.status.ready && !host.status.loading
                }
            }
            ready(Engine.MAINLAND)
            val issued = rule.runOnIdle {
                assertEquals(surfaceSize, host.deck.width to host.deck.height)
                assertEquals("Opening search must keep the map behind the tabs", gaps, host.deck.drawsWithoutMap)
                val before = host.deck.nativeFrames.issued
                val points = requireNotNull(discovery.data.snapshot).points
                val ids = if (name == "上海") StudyData.shanghai.mapTo(mutableSetOf()) { it.id }
                    else setOf(points.single { it.name == name }.id)
                book.discovery.openCity(DiscoveryCity(name, ids, 1))
                before
            }
            rule.waitUntil(timeoutMillis = 15_000) {
                rule.runOnUiThread {
                    discovery.panel.current == DiscoveryPanel.Overview && discovery.cameraCommand == null &&
                        host.status.engine == engine && host.status.ready && !host.status.loading
                }
            }
            ready(engine)
            rule.runOnIdle {
                assertSame(page, host)
                assertEquals(surfaceSize, host.deck.width to host.deck.height)
                assertEquals("Search must not uncover the map placeholder", gaps, host.deck.drawsWithoutMap)
                if (engine == Engine.GLOBAL) {
                    assertTrue(host.position.center.longitude in 138.0..139.0)
                    assertEquals(issued, host.deck.nativeFrames.issued)
                } else {
                    assertTrue(host.position.center.longitude in 121.0..122.0)
                    assertTrue(host.onVerifiedStreet)
                }
                assertNull(book.app.baiduRouteConsent.agreed.value)
            }
        }

        choose("上海", Engine.MAINLAND)
        choose("沼津", Engine.GLOBAL)
    }

    @Test fun discoveryHoldsSelectionAndRejectsPreviousViewportAfterJapanSearch() {
        open(StudyPage.DISCOVERY)
        click("go-田子坊")
        ready(Engine.MAINLAND)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.runOnUiThread { discovery.visibleIds.containsAll(StudyData.points.slice(1..2).map { it.id }) }
        }
        val ids = rule.runOnIdle {
            assertTrue(book.discovery.selectViewport(book.search::addSelections))
            book.discovery.setPinned(listOf(StudyData.work.subjectId), true)
            book.search.state.value.selectedPointIds
        }
        assertTrue(ids.isNotEmpty())
        rule.waitUntil(timeoutMillis = 8_000) { rule.runOnUiThread { discovery.canSelectViewport } }
        val prior = rule.runOnIdle { requireNotNull(discovery.viewportSnapshot) }
        val page = rule.runOnIdle { host }
        val before = rule.runOnIdle { host.deck.nativeFrames.issued }
        click("go-下北泽")
        rule.waitUntil(timeoutMillis = 12_000) {
            rule.runOnUiThread { discovery.cameraCommand == null && host.position.center == SampleScene.find("下北泽")?.center }
        }
        ready(Engine.GLOBAL)
        rule.runOnIdle {
            assertSame(page, host)
            assertFalse(book.discovery.viewportCalculated(prior.token, prior.visibleIds))
            assertEquals(ids, book.search.state.value.selectedPointIds)
            assertTrue(StudyData.work.subjectId in discovery.pinnedSubjectIds)
            assertEquals(before, host.deck.nativeFrames.issued)
        }
    }
}
