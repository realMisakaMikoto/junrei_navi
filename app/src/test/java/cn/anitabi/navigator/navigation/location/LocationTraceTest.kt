package cn.anitabi.navigator.navigation.location

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationOrigin
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LocationTraceTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 14 * 60 * MINUTE

    private fun TestScope.trace(file: File) =
        LocationTrace(file, backgroundScope, { now }, StandardTestDispatcher(testScheduler))

    private fun network(accuracyMeters: Double) =
        LiveFix(GeoPoint(12.3456, 98.7654), accuracyMeters, now, LocationOrigin.PLATFORM_NETWORK)

    @Test
    fun `a minute tells how often each source answered and how exact it was`() = runTest {
        val trace = trace(folder.newFile())
        trace.heard(network(100.0))
        now += 19_000L
        trace.heard(network(178.0))
        repeat(3) { trace.baiduAnswered(BaiduAnswer(errorCode = 0, type = 4, accuracyMeters = 550.0, isRepeated = true)) }
        trace.baiduAnswered(BaiduAnswer(errorCode = 4, type = 0, accuracyMeters = null, isRepeated = false))
        trace.guided(isUsed = true)
        trace.guided(isUsed = false)

        val text = trace.recent().traceText(ZoneOffset.UTC)

        assertEquals(
            "14:00 网络 2 次 100–178 米，最长隔 19 秒；百度回答 出错 4 ×1，类型 4（重复，没有用） ×3；导航用 1 丢 1",
            text,
        )
    }

    @Test
    fun `it outlives the app, keeps three hours and no position`() = runTest {
        val file = File(folder.root, "trace.json")
        val before = trace(file)
        repeat(200) {
            before.heard(network(Double.POSITIVE_INFINITY))
            now += MINUTE
        }
        before.guided(isUsed = true)
        runCurrent()

        val after = trace(file)
        val kept = after.recent()

        assertEquals("the minute under way was not written yet", LocationTrace.KEPT_MINUTES.toInt() - 1, kept.size)
        assertFalse(file.readText().contains("12.3") || file.readText().contains("98.7"))
        after.heard(network(50.0))
        assertEquals(LocationTrace.KEPT_MINUTES.toInt(), after.recent().size)
    }

    @Test
    fun `the time in which nobody listened is no gap`() = runTest {
        val trace = trace(folder.newFile())
        trace.heard(network(100.0))
        trace.stoppedListening()
        now += 30_000L
        trace.heard(network(100.0))

        assertEquals("14:00 网络 2 次 100 米", trace.recent().traceText(ZoneOffset.UTC))
    }

    @Test
    fun `a broken file is as good as none`() = runTest {
        val file = folder.newFile().apply { writeText("[{\"minute\":") }
        assertEquals(emptyList<TraceMinute>(), trace(file).recent())
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
