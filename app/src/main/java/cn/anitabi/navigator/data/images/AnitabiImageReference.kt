package cn.anitabi.navigator.data.images

import java.net.URI
import java.net.URLDecoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The size of a picture: [plan] on Anitabi's own picture host, [coverFolder] on the two that only have covers. */
enum class AnitabiImageVariant(val plan: String?, internal val coverFolder: String) {
    THUMBNAIL("h160", "c"), DISPLAY("h360", "l"), ORIGINAL(null, "l")
}

/** Source-path repair is independent of the upstream discovery generation. */
object AnitabiImageReference {
    const val RULE_VERSION = 1
    private const val HOST = "image.anitabi.cn"
    private const val COPY_HOST = "bgm-api.anitabi.cn"
    private const val BANGUMI_HOST = "lain.bgm.tv"
    private val knownFamilies = setOf("points", "user", "bangumi")
    private val variantQueryNames = setOf("plan", "v")

    /**
     * Anitabi's index has a third of its covers on its copy of Bangumi's pictures and names them with
     * plain http; the cover of a work that only Bangumi knows is on Bangumi's own host. Both answer over
     * https and have every size of a cover in a folder of its own.
     */
    private val cover = Regex(
        "https?://(bgm-api[.]anitabi[.]cn|lain[.]bgm[.]tv)(?:/r/[0-9]{1,4})?((?:/img)?/pic/cover)/([a-z])" +
            "(/[0-9a-f]{2}/[0-9a-f]{2}/[A-Za-z0-9_]+[.][a-z]{3,4})(?:[?][A-Za-z0-9=&_-]*)?",
    )

    /** The hosts pictures are asked for at. */
    internal val hosts = setOf(HOST, COPY_HOST, BANGUMI_HOST)

    fun normalize(value: String?): String? = coverIn(folder = null, value) ?: parse(value)?.toString()

    fun request(value: String?, variant: AnitabiImageVariant): String? {
        coverIn(variant.coverFolder, value)?.let { return it }
        val url = parse(value) ?: return null
        // Unknown query semantics may be signed. Preserve the resource rather than invalidate it.
        if (!url.queryParameterNames.all { it in variantQueryNames }) return url.toString()
        return url.newBuilder().removeAllQueryParameters("plan").apply {
            variant.plan?.let { addQueryParameter("plan", it) }
        }.build().toString()
    }

    /** Where Bangumi itself has the cover that [url] names on Anitabi's copy of its pictures; null for any other picture. */
    internal fun originalOf(url: HttpUrl): HttpUrl? {
        val (host, _, folder, name) = cover.matchEntire(url.toString())?.destructured ?: return null
        return if (host == COPY_HOST) "https://$BANGUMI_HOST/pic/cover/$folder$name".toHttpUrl() else null
    }

    /** The [cover] that [value] names, in [folder] or else in the size it names itself. */
    private fun coverIn(folder: String?, value: String?): String? {
        val (host, root, ownFolder, name) = value?.let(cover::matchEntire)?.destructured ?: return null
        return "https://$host$root/${folder ?: ownFolder}$name"
    }

    private fun parse(value: String?): HttpUrl? {
        if (value.isNullOrEmpty() || value.any { it <= ' ' || it == '\\' || it == '\u007f' }) return null
        if (value.startsWith("//")) return null
        val candidate = if (value.startsWith("/")) "https://$HOST$value" else value
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || !uri.host.equals(HOST, true) || uri.rawUserInfo != null ||
            uri.port !in listOf(-1, 443) || uri.rawFragment != null) return null
        val path = uri.rawPath ?: return null
        if (!path.startsWith("/") || path.contains("%25", ignoreCase = true)) return null
        for (segment in path.split('/')) {
            val decoded = runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null
            if (decoded == "." || decoded == ".." || decoded.any { it == '/' || it == '\\' || it < ' ' || it == '\u007f' }) return null
        }
        val url = candidate.toHttpUrlOrNull() ?: return null
        val segments = url.encodedPathSegments
        return if (segments.size >= 3 && segments[0] == "images" && segments[1] in knownFamilies) {
            url.newBuilder().removePathSegment(0).build()
        } else url
    }
}
