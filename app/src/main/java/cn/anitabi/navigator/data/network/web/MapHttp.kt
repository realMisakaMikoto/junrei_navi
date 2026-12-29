package cn.anitabi.navigator.data.network.web

import android.content.SharedPreferences
import androidx.core.content.edit
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import cn.anitabi.navigator.data.network.direct.StartLimiter
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The exception must not include a URL, a response or a decoding exception containing map data. */
internal class MapFailure(
    val kind: Kind = Kind.CHANGED,
    val transientConnection: Boolean = false,
    val detail: Detail? = null,
) : Exception(kind.name) {
    enum class Kind { CHECK, REFUSED, UNAVAILABLE, CHANGED, NO_ROUTE, PAUSED }
    enum class Detail { TIMEOUT, CONNECTION, DAILY_LIMIT }
}

private fun IOException.connectionFailure() = MapFailure(
    MapFailure.Kind.UNAVAILABLE,
    transientConnection = this is SocketTimeoutException || this is SocketException || this is EOFException,
    detail = if (this is SocketTimeoutException) MapFailure.Detail.TIMEOUT else MapFailure.Detail.CONNECTION,
)

internal fun changed(): Nothing = throw MapFailure()
internal fun unavailable(): Nothing = throw MapFailure(MapFailure.Kind.UNAVAILABLE)
internal fun timedOut(): Nothing = throw MapFailure(MapFailure.Kind.UNAVAILABLE, detail = MapFailure.Detail.TIMEOUT)

internal fun interface MapTransport {
    suspend fun get(url: HttpUrl): String
}

/** Separate from all authenticated clients. No redirects, retries, shared cache or forwarded headers. */
internal class MapHttp(
    userAgent: UserAgentInterceptor,
    private val host: String,
    private val maxBytes: Long,
    private val isJson: Boolean,
    builder: OkHttpClient.Builder = OkHttpClient.Builder(),
) : MapTransport {
    private val client = builder
        .addInterceptor(userAgent)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    override suspend fun get(url: HttpUrl): String {
        require(url.isHttps && url.host == host && url.port == 443 && url.username.isEmpty() && url.password.isEmpty())
        val request = Request.Builder().url(url).header("Accept", if (isJson) "application/json" else "*/*").build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e.connectionFailure()))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        Result.success(response.use { read(it) })
                    } catch (failure: MapFailure) {
                        Result.failure(failure)
                    } catch (error: IOException) {
                        Result.failure(error.connectionFailure())
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    private fun read(response: Response): String {
        when (response.code) {
            in 300..399, 401, 429 -> throw MapFailure(MapFailure.Kind.REFUSED)
            403 -> if (!isJson) throw MapFailure(MapFailure.Kind.REFUSED)
            in 200..299 -> Unit
            else -> unavailable()
        }
        val body = response.body
        if (body.contentLength() > maxBytes) changed()
        // OkHttp has already removed transparent compression here. Don't allocate an unbounded String.
        val source = body.source()
        if (source.request(maxBytes + 1)) changed()
        val text = source.readUtf8().trimStart('\uFEFF')
        if (isJson) {
            val type = body.contentType()
            if (response.code == 403 || type?.subtype == "html") {
                if (requiresVerification(text)) throw MapFailure(MapFailure.Kind.CHECK)
                throw MapFailure(MapFailure.Kind.REFUSED)
            }
            if (type?.type !in setOf("application", "text") || type?.subtype !in JSON_TYPES) {
                if (requiresVerification(text)) throw MapFailure(MapFailure.Kind.CHECK)
                throw MapFailure(MapFailure.Kind.REFUSED)
            }
        }
        return text
    }

    private fun requiresVerification(text: String): Boolean {
        val prefix = text.trimStart().take(8192)
        if (prefix.startsWith("<")) return looksLikeVerification(prefix)
        if (!prefix.startsWith("{")) return false
        val result = try {
            (Json.parseToJsonElement(text) as? JsonObject)?.get("result") as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        return (result?.get("anti_session") as? JsonObject)?.get("need_recaptcha") == JsonPrimitive(true)
    }

    private companion object {
        val JSON_TYPES = setOf("javascript", "x-javascript", "json")
    }
}

internal fun looksLikeVerification(page: String) =
    page.contains("安全验证") || page.contains("验证码") || page.contains("captcha", ignoreCase = true)

/** Per-source starts in a rolling second, local UTC-day quota and independent backoff. */
internal class MapLimit(
    startsPerSecond: Int,
    private val daily: Int,
    private val now: () -> Long = System::currentTimeMillis,
    private val starts: StartLimiter = StartLimiter(startsPerSecond),
    private val usage: SharedPreferences? = null,
) {
    // Keep only aggregate counts and a cooldown, never terms, stop names or coordinates.
    private var day = usage?.getLong("day", -1L) ?: -1L
    private var used = usage?.getInt("starts", 0) ?: 0
    private var pausedUntil = usage?.getLong("until", 0L) ?: 0L
    private var errors = 0
    private var refusalMillis = FIRST_REFUSAL

    @Synchronized
    private fun checkAvailable(take: Boolean) {
        val time = now()
        val today = time / DAY
        if (today > day) {
            day = today
            used = 0
        }
        if (used >= daily) throw MapFailure(MapFailure.Kind.PAUSED, detail = MapFailure.Detail.DAILY_LIMIT)
        if (time < pausedUntil) throw MapFailure(MapFailure.Kind.PAUSED)
        if (take) {
            used++
            usage?.edit {
                putLong("day", day)
                putInt("starts", used)
            }
        }
    }

    suspend fun <T : Any> run(timeoutMillis: Long, request: suspend () -> T): T {
        checkAvailable(false)
        try {
            val answer = withTimeoutOrNull(timeoutMillis) {
                starts.awaitTurn()
                currentCoroutineContext().ensureActive()
                checkAvailable(true)
                request()
            } ?: timedOut()
            record(null)
            return answer
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: MapFailure) {
            record(failure.kind)
            throw failure
        } catch (_: IllegalArgumentException) {
            record(MapFailure.Kind.CHANGED)
            changed()
        }
    }

    @Synchronized
    private fun record(reason: MapFailure.Kind?) {
        val time = now()
        if (time < pausedUntil) return
        when (reason) {
            null, MapFailure.Kind.NO_ROUTE -> {
                errors = 0
                refusalMillis = FIRST_REFUSAL
            }
            MapFailure.Kind.CHECK, MapFailure.Kind.PAUSED -> Unit
            MapFailure.Kind.REFUSED -> {
                pausedUntil = time + refusalMillis
                usage?.edit { putLong("until", pausedUntil) }
                refusalMillis = (refusalMillis * 2).coerceAtMost(DAY)
            }
            else -> if (++errors >= 3) {
                errors = 0
                pausedUntil = time + 5 * 60_000L
                usage?.edit { putLong("until", pausedUntil) }
            }
        }
    }

    private companion object {
        const val DAY = 86_400_000L
        const val FIRST_REFUSAL = 30 * 60_000L
    }
}
