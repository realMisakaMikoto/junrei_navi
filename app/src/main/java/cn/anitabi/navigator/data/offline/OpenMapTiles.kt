package cn.anitabi.navigator.data.offline

import android.content.Context
import cn.anitabi.navigator.createAppUserAgentInterceptor
import cn.anitabi.navigator.data.network.isPhoneOffline
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

private const val SOURCE = "https://tiles.openfreemap.org"
internal const val ATLAS_HOST = "atlas.anitabi.invalid"
private const val MAX_PBF = 8_000_000L
private val resource = Regex("""(?:\d{1,2}/\d{1,6}/\d{1,6}|fonts/Noto Sans Regular/\d{1,6}-\d{1,6})[.]pbf""")
private val planet = Regex("""https://tiles[.]openfreemap[.]org/planet/[A-Za-z0-9_-]+/""")
private val vectorType = "application/x-protobuf".toMediaType()

/** Read a versioned prefix, never an arbitrary endpoint provided by a server. */
internal fun planetPrefix(text: String): String? = runCatching {
    Json.parseToJsonElement(text).jsonObject.getValue("tiles").jsonArray.first().jsonPrimitive.content
        .removeSuffix("{z}/{x}/{y}.pbf").takeIf { planet.matches(it) }
}.getOrNull()

/** The HTTP client used by explicit area downloads is separate from normal MapLibre requests. */
internal class OpenMapTiles(private val context: Context, private val root: File) {
    private val userAgent = createAppUserAgentInterceptor()
    private val downloader = OkHttpClient.Builder().addInterceptor(userAgent).callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).build()
    @Volatile private var prefix: String? = null
    @Volatile private var updated = 0L

    @Synchronized
    private fun version(): String {
        val now = System.currentTimeMillis()
        prefix?.takeIf { now - updated in 0..3_600_000 }?.let { return it }
        val request = Request.Builder().url("$SOURCE/planet").build()
        val found = downloader.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("地图版本暂不可用")
            planetPrefix(it.body.byteStream().boundedBytes(512_000).decodeToString())
        } ?: throw IOException("无法确认地图来源")
        prefix = found
        updated = now
        return found
    }

    fun file(path: String): File {
        require(resource.matches(path))
        return File(root, "streets/$path")
    }

    private fun url(path: String) = if (path.startsWith("fonts/")) "$SOURCE/$path" else version() + path

    /** A single visible tile for the software map. Never turn ordinary browsing into an offline download. */
    fun visibleTile(path: String): ByteArray? {
        val saved = file(path)
        if (saved.isFile) {
            try {
                return unpack(saved.inputStream().use { it.boundedBytes(MAX_PBF) })
            } catch (_: IOException) {
                // A partial local tile must not prevent an online retry.
            }
        }
        if (isPhoneOffline(context)) return null
        val request = Request.Builder().url(url(path)).build()
        return downloader.newCall(request).execute().use { response ->
            if (response.code == 204) return@use byteArrayOf()
            if (response.code == 404) updated = 0L
            if (!response.isSuccessful) return@use null
            unpack(response.body.byteStream().boundedBytes(16_000_000))
        }
    }

    /** Save the compressed bytes and count what was actually transferred, including letters. */
    fun fetch(path: String, budget: Long): Long {
        val target = file(path)
        if (target.isFile) return target.length()
        if (budget <= 0L) throw FileLimit()
        val request = Request.Builder().url(url(path)).header("Accept-Encoding", "gzip").build()
        val bytes = downloader.newCall(request).execute().use { answer ->
            if (answer.code == 204) return@use byteArrayOf()
            if (answer.code == 404) updated = 0L
            if (!answer.isSuccessful) throw IOException("地图暂不可用")
            if (answer.body.contentLength() > budget) throw FileLimit()
            answer.body.byteStream().boundedBytes(minOf(MAX_PBF, budget))
        }
        val raw = unpack(bytes)
        if (raw.isNotEmpty() && raw.first().toInt() !in setOf(10, 26)) throw IOException("地图文件不完整")
        target.replaceBytes(bytes)
        return bytes.size.toLong()
    }

    private fun unpack(bytes: ByteArray): ByteArray =
        if (bytes.size > 1 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            GZIPInputStream(bytes.inputStream()).use { it.boundedBytes(16_000_000) }
        } else bytes

    /** Runs before the network hold. No online style, tile index, or DNS lookup is needed for a saved area. */
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.url.host != ATLAS_HOST) return@Interceptor chain.proceed(request)
        val path = request.url.pathSegments.joinToString("/")
        if (!resource.matches(path)) return@Interceptor local(request, byteArrayOf())
        val saved = file(path)
        if (saved.isFile) {
            try {
                return@Interceptor local(request, unpack(saved.readBytes()))
            } catch (_: IOException) {
                saved.delete()
            }
        }
        if (isPhoneOffline(context)) return@Interceptor local(request, byteArrayOf())
        val remote = request.newBuilder().url(url(path)).header("User-Agent", userAgent.value).build()
        val response = chain.proceed(remote)
        if (response.code == 404 && !path.startsWith("fonts/")) updated = 0L
        response.newBuilder().request(request).build()
    }

    private fun local(request: Request, bytes: ByteArray): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Offline map")
            .header("Cache-Control", "no-store").code(if (bytes.isEmpty()) 204 else 200)
            .body(bytes.toResponseBody(vectorType)).build()
}
