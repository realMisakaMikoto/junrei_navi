package cn.anitabi.navigator.ui.basemap

import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.data.network.baidu.BaiduPurposeConsent
import cn.anitabi.navigator.ui.design.SECOND_TAP_MILLIS
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.map.ATTRIBUTION_TAG
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlin.math.abs
import kotlin.math.ceil
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Explicitly targeted offline tests only. They never change the device's saved privacy decisions. */
class BasemapHandoffInstrumentedTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var page: SampleController
    private val test = InstrumentationRegistry.getInstrumentation()
    private lateinit var window: Window
    private val restore = StateRestorationTester(rule)

    private fun open(consent: Boolean? = true): BaiduPurposeConsent {
        val context = test.targetContext
        check(context.packageName == "cn.anitabi.navigator.baidutest")
        for (permission in listOf("INTERNET", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION")) {
            check(context.packageManager.checkPermission("android.permission.$permission", context.packageName) ==
                PackageManager.PERMISSION_DENIED)
        }
        val choice = BaiduPurposeConsent(consent, { true }, {})
        restore.setContent {
            val activity = requireNotNull(LocalActivity.current)
            SideEffect { window = activity.window }
            AnitabiTheme { BasemapSample(choice) { page = it } }
        }
        waitFor(Engine.GLOBAL)
        control("enabled")
        return choice
    }

    private fun control(tag: String) {
        rule.onNodeWithTag("sample-$tag").performScrollTo().performClick()
    }

    private fun answer(tag: String) {
        val button = rule.onNodeWithTag("sample-$tag")
        rule.waitUntil(timeoutMillis = 5_000) { runCatching { button.fetchSemanticsNode() }.isSuccess }
        rule.mainClock.advanceTimeBy(SECOND_TAP_MILLIS + 100)
        button.performClick()
    }

    private fun waitFor(engine: Engine) {
        rule.waitUntil(timeoutMillis = 12_000) {
            rule.runOnUiThread { page.status.let { it.engine == engine && it.ready && !it.loading } }
        }
        rule.runOnIdle {
            assertEquals(1, page.deck.count)
            assertEquals(1, page.deck.mounted - page.deck.released)
            assertTrue(page.lastAlignment?.acceptable == true)
        }
    }

    @Test fun deferredConfirmationHitsOnlyAfterLiftAndCancellationDropsThePendingTap() {
        val events = mutableListOf<String>()
        val handler = Handler(Looper.getMainLooper())
        val detector = rule.runOnUiThread {
            LabGestures(View(test.targetContext), begin = { events += "press" },
                change = { _, _, _, _ -> events += "move" }, end = { events += "lift" },
                tap = { events += "hit" }, hold = { events += "hold" })
        }
        fun send(start: Long, action: Int) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 32f, 40f, 0)
            try { detector.touch(event) } finally { event.recycle() }
        }
        // Queue the UP after Android's TAP message and before LONG_PRESS. The latter
        // uses the device's long-press setting, which the test never modifies.
        val timeout = ViewConfiguration.getDoubleTapTimeout().toLong()
        val up = (timeout + ViewConfiguration.getLongPressTimeout()) / 2
        assumeTrue(up > timeout)
        val finished = java.util.concurrent.CountDownLatch(1)
        rule.runOnUiThread {
            val start = SystemClock.uptimeMillis()
            send(start, MotionEvent.ACTION_DOWN)
            handler.postDelayed({
                send(start, MotionEvent.ACTION_UP)
                finished.countDown()
            }, up)
        }
        assertTrue(finished.await(5, java.util.concurrent.TimeUnit.SECONDS))
        rule.runOnUiThread {
            assertEquals(listOf("press", "lift", "hit"), events)
            val start = SystemClock.uptimeMillis()
            send(start, MotionEvent.ACTION_DOWN)
            send(start, MotionEvent.ACTION_UP)
            detector.cancel()
        }
        SystemClock.sleep(timeout + 80)
        rule.runOnUiThread { assertEquals(listOf("press", "lift", "hit", "press", "lift"), events) }
    }

    @Test fun attributionIsAboveBothSheetSizesAndReceivesARealTap() {
        open()
        repeat(2) {
            waitFor(Engine.GLOBAL)
            val target = rule.runOnIdle {
                val source = requireNotNull(page.deck.findViewWithTag<View>(ATTRIBUTION_TAG))
                val logo = requireNotNull(page.deck.findViewWithTag<View>("logoView"))
                val area = android.graphics.Rect()
                val mark = android.graphics.Rect()
                assertTrue(source.isShown && source.getGlobalVisibleRect(area))
                assertTrue(logo.isShown && logo.getGlobalVisibleRect(mark))
                assertFalse(android.graphics.Rect.intersects(area, mark))
                // Visible rect is local to the window. Input events use the physical screen.
                val corner = IntArray(2).also(source::getLocationOnScreen)
                area.apply { offsetTo(corner[0], corner[1]) }
            }
            val sheet = rule.onNodeWithTag("sample-sheet").fetchSemanticsNode().boundsInWindow
            val windowY = rule.runOnIdle { IntArray(2).also(window.decorView::getLocationOnScreen)[1] }
            assertTrue(target.bottom <= windowY + sheet.top + 1f)
            rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { window.decorView.hasWindowFocus() } }
            NativeTouch.jitteredTap(Offset(target.exactCenterX(), target.exactCenterY()))
            answer("source-close")
            control("resize")
        }
    }

    @Test fun realTextureAndSyntheticStreetKeepTheNewBlockTheShotAndTheDraft() {
        open()
        rule.onNodeWithTag("sample-query").performScrollTo().performTextReplacement("沼津")
        control("田子坊")
        waitFor(Engine.MAINLAND)
        val first = rule.runOnIdle { page.position.center }
        val start = rule.runOnIdle {
            val xy = IntArray(2)
            page.deck.getLocationOnScreen(xy)
            val point = requireNotNull(page.deck.projected(SampleScene.stop.coordinate))
            Offset(xy[0] + point.x, xy[1] + point.y)
        }
        control("select")
        rule.onNodeWithTag("sample-shot").assertTextContains("步行样例", substring = true)
        NativeTouch.jitteredTap(start)
        rule.waitUntil(timeoutMillis = 3_000) {
            runCatching { rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true) }.isSuccess
        }
        val distance = rule.runOnIdle { page.deck.width * .54f }
        repeat(5) {
            NativeTouch.drag(start + Offset(distance / 2, 0f), start - Offset(distance / 2, 0f))
            waitFor(Engine.MAINLAND)
        }
        val last = rule.runOnIdle { page.position.center }
        assertTrue(abs(last.longitude - first.longitude) > .002)
        rule.runOnUiThread { page.zoom(-6f) }
        waitFor(Engine.GLOBAL)
        rule.runOnIdle {
            assertEquals(last.latitude, page.position.center.latitude, 1e-8)
            assertEquals(last.longitude, page.position.center.longitude, 1e-8)
        }
        control("resize")
        restore.emulateSavedInstanceStateRestore()
        waitFor(Engine.GLOBAL)
        rule.runOnIdle { assertEquals(last.longitude, page.position.center.longitude, 1e-8) }
        rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true)
        rule.onNodeWithTag("sample-query").assertTextContains("沼津")
        control("go")
        waitFor(Engine.GLOBAL)
        rule.runOnIdle { assertEquals(SampleScene.find("沼津"), page.position) }
    }

    @Test fun rejectionRevocationAndDirectForeignSearchKeepOnePage() {
        val consent = open(null)
        control("田子坊")
        answer("deny")
        waitFor(Engine.GLOBAL)
        assertEquals(false, consent.agreed.value)
        control("田子坊")
        waitFor(Engine.GLOBAL)
        rule.onNodeWithTag("sample-privacy").performClick()
        answer("agree")
        waitFor(Engine.MAINLAND)
        control("下北泽")
        waitFor(Engine.GLOBAL)
        rule.runOnIdle { assertEquals(SampleScene.find("下北泽"), page.position) }
        control("田子坊")
        waitFor(Engine.MAINLAND)
        rule.onNodeWithTag("sample-privacy").performClick()
        answer("deny")
        waitFor(Engine.GLOBAL)
        assertEquals(false, consent.agreed.value)
    }

    @Test fun weakNetworkRetainsTheOldMapAndCancelsASecondCandidate() {
        open()
        control("slow")
        control("田子坊")
        rule.waitUntil(timeoutMillis = 7_000) { rule.runOnUiThread { page.status.reason == Reason.TIMEOUT } }
        waitFor(Engine.GLOBAL)
        control("retry")
        rule.waitUntil(timeoutMillis = 3_000) { rule.runOnUiThread { page.status.loading } }
        control("沼津")
        waitFor(Engine.GLOBAL)
        control("slow")
        control("田子坊")
        waitFor(Engine.MAINLAND)
        control("enabled")
        waitFor(Engine.GLOBAL)
    }

    @Test fun optionalFiftyRoundTripsReportOnlyAggregates() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("basemapCycles") == "50")
        open()
        val firstGlobal = rule.runOnIdle { page.status.elapsed }
        control("田子坊")
        waitFor(Engine.MAINLAND)
        val firstStreet = rule.runOnIdle { page.status.elapsed }
        val timings = Engine.entries.associateWith { mutableListOf<Long>() }
        val errors = Engine.entries.associateWith { mutableListOf<Alignment>() }
        val initialEmpty = rule.runOnIdle { page.deck.drawsWithoutMap }
        val samples = mutableListOf<Heaps>()
        val frames = mutableListOf<Long>()
        var droppedReports = 0
        val observer = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
            droppedReports += dropped
            val duration = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            if (duration > 0) frames += duration
        }
        rule.runOnIdle { window.addOnFrameMetricsAvailableListener(observer, Handler(Looper.getMainLooper())) }
        try {
            repeat(50) {
                for (engine in listOf(Engine.GLOBAL, Engine.MAINLAND)) {
                    rule.runOnUiThread { page.zoom(if (engine == Engine.GLOBAL) -6f else 6f) }
                    waitFor(engine)
                    rule.runOnIdle {
                        timings.getValue(engine).add(requireNotNull(page.status.elapsed))
                        errors.getValue(engine).add(requireNotNull(page.lastAlignment))
                    }
                    samples += Heaps()
                }
            }
        } finally {
            rule.runOnUiThread { window.removeOnFrameMetricsAvailableListener(observer) }
        }
        fun <T : Comparable<T>> p95(values: List<T>) = values.sorted()[ceil(values.size * .95).toInt() - 1]
        fun report(summary: String) = test.sendStatus(2, Bundle().apply {
            putString("stream", "\nBASEMAP_SYNTHETIC $summary\n")
        })
        report("firstMountMs global=$firstGlobal street=$firstStreet")
        for ((engine, values) in timings) {
            val checks = errors.getValue(engine)
            report("$engine n=${values.size} p95Ms=${p95(values)} maxMs=${values.max()} " +
                "anchorDp95=${p95(checks.map { it.anchorDp })} controlDp95=${p95(checks.map { it.maxControlDp })} " +
                "scaleError95=${p95(checks.map { it.scaleError })}")
        }
        // Window duration is not texture FPS. Report a fixed 60 Hz reference and lost measurements separately.
        val windowTimes = rule.runOnIdle { frames.toList() }
        if (windowTimes.isNotEmpty()) report("window n=${windowTimes.size} droppedReports=$droppedReports " +
            "p95Ms=${p95(windowTimes) / 1e6} over16ms=${windowTimes.count { it > 16_666_667 }}")
        fun heap(name: String, measure: (Heaps) -> Long) {
            val values = samples.map(measure)
            report("$name KiB n=${values.size} first=${values.first()} peak=${values.max()} " +
                "last20Mean=${values.takeLast(20).average().toLong()} final=${values.last()}")
        }
        heap("pss", Heaps::pss)
        heap("java", Heaps::java)
        heap("native", Heaps::native)
        rule.runOnIdle {
            val missing = page.deck.drawsWithoutMap - initialEmpty
            report("drawsWithoutMap=$missing")
            page.close()
            assertEquals(0, missing)
            assertEquals(0, page.deck.count)
            assertEquals(page.deck.mounted, page.deck.released)
            report("closed created=${page.deck.mounted} released=${page.deck.released}")
        }
    }

    private class Heaps {
        val pss = Debug.getPss()
        val java = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1024 }
        val native = Debug.getNativeHeapAllocatedSize() / 1024
    }
}
