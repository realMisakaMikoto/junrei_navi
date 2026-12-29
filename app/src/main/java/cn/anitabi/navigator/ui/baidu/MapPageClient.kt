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
import cn.anitabi.navigator.data.network.baidu.CheckDecision
import cn.anitabi.navigator.data.network.baidu.PendingCheck
import cn.anitabi.navigator.data.network.web.MapFailure
import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.Json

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
    val start = if (check.task.route || city.isBlank()) check.task.page.toString() else placeSearchPage(check.task.page, city)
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
 * Keep the person's session inside WebView. A route resumes only after an explicit tap.
 * For a place only a public list matching the submitted word can supply results.
 */
internal class MapPageClient(
    private val check: PendingCheck,
    private val ready: (Boolean) -> Unit,
    private val failed: () -> Unit,
) : WebViewClient() {
    private var expected: String? = null
    private var reading = false
    private var upgrades = 0

    fun resumeRoute(view: WebView) {
        val query = check.resumeUrl ?: return failed()
        if (!check.task.route || expected != null || query.host != BAIDU_HOST || query.encodedPath != "/" ||
            !trustedMapPage(query.toString()) || query.queryParameter("qt") == null || !trustedMapPage(view.url)
        ) return failed()
        expected = query.toString()
        view.loadUrl(query.toString())
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return request.url.scheme != "https"
        val link = request.url.toString()
        if (expected != null) return true
        if (trustedMapPage(link)) return false
        val secure = httpsMapRedirect(link)
        if (secure != null && ++upgrades <= 4) view.loadUrl(secure)
        return true
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
        ready(false)
        if (!trustedMapPage(url) || expected != null && expected != url) {
            view.stopLoading()
            failed()
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) failed()
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (!request.isForMainFrame) return
        if (!check.task.route && errorResponse.statusCode in listOf(401, 403, 429)) {
            check.failPlace(MapFailure.Kind.REFUSED)
        } else failed()
    }

    // A list can be usable while unrelated pictures are still loading. A matching URL is
    // permission to check the public rows, never evidence that any rows exist.
    override fun onPageCommitVisible(view: WebView, url: String?) {
        if (!check.task.route && view.url == url) ready(isPlaceList(url))
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        if (!check.task.route) ready(url == view.url && isPlaceList(url))
    }

    private fun isPlaceList(url: String?): Boolean {
        val query = check.task.page.queryParameter("query") ?: return false
        return check.resumeUrl == check.task.page && originalPlacePage(url, query)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (url != view.url || !trustedMapPage(url)) return
        val target = expected
        if (target == null) {
            ready(check.task.route || isPlaceList(url))
            return
        }
        if (url != target || reading) return
        reading = true
        view.evaluateJavascript(MAP_DATA) { reply ->
            if (view.url != target || reply == null || reply.length > 16 * 1024 * 1024) return@evaluateJavascript failed()
            val data = try {
                Json.decodeFromString<String>(reply)
            } catch (_: IllegalArgumentException) {
                return@evaluateJavascript failed()
            }
            if (data.toByteArray().size > 8 * 1024 * 1024) failed()
            else check.finish(CheckDecision.Answer(data))
        }
    }

    private companion object {
        // Only a standalone JSON document can produce data. Never inspect a verification form,
        // expose a Java object to the page, or read cookies, authentication or challenge fields.
        const val MAP_DATA = """
            (() => {
              if (!['application/json','text/javascript','application/javascript','application/x-javascript','text/plain']
                     .includes(document.contentType) || !document.body) return null;
              const text = document.body.innerText;
              if (!text || text.length > 8388608) return null;
              try {
                const d = JSON.parse(text), r = d.result;
                if (!r || r.type == null || (r.anti_session && r.anti_session.need_recaptcha)) return null;
                return JSON.stringify({
                    result:{type:r.type, total:r.total, error:r.error, current_null:r.current_null},
                    content:d.content,
                    current_city:{code:d.current_city && d.current_city.code}
                });
              } catch (_) { return null; }
            })()
        """
    }
}
