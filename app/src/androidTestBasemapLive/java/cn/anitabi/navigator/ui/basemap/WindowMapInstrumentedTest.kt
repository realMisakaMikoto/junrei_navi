package cn.anitabi.navigator.ui.basemap

import android.Manifest
import android.content.pm.PackageManager
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.map.LocalRouteMapHost
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.routeColors
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.lang.ref.WeakReference
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** A fixed window and real provider, with authored stops only. No routing or positioning. */
class WindowMapInstrumentedTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private enum class Screen { PLAN, PREVIEW, SAVED, SETTINGS, CHENGDU, TOKYO }
    private val page = mutableStateOf(Screen.PREVIEW)
    private val overlap = mutableStateOf(false)
    private lateinit var controls: PageControls
    private lateinit var window: MapWindow
    private var lineColor = 0
    private val host get() = requireNotNull(controls.current)
    private val shanghai = SampleScene.stop.coordinate
    private val chengdu = GeoPoint(30.66, 104.06)
    private val tokyo = GeoPoint(35.68, 139.69)

    @Before fun reviewedEmulator() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveMap") == "reviewed")
        check(android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
        val app = rule.activity.application as BasemapApplication
        check(app.packageName == "cn.anitabi.navigator.baidutest" && isLiveMap)
        check(app.container.baiduStreetConsent.agreed.value == true)
        check(app.container.baiduRouteConsent.agreed.value == null)
        check(app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_DENIED)
        check(!NavigationRuntime.state.value.isInHand)
    }

    private fun open(): SampleController {
        val sample = StudyData.plan()
        val path = List(61) { shanghai.copy(latitude = shanghai.latitude + it * .0001) }
        val stops = listOf(sample.orderedPoints.first().copy(coordinate = path.first()),
            sample.orderedPoints.last().copy(coordinate = path.last()))
        val leg = sample.legs.first().copy(from = path.first(), to = path.last(), geometry = path,
            destinationPointId = stops.last().id, provider = MapProvider.BAIDU)
        val preview = RouteMapContent(stops, listOf(leg))
        val draft = RouteMapContent(stops, numbered = false)
        controls = PageControls(StudyMap).apply { switch(true); agree(true) }
        rule.setContent {
            AnitabiTheme {
                lineColor = routeColors().way
                val saved = rememberSaveableStateHolder()
                CompositionLocalProvider(LocalPageControls provides controls, LocalRouteMapHost provides RoutePages) {
                    SharedMapWindow {
                        window = requireNotNull(LocalMapWindow.current)
                        val screen = page.value
                        key(screen) {
                            saved.SaveableStateProvider(screen.name) {
                                when (screen) {
                                    Screen.SETTINGS -> Unit
                                    Screen.SAVED -> StudySavedTrip(sample, {}, {})
                                    else -> {
                                        val content = when (screen) {
                                            Screen.PREVIEW -> preview
                                            Screen.PLAN -> draft
                                            else -> RouteMapContent(listOf(stops.first().copy(
                                                coordinate = if (screen == Screen.CHENGDU) chengdu else tokyo)))
                                        }
                                        RouteMap(content, Modifier.fillMaxSize(), PaddingValues(bottom = 140.dp))
                                    }
                                }
                            }
                        }
                        if (overlap.value) {
                            // The incoming destination is resumed while the outgoing page is
                            // still composed. Its bottom sheet has a different inset.
                            RouteMap(draft, Modifier.fillMaxSize(), PaddingValues(bottom = 160.dp))
                        }
                    }
                }
            }
        }
        return ready()
    }

    private fun ready(old: SampleController? = null, engine: Engine = Engine.MAINLAND): SampleController {
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.runOnUiThread {
                controls.current?.let { current ->
                    current !== old && current.status.engine == engine && current.status.ready &&
                        !current.status.loading && current.deck.isEnabled &&
                        (engine == Engine.GLOBAL || current.onVerifiedStreet) &&
                        (overlap.value || page.value != Screen.PREVIEW || current.deck.displayedRouteLines?.count == 1)
                } == true
            }
        }
        return rule.runOnIdle {
            assertEquals(1, window.childCount)
            assertEquals(1, host.deck.count)
            assertTrue(host.deck.isEnabled)
            assertTrue(window.getChildAt(0).isEnabled)
            assertEquals(1f, window.getChildAt(0).alpha)
            assertNull(window.parked)
            if (engine == Engine.MAINLAND) {
                assertSame(window, host.deck.streetView?.parent)
                assertTrue(host.deck.nativeFrames.lastAlignment?.acceptable == true)
                assertFalse(host.status.approval.isNullOrBlank())
                assertEquals(Scene.WALK_PREVIEW, host.scene)
            }
            host
        }
    }

    private fun switch(to: Screen, engine: Engine = Engine.MAINLAND): SampleController {
        val previous = rule.runOnUiThread { controls.current.also { page.value = to } }
        val next = ready(previous, engine)
        rule.runOnIdle {
            previous?.let {
                assertEquals(0, it.deck.count)
                assertEquals(it.deck.mounted, it.deck.released)
                assertNull(it.deck.gestures)
                assertFalse(it.deck.performClick())
                val current = next.deck.owner
                it.close()
                it.resume()
                it.place(DiscoveryCameraPosition(tokyo, 14f))
                assertSame(current, next.deck.owner)
                assertEquals(0, it.deck.count)
            }
        }
        return next
    }

    private fun park() {
        rule.runOnUiThread { page.value = Screen.SETTINGS }
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { controls.current == null } }
        rule.runOnUiThread {
            val street = requireNotNull(window.parked).surface
            assertEquals(1, window.childCount)
            assertTrue(street.paused)
            assertEquals(0, street.routeLines?.count)
            assertFalse(street.view.isEnabled)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, street.view.importantForAccessibility)
        }
    }

    private fun drag(): DiscoveryCameraPosition {
        val before = rule.runOnIdle { host.position }
        val commands = rule.runOnIdle { host.deck.nativeFrames.issued }
        val swipe = rule.runOnIdle {
            val deck = host.deck
            check(deck.hasWindowFocus() && deck.isEnabled)
            val origin = IntArray(2).also(deck::getLocationOnScreen)
            val x = origin[0] + deck.width / 2
            val y = origin[1] + deck.height * 28 / 100
            "input touchscreen swipe $x $y ${x + 100} $y 450"
        }
        // sendPointerSync can wait out a task animation after the test has already
        // stamped ACTION_DOWN. Let Android timestamp the drag when it actually begins.
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(swipe)
        ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { check(it.readText().isBlank()) }
        rule.waitUntil(8_000) { rule.runOnUiThread { !host.inGesture && host.position != before && host.status.ready } }
        return rule.runOnIdle {
            assertTrue(host.deck.nativeFrames.issued > commands)
            host.position
        }
    }

    private fun report(value: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
            putString("stream", "\nWINDOW $value\n")
        })
    }

    @Test fun pausedPreviewKeepsDrawnLineAndGestureButMemoryPressureDropsIt() {
        val preview = open()
        val scenario = rule.activityRule.scenario
        val texture = rule.runOnIdle { preview.deck.streetView }
        val moved = drag()
        val writes = rule.runOnIdle { preview.deck.nativeFrames.issued }
        repeat(5) { rule.runOnIdle { preview.place(preview.position) } }
        rule.runOnIdle { assertEquals(writes, preview.deck.nativeFrames.issued) }
        val gaps = rule.runOnIdle { preview.deck.drawsWithoutMap }
        repeat(3) { index ->
            scenario.moveToState(Lifecycle.State.CREATED)
            val issued = rule.runOnUiThread {
                assertFalse(preview.deck.isEnabled)
                assertTrue(preview.deck.streetPaused)
                assertFalse(preview.onVerifiedStreet)
                preview.deck.nativeFrames.issued
            }
            SystemClock.sleep(250)
            assertEquals(issued, rule.runOnUiThread { preview.deck.nativeFrames.issued })
            val start = SystemClock.elapsedRealtime()
            scenario.moveToState(Lifecycle.State.RESUMED)
            val probe = rule.runOnUiThread {
                RouteStripProbe(rule.activity.window, preview.deck, lineColor).apply { start() }
            }
            try {
                rule.waitUntil(8_000) { rule.runOnUiThread { probe.hits > 0 && probe.firstEnabledAt > 0L } }
                assertSame(preview, ready())
                rule.runOnIdle {
                    val drawn = probe.firstLineAt - start
                    val interactive = probe.firstEnabledAt - start
                    assertEquals(moved, preview.position)
                    assertSame(texture, preview.deck.streetView)
                    assertEquals(gaps, preview.deck.drawsWithoutMap)
                    assertEquals(1, preview.deck.displayedRouteLines?.creations)
                    report("preview=$index firstLineMs=$drawn enabledMs=$interactive hits=${probe.hits}" +
                        " missing=${probe.misses} solid=${probe.solidStrips} black=${probe.blackStrips} gaps=0" +
                        " noSurface=${probe.noSurface} samePose=${preview.deck.nativeFrames.resumedInPlace}" +
                        " writes=${preview.deck.nativeFrames.issued - writes}")
                    assertEquals(0, probe.errors)
                    assertEquals(0, probe.blackStrips)
                }
            } finally {
                rule.runOnUiThread { probe.stop() }
                rule.waitUntil(2_000) { rule.runOnUiThread { !probe.pending } }
            }
        }
        val last = drag()
        scenario.moveToState(Lifecycle.State.CREATED)
        rule.runOnUiThread {
            window.trim()
            assertEquals(0, window.childCount)
            assertFalse(preview.deck.streetPaused)
        }
        scenario.moveToState(Lifecycle.State.RESUMED)
        assertSame(preview, ready())
        rule.runOnIdle {
            assertNotSame(texture, preview.deck.streetView)
            assertEquals(last, preview.position)
        }
    }

    @Test fun settingsReturnRechecksAnUnchangedPoseOnAFreshLease() {
        val initial = open()
        val texture = rule.runOnIdle { requireNotNull(initial.deck.streetView) }
        val preview = drag()
        val count = if (InstrumentationRegistry.getArguments().getString("windowCycles") == "30") 30 else 3
        val before = Debug.getNativeHeapAllocatedSize()
        var writes = 0
        repeat(count) {
            val previous = rule.runOnIdle { host.deck.owner }
            park()
            val back = switch(Screen.PREVIEW)
            rule.runOnIdle {
                assertSame(texture, back.deck.streetView)
                assertNotSame(previous, back.deck.owner)
                assertEquals(preview, back.position)
                assertEquals(back.currentCamera, back.deck.streetCamera)
                val frames = back.deck.nativeFrames
                assertTrue(frames.drawn > 0 && frames.matched > 0)
                assertEquals(1, frames.resumedInPlace)
                writes += frames.issued
            }
        }
        val growth = (Debug.getNativeHeapAllocatedSize() - before) / 1024
        report("settings=$count writes=$writes nativeDeltaKiB=$growth")
        drag()
    }

    @Test fun oneTextureAcrossSettingsDraftPreviewAndSavedTrip() {
        val initial = open()
        val texture = rule.runOnIdle { requireNotNull(initial.deck.streetView) }
        val preview = drag()
        park()
        val first = switch(Screen.PREVIEW)
        rule.runOnIdle {
            assertSame(texture, first.deck.streetView)
            assertEquals(preview, first.position)
        }
        val count = when (InstrumentationRegistry.getArguments().getString("windowCycles")) {
            "90" -> 90
            "30" -> 30
            else -> 3
        }
        val oldPages = mutableListOf<WeakReference<SampleController>>()
        fun memory(stage: String) {
            val vm = Runtime.getRuntime()
            report("$stage nativeKiB=${Debug.getNativeHeapAllocatedSize() / 1024} pssKiB=${Debug.getPss()}" +
                " javaKiB=${(vm.totalMemory() - vm.freeMemory()) / 1024}" +
                " oldPages=${oldPages.count { it.get() != null }}/${oldPages.size}")
        }
        repeat(count) { i ->
            val plain = switch(if (i % 2 == 0) Screen.PLAN else Screen.SAVED)
            rule.runOnIdle {
                assertSame(texture, plain.deck.streetView)
                assertEquals(0, plain.deck.displayedRouteLines?.count)
                assertNotEquals(preview.center, plain.position.center)
            }
            val back = switch(Screen.PREVIEW)
            oldPages += WeakReference(plain)
            rule.runOnIdle {
                assertSame(texture, back.deck.streetView)
                assertEquals(preview, back.position)
                assertEquals(1, back.deck.displayedRouteLines?.count)
            }
            if (i == 0 || (i + 1) % 5 == 0 || i == count - 1) memory("cycles=${i + 1}")
            if ((i + 1) % 15 == 0) {
                // Test process only. Compare transient allocations with the live set
                // and verify old page references can disappear while the map stays.
                Runtime.getRuntime().gc()
                System.runFinalization()
                rule.waitForIdle()
                memory("afterGc=${i + 1}")
            }
        }
        park()
        rule.runOnIdle { window.trim(); assertNull(window.parked); assertEquals(0, window.childCount) }
        if (count >= 30) memory("released=true")
    }

    @Test fun crossCityAndGlobalTargetsNeverKeepAnotherPagesLine() {
        open()
        val moved = drag()
        val city = switch(Screen.CHENGDU)
        rule.runOnIdle {
            assertEquals(chengdu.latitude, city.position.center.latitude, .0001)
            assertEquals(chengdu.longitude, city.position.center.longitude, .0001)
            assertEquals(0, city.deck.displayedRouteLines?.count)
        }
        val back = switch(Screen.PREVIEW)
        assertEquals(moved, rule.runOnIdle { back.position })
        val foreign = switch(Screen.TOKYO, Engine.GLOBAL)
        rule.runOnIdle {
            assertEquals(0, foreign.deck.streetMounts)
            assertEquals(0, foreign.deck.nativeFrames.issued)
            assertNull(foreign.deck.displayedRouteLines)
            assertEquals(tokyo.longitude, foreign.position.center.longitude, .0001)
        }
        val returned = switch(Screen.PREVIEW)
        assertEquals(moved, rule.runOnIdle { returned.position })
        assertFalse(NavigationRuntime.state.value.isInHand)
    }

    @Test fun delayedPauseAndDisposeCannotRetireTheIncomingOwner() {
        val outgoing = open()
        val texture = rule.runOnIdle { requireNotNull(outgoing.deck.streetView) }
        val retired = rule.runOnIdle {
            Frame(requireNotNull(outgoing.deck.owner), requireNotNull(outgoing.currentCamera).version, 1, 0, 1)
        }
        rule.runOnUiThread { overlap.value = true }
        val incoming = ready(outgoing)
        rule.runOnIdle {
            assertNull(outgoing.deck.owner)
            assertFalse(outgoing.deck.isEnabled)
            assertFalse(outgoing.deck.performClick())
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, outgoing.deck.importantForAccessibility)
            assertSame(texture, incoming.deck.streetView)
            assertNotSame(retired.view, incoming.deck.owner)
            assertEquals(0, incoming.deck.displayedRouteLines?.count)
            val center = incoming.position
            val commands = incoming.deck.nativeFrames.issued
            outgoing.visible(false)
            outgoing.failed(retired, Reason.TILES)
            incoming.failed(retired, Reason.TILES)
            incoming.rendered(retired, RenderProof(true, true, true, true, true, outgoing.lastAlignment))
            assertEquals(center, incoming.position)
            assertEquals(commands, incoming.deck.nativeFrames.issued)
            page.value = Screen.SETTINGS
        }
        rule.waitUntil(5_000) { rule.runOnUiThread { outgoing.deck.gestures == null } }
        assertSame(incoming, ready())
        assertSame(texture, rule.runOnIdle { incoming.deck.streetView })
        drag()
    }
}
