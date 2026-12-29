package cn.anitabi.navigator.ui.baidu

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import cn.anitabi.navigator.data.network.baidu.PUBLIC_PLACES
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

/** A network-disabled fixture. The only entry with the right name and id is a long station record. */
class MapPlacePageInstrumentedTest {
    @SuppressLint("SetJavaScriptEnabled")
    @Test fun onlyPlacesInTheShownListAreReturned() {
        val padding = "a".repeat(80_000)
        val html = """
            <ul>
            <li data-uid="station" data-poiname="车站"><h4>车站</h4></li>
            <li data-uid="other" data-poiname="北门"><h4>北门</h4></li>
            <li data-uid="hidden" data-poiname="餐厅" style="display:none"><h4>餐厅</h4></li>
            </ul>
            <script type="application/json">
            [
              {"uid":"wrong","name":"车站","addr":"一个同名地点","x":10000,"y":1234567,"geo":"1|0,0|2,3;"},
              {"uid":"station","name":"车站","addr":"东门","geo":"1|0,0;9,9|12601000,2601000;",
               "extra":{"label":"{nested}","long":"$padding"}},
              {"uid":"other","name":"南门","geo":"1|0,0;9,9|12602000,2602000;"},
              {"uid":"hidden","name":"餐厅","geo":"1|0,0;9,9|12603000,2603000;"}
            ]
            </script>
        """.trimIndent()
        val answer = ArrayBlockingQueue<String>(1)
        ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
            screen.onActivity { activity ->
                val page = WebView(activity)
                activity.setContentView(page)
                page.settings.apply {
                    blockNetworkLoads = true
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                }
                page.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript(PUBLIC_PLACES) { answer.offer(it.orEmpty()) }
                    }
                }
                page.loadDataWithBaseURL(
                    "https://map.baidu.com/mobile/webapp/place/list/qt=s&wd=test/",
                    html, "text/html", "UTF-8", null,
                )
            }
            val rows = JSONArray(requireNotNull(answer.poll(15, TimeUnit.SECONDS)))
            assertEquals(1, rows.length())
            val row = rows.getJSONObject(0)
            assertEquals("车站", row.getString("name"))
            assertEquals("东门", row.getString("addr"))
            assertEquals(12_601_000, row.getInt("x"))
            assertEquals(2_601_000, row.getInt("y"))
            assertEquals(setOf("name", "addr", "x", "y"), row.keys().asSequence().toSet())
        }
    }
}
