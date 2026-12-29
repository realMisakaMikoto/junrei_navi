package cn.anitabi.navigator.ui.baidu

import cn.anitabi.navigator.data.network.baidu.BAIDU_HOST
import java.net.URI
import java.net.URLDecoder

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
