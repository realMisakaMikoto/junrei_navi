package cn.anitabi.navigator.ui.baidu

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import cn.anitabi.navigator.data.network.baidu.BAIDU_HOST
import cn.anitabi.navigator.data.network.baidu.PendingCheck
import cn.anitabi.navigator.data.network.web.MapFailure
import java.net.URI
import java.net.URISyntaxException

private val hosts = setOf(BAIDU_HOST, "api.map.baidu.com", "wappass.baidu.com",
    "passport.baidu.com", "verify.baidu.com", "m.map.baidu.com")

internal fun trustedMapPage(address: String?): Boolean {
    if (address == null) return false
    return try {
        val uri = URI(address)
        uri.scheme == "https" && uri.rawAuthority in hosts && uri.host == uri.rawAuthority
    } catch (_: URISyntaxException) {
        false
    }
}

/** The documented map URI currently redirects twice to an HTTP map link. Upgrade before loading. */
internal fun httpsMapRedirect(link: String): String? {
    if (!link.startsWith("http://map.baidu.com/")) return null
    val upgraded = "https:" + link.substringAfter(':')
    return upgraded.takeIf(::trustedMapPage)
}

@SuppressLint("SetJavaScriptEnabled") // Required for Baidu's interactive page. No native JavaScript bridge.
internal fun createMapView(
    context: Context,
    check: PendingCheck,
    ready: (Boolean) -> Unit,
    failed: () -> Unit,
    city: String = "",
): WebView {
    val start = if (city.isBlank()) check.task.page.toString() else placeSearchPage(check.task.page, city)
    require(trustedMapPage(start))
    return WebView(context).apply {
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)
            setGeolocationEnabled(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
            safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = MapPageClient(check, ready, failed)
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage?) = true
        }
        setDownloadListener { _, _, _, _, _ -> failed() }
        loadUrl(start)
    }
}

/**
 * Keep the person's session inside WebView.
 * For a place only a public list matching the submitted word can supply results.
 */
internal class MapPageClient(
    private val check: PendingCheck,
    private val ready: (Boolean) -> Unit,
    private val failed: () -> Unit,
) : WebViewClient() {
    private var upgrades = 0

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return request.url.scheme != "https"
        val link = request.url.toString()
        if (trustedMapPage(link)) return false
        val secure = httpsMapRedirect(link)
        if (secure != null && ++upgrades <= 4) view.loadUrl(secure)
        return true
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
        ready(false)
        if (!trustedMapPage(url)) {
            view.stopLoading()
            failed()
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) failed()
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (!request.isForMainFrame) return
        if (errorResponse.statusCode in listOf(401, 403, 429)) {
            check.failPlace(MapFailure.Kind.REFUSED)
        } else failed()
    }

    // A list can be usable while unrelated pictures are still loading. A matching URL is
    // permission to check the public rows, never evidence that any rows exist.
    override fun onPageCommitVisible(view: WebView, url: String?) {
        if (view.url == url) ready(isPlaceList(url))
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        ready(url == view.url && isPlaceList(url))
    }

    private fun isPlaceList(url: String?): Boolean {
        val query = check.task.page.queryParameter("query") ?: return false
        return check.resumeUrl == check.task.page && originalPlacePage(url, query)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (url != view.url || !trustedMapPage(url)) return
        ready(isPlaceList(url))
    }
}
