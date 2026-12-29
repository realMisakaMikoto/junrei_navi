package cn.anitabi.navigator.ui.baidu

import android.webkit.WebView
import cn.anitabi.navigator.data.network.baidu.BAIDU_HOST
import cn.anitabi.navigator.data.network.baidu.CheckDecision
import cn.anitabi.navigator.data.network.baidu.PUBLIC_PLACES
import java.net.URI
import java.net.URLDecoder
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import okhttp3.HttpUrl

/** The city, if supplied, is typed by the person on the search screen. Keep the original query. */
internal fun placeSearchPage(original: HttpUrl, city: String): String {
    require(original.host == "api.map.baidu.com" && original.encodedPath == "/place/search")
    val region = city.trim().ifEmpty { "全国" }
    require(region.length <= 40 && region.none(Char::isISOControl))
    return original.newBuilder().setQueryParameter("region", region).build().toString()
}

/** Only the official list for this exact keyword can supply candidates. Details and new searches cannot. */
internal fun originalPlacePage(address: String?, term: String): Boolean {
    if (!trustedMapPage(address)) return false
    val uri = URI(address!!)
    if (uri.host != BAIDU_HOST || uri.rawPath?.startsWith("/mobile/webapp/place/list/") != true ||
        !uri.rawFragment.isNullOrBlank()
    ) return false
    val path = uri.rawPath.removePrefix("/mobile/webapp/place/list/").trimEnd('/')
    val keyword = path.split('&').singleOrNull { it.startsWith("wd=") }?.substringAfter('=') ?: return false
    return URLDecoder.decode(keyword, "UTF-8") == term
}

/** Reading public rows never performs another network request. A late answer belongs to
 * the page that produced it, not to the next address in the same browser. */
internal suspend fun WebView.publicPlaces(term: String): CheckDecision.PlaceList? {
    val page = url?.takeIf { originalPlacePage(it, term) } ?: return null
    val text = withTimeoutOrNull(3_000L) {
        suspendCancellableCoroutine<String?> { waiting ->
            evaluateJavascript(PUBLIC_PLACES) { reply -> if (waiting.isActive) waiting.resume(reply) }
        }
    } ?: return null
    if (page != url || text.length > 32_768) return null
    val rows = try {
        Json.parseToJsonElement(text) as? JsonArray ?: return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    return CheckDecision.PlaceList(text).takeIf { rows.size in 1..8 }
}
