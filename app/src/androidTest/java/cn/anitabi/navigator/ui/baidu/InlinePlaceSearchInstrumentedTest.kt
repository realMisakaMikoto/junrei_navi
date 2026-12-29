package cn.anitabi.navigator.ui.baidu

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import cn.anitabi.navigator.data.network.baidu.BaiduTask
import cn.anitabi.navigator.data.network.baidu.CheckDecision
import cn.anitabi.navigator.data.network.baidu.PendingCheck
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** No connection, provider accounts or GPS are needed for the inline search flow. */
class InlinePlaceSearchInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val task = BaiduTask.place("test")
    private val check = PendingCheck(task, task.page)
    private val loads = AtomicInteger()
    private val row = """<li class="place-noimg-list-item" data-uid="" data-url="/place/wd=test&amp;qt=s"><h4>test</h4></li>"""
    private val marker = """{"name":"test","addr":"Street","geo":"1|0,0|12601000,2601000;"}"""

    @SuppressLint("SetJavaScriptEnabled")
    private fun display(html: String) {
        compose.setContent {
            AnitabiTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    InlinePlaceSearch(check, "", cancel = { check.finish(CheckDecision.Cancel) }, retry = { error("new search") }) {
                            ready, _, attach ->
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { context ->
                                WebView(context).apply {
                                    settings.blockNetworkLoads = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.javaScriptEnabled = true
                                    attach(this)
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageFinished(view: WebView, url: String) {
                                            ready(originalPlacePage(url, "test"))
                                            loads.incrementAndGet()
                                        }
                                    }
                                    // Set the visible history URL as well as the document origin. The picker
                                    // checks both before it accepts any candidates, even for offline pages.
                                    val address = "https://map.baidu.com/mobile/webapp/place/list/qt=s&wd=test/"
                                    loadDataWithBaseURL(address, html, "text/html", "UTF-8", address)
                                }
                            },
                            onRelease = { attach(null); it.destroy() },
                        )
                    }
                }
            }
        }
        compose.waitUntil(20_000) { loads.get() == 1 }
        compose.onNodeWithTag("baidu-inline-search").assertIsDisplayed()
        compose.onNodeWithText("由我验证").assertDoesNotExist()
        compose.onNodeWithText("带回候选").assertDoesNotExist()
    }

    private fun result() = runBlocking {
        // WebView runs in real time. Keep Compose pumping frames while the callback arrives.
        val answer = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { check.await() }
        compose.waitUntil(12_000) { answer.isCompleted }
        answer.await()
    }

    @Test fun aSinglePublicAddressReturnsAutomaticallyWithoutANewPage() {
        display("""<ul>$row</ul><script type="application/json">[$marker]</script>""")
        val rows = JSONArray((result() as CheckDecision.PlaceList).rows)
        assertEquals(1, rows.length())
        assertEquals("test", rows.getJSONObject(0).getString("name"))
        assertEquals(1, loads.get())
    }

    @Test fun anAdWithoutPlacesDoesNotCompleteOrSendAnotherRequest() {
        display("""<div>百度地图</div><ul hidden>$row</ul><script type="application/json">[$marker]</script>""")
        checkStillOpen()
    }

    @Test fun ambiguousMarkersForAnAddressAreNotSelected() {
        val other = marker.replace("12601000", "12602000")
        display("""<ul>$row</ul><script type="application/json">[$marker,$other]</script>""")
        checkStillOpen()
    }

    private fun checkStillOpen() {
        fun awaitRefresh() = compose.waitUntil(15_000) {
            compose.onAllNodesWithText("刷新列表").fetchSemanticsNodes().isNotEmpty()
        }
        awaitRefresh()
        compose.onNodeWithText("刷新列表").performScrollTo().performClick()
        compose.waitForIdle()
        awaitRefresh()
        compose.onNodeWithText("取消搜索").performScrollTo().performClick()
        assertEquals(CheckDecision.Cancel, result())
        assertEquals(1, loads.get())
    }
}
