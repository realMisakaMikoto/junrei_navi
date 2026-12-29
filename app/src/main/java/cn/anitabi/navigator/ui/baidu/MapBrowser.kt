package cn.anitabi.navigator.ui.baidu

import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import cn.anitabi.navigator.data.network.baidu.PendingCheck

@Composable
internal fun MapBrowser(
    check: PendingCheck,
    city: String = "",
    ready: (Boolean) -> Unit,
    failed: () -> Unit,
    attach: (WebView?) -> Unit,
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            try {
                createMapView(context, check, ready, failed, city).also(attach)
            } catch (_: RuntimeException) {
                failed()
                android.view.View(context)
            }
        },
        onRelease = { view ->
            if (view is WebView) {
                attach(null)
                view.stopLoading()
                view.webViewClient = android.webkit.WebViewClient()
                view.destroy()
            }
        },
    )
}
