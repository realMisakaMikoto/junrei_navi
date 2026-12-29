package cn.anitabi.navigator.ui.baidu

import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import cn.anitabi.navigator.data.network.baidu.PendingCheck
import cn.anitabi.navigator.data.network.web.MapFailure
import kotlinx.coroutines.delay

/** This browser belongs to the submitted word, not the app's route verification dialog. */
@Composable
internal fun InlinePlaceSearch(
    check: PendingCheck,
    city: String,
    cancel: () -> Unit,
    retry: (String) -> Unit,
    browser: @Composable ((Boolean) -> Unit, () -> Unit, (WebView?) -> Unit) -> Unit = { ready, failed, attach ->
        MapBrowser(check, city, ready, failed, attach)
    },
) {
    val term = requireNotNull(check.task.page.queryParameter("query"))
    var page by remember { mutableStateOf<WebView?>(null) }
    var eligible by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var waiting by remember { mutableStateOf(true) }
    var region by remember { mutableStateOf(city) }
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val added = window != null && window.attributes.flags and flag == 0
        if (added) window.addFlags(flag)
        onDispose { if (added) window.clearFlags(flag) }
    }

    // Never send another search on a timer. A human can keep the page open indefinitely.
    LaunchedEffect(page, eligible, refresh) {
        waiting = true
        val view = page
        if (view != null && eligible) {
            for (pause in listOf(0L, 350L, 1_000L, 2_500L)) {
                delay(pause)
                val rows = view.publicPlaces(term) ?: continue
                if (view === page && eligible && check.startOnce()) check.finish(rows)
                return@LaunchedEffect
            }
        } else delay(6_000)
        waiting = false
    }

    Column(Modifier.fillMaxWidth().testTag("baidu-inline-search"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (waiting) "正在查询百度地图…" else "如有验证，请在下方亲自完成。",
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = cancel) { Text("取消搜索") }
        }
        if (waiting) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().height(380.dp)) {
            browser({ eligible = it }, { check.failPlace(MapFailure.Kind.UNAVAILABLE) }, { page = it })
        }
        if (!waiting) {
            Text("百度还没有显示可用的地点。可刷新当前列表，也可以指定城市重新搜索。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = region,
                onValueChange = { if (it.length <= 40 && it.none(Char::isISOControl)) region = it },
                label = { Text("城市或区县（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("baidu-city"),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { refresh++ }) { Text("刷新列表") }
                OutlinedButton(onClick = { retry(region.trim()) }) { Text("重新搜索") }
            }
        }
    }
}
