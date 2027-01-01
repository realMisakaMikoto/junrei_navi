package cn.anitabi.navigator.ui.basemap

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.ui.design.SECOND_TAP_MILLIS
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import com.baidu.mapapi.map.TextureMapView
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Deliberately outside androidTest and androidTestBasemap. Requires a separate device command,
 * the reviewed private build and explicit user permission. Never collects screenshots or raw logs. */
class LiveSwitchInstrumentedTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var page: SampleController
    private lateinit var windowForTest: android.view.Window
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val app get() = instrumentation.targetContext.applicationContext as BasemapApplication

    @Before fun privateDeviceOnly() {
        assumeTrue(args.getString("liveMap") == "reviewed")
        check(BuildConfig.BUILD_TYPE == "basemapLive" && BuildConfig.TRIAL_SCOPE &&
            BuildConfig.TRIAL_COST_BOUNDED && BuildConfig.BAIDU_API_KEY_CONFIGURED)
        check(app.packageName == "cn.anitabi.navigator.baidutest")
        check(app.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED)
        for (p in listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            check(app.checkSelfPermission(p) == PackageManager.PERMISSION_DENIED)
        }
        check(app.container.baiduStreetConsent.agreed.value != false) { "Street purpose previously refused" }
    }

    private fun open() {
        rule.setContent {
            val activity = requireNotNull(LocalActivity.current)
            DisposableEffect(activity) {
                windowForTest = activity.window
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            AnitabiTheme { BasemapSample { page = it } }
        }
        waitFor(Engine.GLOBAL, "initial")
        val initialGaps = rule.runOnIdle { page.deck.drawsWithoutMap }
        control("enabled")
        control("田子坊")
        if (app.container.baiduStreetConsent.agreed.value == null) {
            check(args.getString("mapPurpose") == "agreed") { "Requires the device owner's explicit map consent" }
            val button = rule.onNodeWithTag("sample-agree")
            rule.waitUntil(timeoutMillis = 15_000) { runCatching { button.fetchSemanticsNode() }.isSuccess }
            assertEquals(0, rule.runOnUiThread { page.deck.streetMounts })
            rule.mainClock.advanceTimeBy(SECOND_TAP_MILLIS + 150)
            button.performClick()
        }
        waitFor(Engine.MAINLAND, "first")
        rule.runOnIdle { assertEquals(initialGaps, page.deck.drawsWithoutMap) }
    }

    private fun control(tag: String) {
        rule.onNodeWithTag("sample-$tag").performScrollTo().performClick()
    }

    private fun evidence(stage: String): String = rule.runOnUiThread {
        if (!::page.isInitialized) return@runOnUiThread "LIVE stage=$stage no_host"
        val d = page.deck
        val f = d.nativeFrames
        val s = page.status
        val a = f.lastAlignment
        "LIVE stage=$stage engine=${s.engine} reason=${s.reason} ready=${s.ready} gen=${s.generation}" +
            " auth=${s.auth} ms=${s.elapsed} mounts=${d.streetMounts} views=${d.mounted}/${d.released} gaps=${d.drawsWithoutMap}" +
            " loaded=${f.loaded} commands=${f.issued} render=${f.rendered} valid=${f.valid} match=${f.matched}" +
            " tile=${f.tile} first=${f.firstFrame} draw=${f.drawn} invalid=${f.invalid} code=${f.dataError} mismatch=${f.mismatch}" +
            " corrections=${f.corrected} closed=${f.released} copyright=${!s.copyright.isNullOrBlank()}" +
            " anchorDp=${a?.anchorDp} controlDp=${a?.maxControlDp} scale=${a?.scaleError} correction=${a?.zoomCorrection}" +
            " layout=${page.currentCamera?.version?.layout} touched=${page.inGesture}" +
            " loadedMs=${f.loadMs} tileMs=${f.tileMs} renderMs=${f.renderMs}"
    }

    private fun message(stage: String) {
        val line = evidence(stage)
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\n$line\n") })
    }

    private fun waitFor(engine: Engine, stage: String, report: Boolean = true) {
        try {
            rule.waitUntil(timeoutMillis = 14_000) {
                rule.runOnUiThread { ::page.isInitialized && page.status.let { it.engine == engine && it.ready && !it.loading } }
            }
            rule.runOnIdle {
                assertEquals(1, page.deck.count)
                assertEquals(1, page.deck.mounted - page.deck.released)
                assertTrue(page.lastAlignment?.acceptable == true)
                val native = (0 until page.deck.childCount).count { page.deck.getChildAt(it) is TextureMapView }
                assertEquals(if (engine == Engine.MAINLAND) 1 else 0, native)
                assertEquals(engine == Engine.MAINLAND, page.deck.nativeStreet)
                if (engine == Engine.MAINLAND) {
                    assertEquals(0, page.deck.authCode)
                    assertTrue(page.deck.nativeFrames.matched > 0)
                }
            }
            if (report) message(stage)
        } catch (error: Throwable) {
            message("failed-$stage")
            throw error
        }
    }

    @Test fun nativeStreetAndGlobalRoundTrip() {
        open()
        val home = rule.runOnIdle { page.position.center }
        control("select")
        waitFor(Engine.MAINLAND, "unselected")
        rule.waitUntil(timeoutMillis = 5_000) { rule.runOnUiThread { page.deck.hasWindowFocus() } }
        val start = rule.runOnIdle {
            val xy = IntArray(2).also(page.deck::getLocationOnScreen)
            val point = requireNotNull(page.deck.projected(SampleScene.stop.coordinate))
            check(requireNotNull(page.currentCamera).layout.content.contains(point))
            Offset(xy[0] + point.x, xy[1] + point.y)
        }
        NativeTouch.jitteredTap(start)
        rule.waitUntil(timeoutMillis = 3_000) {
            runCatching { rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true) }.isSuccess
        }
        val distance = rule.runOnIdle { page.deck.width * .28f }
        repeat(5) {
            NativeTouch.drag(start + Offset(distance, 0f), start - Offset(distance, 0f))
            waitFor(Engine.MAINLAND, "drag-$it")
        }
        val last = rule.runOnIdle { page.position.center }
        assertTrue(abs(last.longitude - home.longitude) > .002)
        rule.runOnUiThread { page.zoom(-8.5f) }
        waitFor(Engine.GLOBAL, "back")
        rule.runOnIdle {
            assertTrue(abs(last.latitude - page.position.center.latitude) < 1e-8)
            assertTrue(abs(last.longitude - page.position.center.longitude) < 1e-8)
        }
        rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true)
        control("田子坊")
        waitFor(Engine.MAINLAND, "second")
        val before = rule.runOnIdle { page.deck.nativeFrames.issued }
        control("下北泽")
        waitFor(Engine.GLOBAL, "direct")
        rule.runOnIdle {
            assertEquals(before, page.deck.nativeFrames.issued)
            assertTrue(page.position == SampleScene.find("下北泽"))
        }
    }

    @Test fun measuredRoundTrips() {
        val count = args.getString("cycles")?.toIntOrNull()
        assumeTrue(count == 50 || count == 5)
        open()
        val start = rule.runOnIdle { page.position.center }
        val firstPoint = rule.runOnIdle { requireNotNull(page.deck.projected(start)) }
        val window = rule.runOnIdle { windowForTest }
        val elapsed = Engine.entries.associateWith { mutableListOf<Long>() }
        val loadTimes = mutableListOf<Long>()
        val tileTimes = mutableListOf<Long>()
        val renderTimes = mutableListOf<Long>()
        val uid = android.os.Process.myUid()
        val rxStart = android.net.TrafficStats.getUidRxBytes(uid)
        val txStart = android.net.TrafficStats.getUidTxBytes(uid)
        val alignment = Engine.entries.associateWith { mutableListOf<Alignment>() }
        val memory = mutableListOf<LongArray>()
        val frames = mutableListOf<Long>()
        var dropped = 0
        val observer = android.view.Window.OnFrameMetricsAvailableListener { _, frame, lost ->
            dropped += lost
            val duration = frame.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
            if (duration > 0L) frames += duration
        }
        val empty = rule.runOnIdle {
            window.addOnFrameMetricsAvailableListener(observer, android.os.Handler(android.os.Looper.getMainLooper()))
            page.deck.drawsWithoutMap
        }
        fun aggregate(line: String) = instrumentation.sendStatus(2, Bundle().apply {
            putString("stream", "\nLIVE stage=stats $line\n")
        })
        fun <T : Comparable<T>> p95(values: List<T>) = values.sorted()[kotlin.math.ceil(values.size * .95).toInt()-1]
        try {
            repeat(requireNotNull(count)) { iteration ->
                for (target in listOf(Engine.GLOBAL, Engine.MAINLAND)) {
                    rule.runOnUiThread { page.zoom(if (target == Engine.GLOBAL) -8.5f else 8.5f) }
                    waitFor(target, "cycle-$iteration", report = false)
                    rule.runOnIdle {
                        elapsed.getValue(target) += requireNotNull(page.status.elapsed)
                        alignment.getValue(target) += requireNotNull(page.lastAlignment)
                        if (target == Engine.MAINLAND) {
                            val facts = page.deck.nativeFrames
                            loadTimes += facts.loadMs
                            tileTimes += facts.tileMs
                            renderTimes += facts.renderMs
                        }
                        assertTrue(abs(page.position.center.latitude - start.latitude) < 1e-8)
                        assertTrue(abs(page.position.center.longitude - start.longitude) < 1e-8)
                        if (iteration == 19 && target == Engine.MAINLAND) {
                            val now = requireNotNull(page.deck.projected(start))
                            val drift = firstPoint.distance(now) / page.deck.resources.displayMetrics.density
                            aggregate("after20Dp=$drift")
                            assertTrue(drift <= 12f)
                        }
                    }
                    memory += longArrayOf(android.os.Debug.getPss(),
                        Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1024 },
                        android.os.Debug.getNativeHeapAllocatedSize() / 1024)
                }
            }
        } finally {
            rule.runOnUiThread { window.removeOnFrameMetricsAvailableListener(observer) }
            for ((engine, samples) in elapsed) {
                val a = alignment.getValue(engine)
                if (samples.isNotEmpty()) aggregate("engine=$engine n=${samples.size} p95Ms=${p95(samples)} maxMs=${samples.max()}" +
                    " anchorDp=${p95(a.map { it.anchorDp })} controlDp=${p95(a.map { it.maxControlDp })}" +
                    " scale=${p95(a.map { it.scaleError })}")
            }
            val captured = rule.runOnUiThread { frames.toList() }
            if (loadTimes.isNotEmpty()) {
                aggregate("nativeP95LoadMs=${p95(loadTimes)} tileMs=${p95(tileTimes)} renderMs=${p95(renderTimes)}")
            }
            val rx = android.net.TrafficStats.getUidRxBytes(uid)
            val tx = android.net.TrafficStats.getUidTxBytes(uid)
            if (rx >= rxStart && tx >= txStart && rxStart >= 0 && txStart >= 0) {
                // Both renderers combined, no attempt to infer billable tile counts or cost.
                aggregate("uidRxBytes=${rx-rxStart} uidTxBytes=${tx-txStart}")
            }
            if (captured.isNotEmpty()) aggregate("frames=${captured.size} lost=$dropped p95Ms=${p95(captured) / 1e6}" +
                " over16ms=${captured.count { it > 16_666_667 }}")
            if (memory.isNotEmpty()) listOf("pss", "java", "native").forEachIndexed { index, name ->
                val values = memory.map { it[index] }
                val windows = values.chunked(20).joinToString(",") { it.average().toLong().toString() }
                aggregate("heap=$name KiB n=${values.size} first=${values.first()} peak=${values.max()}" +
                    " last20=${values.takeLast(20).average().toLong()} last=${values.last()} windows20=$windows")
            }
            rule.runOnUiThread {
                val missing = page.deck.drawsWithoutMap - empty
                page.close()
                aggregate("noOwnerDraws=$missing created=${page.deck.mounted} released=${page.deck.released}" +
                    " firstTiles=${page.deck.nativeFrames.tile} renderFinished=${page.deck.nativeFrames.rendered}")
                assertEquals(0, page.deck.count)
                assertEquals(page.deck.mounted, page.deck.released)
                assertEquals(page.deck.streetMounts, page.deck.nativeFrames.released)
                assertEquals(0, missing)
            }
        }
    }

    private fun pinch(begin: Float, end: Float) {
        val center = rule.runOnIdle {
            val offset = IntArray(2).also(page.deck::getLocationOnScreen)
            val p = requireNotNull(page.currentCamera).layout.content.center
            Offset(offset[0] + p.x, offset[1] + p.y)
        }
        val time = android.os.SystemClock.uptimeMillis()
        val pointers = Array(2) { id -> android.view.MotionEvent.PointerProperties().also {
            it.id = id
            it.toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
        } }
        fun send(action: Int, count: Int, span: Float, tilt: Float) {
            val coords = Array(2) { id ->
                val side = if (id == 0) -1 else 1
                android.view.MotionEvent.PointerCoords().also {
                    it.x = center.x + side * span
                    it.y = center.y + side * tilt
                    it.pressure = 1f
                    it.size = .05f
                }
            }
            val motion = android.view.MotionEvent.obtain(time, android.os.SystemClock.uptimeMillis(), action,
                count, pointers, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { instrumentation.sendPointerSync(motion) } finally { motion.recycle() }
        }
        val second = 1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(android.view.MotionEvent.ACTION_DOWN, 1, begin, 0f)
        send(android.view.MotionEvent.ACTION_POINTER_DOWN or second, 2, begin, 0f)
        repeat(15) { i ->
            android.os.SystemClock.sleep(25)
            val f = (i + 1) / 15f
            send(android.view.MotionEvent.ACTION_MOVE, 2, begin + (end - begin) * f, f * 7f)
        }
        send(android.view.MotionEvent.ACTION_POINTER_UP or second, 2, end, 7f)
        send(android.view.MotionEvent.ACTION_UP, 1, end, 7f)
    }

    @Test fun nativePinchKeepsShanghaiAndReturnsToGlobalBeyondTheEstuary() {
        open()
        rule.runOnUiThread { page.search(requireNotNull(SampleScene.find("西安")).copy(zoom = 13.5f)) }
        waitFor(Engine.MAINLAND, "pinch-start")
        val width = rule.runOnIdle { page.deck.width.toFloat() }
        val before = rule.runOnIdle { page.deck.streetMounts }
        pinch(.32f * width, .13f * width)
        waitFor(Engine.MAINLAND, "inland")
        rule.runOnIdle {
            assertEquals(before, page.deck.streetMounts)
            assertTrue(page.position.zoom in 11.1f..12.99f)
            assertEquals(0f, page.position.bearing)
        }
        pinch(.32f * width, .12f * width)
        waitFor(Engine.MAINLAND, "inland-wide")
        val inland = rule.runOnIdle {
            assertTrue(page.position.zoom <= 11f)
            assertEquals(before, page.deck.streetMounts)
            page.position
        }
        val city = inland.copy(center = SampleScene.stop.coordinate)
        val startGaps = rule.runOnIdle { page.deck.drawsWithoutMap }
        rule.runOnUiThread { page.place(city) }
        waitFor(Engine.MAINLAND, "shanghai-city")
        val issued = rule.runOnIdle { page.deck.nativeFrames.issued }
        val mounts = rule.runOnIdle { page.deck.streetMounts }
        rule.runOnUiThread { page.place(city.copy(center = cn.anitabi.navigator.core.model.GeoPoint(31.6, 122.6))) }
        waitFor(Engine.GLOBAL, "outer-sea")
        rule.runOnIdle {
            assertEquals(inland.zoom, page.position.zoom)
            assertEquals(issued, page.deck.nativeFrames.issued)
            page.place(city)
        }
        waitFor(Engine.MAINLAND, "shanghai-return")
        pinch(.055f * width, .355f * width)
        waitFor(Engine.MAINLAND, "pinch-back")
        rule.runOnIdle {
            assertEquals(startGaps, page.deck.drawsWithoutMap)
            assertEquals(mounts + 1, page.deck.streetMounts)
            assertTrue(page.position.zoom >= 13f)
            assertEquals(0f, page.position.bearing)
        }
        val layout = rule.runOnIdle { requireNotNull(page.currentCamera).layout.version }
        control("resize")
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.runOnUiThread { (page.currentCamera?.layout?.version ?: 0L) > layout }
        }
        waitFor(Engine.MAINLAND, "resize")
        rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true)
    }

    @Test fun withdrawalStopsStreetAndAllowsFreshAgreement() {
        open()
        check(args.getString("mapPurpose") == "agreed")
        val route = app.container.baiduRouteConsent.agreed.value
        val center = rule.runOnIdle { page.position.center }
        fun change(choice: String) {
            rule.onNodeWithTag("sample-privacy").performClick()
            val button = rule.onNodeWithTag("sample-$choice")
            rule.waitUntil(timeoutMillis = 5_000) { runCatching { button.fetchSemanticsNode() }.isSuccess }
            rule.mainClock.advanceTimeBy(SECOND_TAP_MILLIS + 150)
            button.performClick()
        }
        change("deny")
        waitFor(Engine.GLOBAL, "revoked")
        rule.runOnIdle {
            assertFalse(com.baidu.mapapi.SDKInitializer.getAgreePrivacy())
            assertEquals(route, app.container.baiduRouteConsent.agreed.value)
            assertFalse(page.deck.nativeStreet)
            assertTrue(page.position.center == center)
        }
        change("agree")
        waitFor(Engine.MAINLAND, "renewed")
        rule.runOnIdle {
            assertTrue(com.baidu.mapapi.SDKInitializer.getAgreePrivacy())
            assertEquals(route, app.container.baiduRouteConsent.agreed.value)
            assertTrue(page.position.center == center)
        }
    }

    @Test fun otherMainlandCitiesAndOffshoreGuards() {
        open()
        for (name in listOf("北京", "广州", "成都", "西安")) {
            rule.runOnUiThread { page.search(requireNotNull(SampleScene.find(name))) }
            waitFor(Engine.MAINLAND, "city")
            rule.runOnIdle { assertTrue(page.position == SampleScene.find(name)) }
        }
        val commands = rule.runOnIdle { page.deck.nativeFrames.issued }
        for (name in listOf("香港","澳门","台北","沼津","宇治","下北泽")) {
            rule.runOnUiThread { page.search(requireNotNull(SampleScene.find(name))) }
            waitFor(Engine.GLOBAL, "excluded")
            rule.runOnIdle {
                assertTrue(page.position == SampleScene.find(name))
                assertEquals(commands, page.deck.nativeFrames.issued)
            }
        }
    }
}
