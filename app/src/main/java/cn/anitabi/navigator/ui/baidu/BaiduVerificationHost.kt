package cn.anitabi.navigator.ui.baidu

import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.network.baidu.BaiduVerification
import cn.anitabi.navigator.data.network.baidu.CheckDecision
import cn.anitabi.navigator.data.network.baidu.PendingCheck
import cn.anitabi.navigator.ui.design.hasSettledOn
import kotlinx.coroutines.delay

/** Foreground UI only. A navigation service must never bring an activity to the front. */
@Composable
internal fun BaiduVerificationHost(verification: BaiduVerification) {
    val current by verification.pending.collectAsStateWithLifecycle()
    val check = current ?: return
    key(check) {
        var expanded by remember { mutableStateOf(!check.task.navigation) }
        var showPage by remember { mutableStateOf(false) }
        if (!expanded) {
            Box(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
                Surface(
                    onClick = { expanded = true },
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shadowElevation = 4.dp,
                ) {
                    Text("重算已暂停，请在安全停下后验证。点此查看", Modifier.padding(16.dp))
                }
            }
        } else if (showPage) {
            VerificationPage(check, close = { showPage = false })
        } else {
            val route = check.task.route
            val retry = check.resumeUrl != null
            val settled = hasSettledOn(check, comesWithPage = true)
            fun cancel() { check.finish(CheckDecision.Cancel) }
            AlertDialog(
                onDismissRequest = { if (check.task.navigation) expanded = false else cancel() },
                title = { Text(when {
                    !retry -> "百度暂未返回可用结果"
                    !route -> "请在百度地图继续搜索"
                    else -> "百度地图需要验证"
                }) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            when {
                                !retry -> "本次请求已停止。可以改用高德查询这段路线，或取消后再试。"
                                check.task.navigation -> "重算已暂停。请先在安全地点停下，再到百度页面亲自完成验证。"
                                route -> "规划已暂停。请在百度页面亲自完成验证，再继续原路线。等待时不会自动改用高德。"
                                else -> "打开百度地图查看原搜索。若百度显示验证，请亲自完成。看到地点列表后，点「带回候选」再选点。"
                            },
                        )
                        if (retry) {
                            Button(
                                enabled = settled,
                                onClick = { showPage = true },
                                modifier = Modifier.fillMaxWidth().testTag("baidu-verify"),
                            ) { Text("由我验证") }
                        }
                        if (route) {
                            OutlinedButton(
                                enabled = settled,
                                onClick = { check.finish(CheckDecision.UseAmap) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("改用高德") }
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = settled, onClick = { cancel() }) {
                        Text(when {
                            check.task.navigation -> "取消重算"
                            route -> "取消规划"
                            else -> "返回选点"
                        })
                    }
                },
            )
        }
    }
}

@Composable
private fun VerificationPage(check: PendingCheck, close: () -> Unit) {
    var sending by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    fun unavailable() { check.finish(CheckDecision.CouldNotResume) }
    fun back() { if (sending) unavailable() else close() }

    // Only the single data request has a timer. Reading and solving the challenge do not.
    if (sending) {
        LaunchedEffect(check) {
            delay(12_000)
            unavailable()
        }
    }
    Dialog(
        onDismissRequest = { back() },
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Text(if (check.task.route) "百度地图 · 请本人验证" else "百度地图 · 查看原搜索", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
                if (!check.task.route) {
                    Text("如有验证，请本人完成。看到列表即可带回候选，无需打开地点详情。",
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            try {
                                createMapView(context, check, ready = { ready = it }, failed = { unavailable() })
                                    .also { web = it }
                            } catch (_: RuntimeException) {
                                unavailable()
                                android.view.View(context)
                            }
                        },
                        onRelease = { view ->
                            if (view is WebView) {
                                if (sending) unavailable()
                                web = null
                                view.stopLoading()
                                view.webViewClient = android.webkit.WebViewClient()
                                view.destroy()
                            }
                        },
                    )
                    if (sending) {
                        Surface(Modifier.fillMaxSize()) {
                            Box(contentAlignment = Alignment.Center) { Text("正在等待百度返回原查询结果…") }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = { back() }) { Text(if (sending) "停止" else "返回") }
                    Button(
                        enabled = ready && !sending,
                        onClick = {
                            val page = web
                            if (page != null && check.startOnce()) {
                                sending = true
                                (page.webViewClient as? MapPageClient)?.resume(page) ?: unavailable()
                            }
                        },
                    ) { Text(if (check.task.route) "已完成验证，继续" else "带回候选") }
                }
            }
        }
    }
}
