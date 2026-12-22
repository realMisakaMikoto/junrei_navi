package cn.anitabi.navigator.data.network

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.security.KeyService
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer

class UserAgentInterceptor(
    appName: String,
    appVersion: String,
    contact: String,
) : Interceptor {
    val value: String = buildUserAgent(appName, appVersion, contact)

    override fun intercept(chain: Interceptor.Chain): Response = chain.proceed(
        chain.request().newBuilder().header("User-Agent", value).build(),
    )

    companion object {
        fun buildUserAgent(appName: String, appVersion: String, contact: String): String {
            require(appName.isNotBlank()) { "App name is required for User-Agent" }
            require(appVersion.isNotBlank()) { "App version is required for User-Agent" }
            require(contact.startsWith("https://") || contact.startsWith("mailto:")) {
                "Contact must be an HTTPS URL or mailto address"
            }
            return "$appName/$appVersion ($contact)"
        }
    }
}

class ApiHttpClient(
    userAgentInterceptor: UserAgentInterceptor,
    private val json: Json = defaultJson,
    clientBuilder: OkHttpClient.Builder = OkHttpClient.Builder(),
    private val maxErrorBodyLength: Int = MAX_ERROR_BODY_LENGTH,
) {
    private val client = clientBuilder
        .retryOnConnectionFailure(false)
        .addInterceptor(userAgentInterceptor)
        .build()

    suspend fun <T> execute(
        request: Request,
        deserializer: DeserializationStrategy<T>,
        errorMapper: (status: Int, body: String, retryAfter: String?) -> ApiException =
            { status, body, _ -> ApiException.fromStatus(status, body) },
        observer: ApiHttpObserver? = null,
    ): T {
        val response = answer(request, errorMapper, observer)
        observer.notifySafely { onParseStarted() }
        return try {
            json.decodeFromString(deserializer, response.body).also {
                observer.notifySafely { onParseCompleted(success = true) }
            }
        } catch (exception: Exception) {
            observer.notifySafely { onParseCompleted(success = false) }
            throw ApiException.InvalidResponse(exception)
        }
    }

    /** Returns when the answer is a good one, whatever is in it. */
    suspend fun reach(request: Request, errorMapper: (status: Int, body: String, retryAfter: String?) -> ApiException) {
        answer(request, errorMapper, observer = null)
    }

    private suspend fun answer(
        request: Request,
        errorMapper: (status: Int, body: String, retryAfter: String?) -> ApiException,
        observer: ApiHttpObserver?,
    ): HttpResponseBody {
        val response = try {
            client.newCall(request).awaitBody(observer)
        } catch (exception: IOException) {
            throw ApiException.Network(exception)
        }
        if (response.status in 200..299) return response
        throw errorMapper(response.status, response.body.take(maxErrorBodyLength), response.retryAfter)
    }

    private suspend fun Call.awaitBody(observer: ApiHttpObserver?): HttpResponseBody = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        observer.notifySafely {
                            onResponse(it.code, fromCache = it.cacheResponse != null && it.networkResponse == null)
                        }
                        val body = it.body.readObservedString(observer)
                        observer.notifySafely { onBodyCompleted() }
                        continuation.resume(
                            HttpResponseBody(
                                status = it.code,
                                retryAfter = it.header("Retry-After"),
                                body = body,
                            ),
                        )
                    }
                } catch (exception: IOException) {
                    continuation.resumeWith(Result.failure(exception))
                }
            }
        })
    }

    companion object {
        private const val MAX_ERROR_BODY_LENGTH = 500

        @OptIn(ExperimentalSerializationApi::class)
        val defaultJson = Json {
            // Otherwise the exception for an answer that cannot be read quotes it, places and all.
            exceptionsWithDebugInfo = false
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }
    }
}

/** Opt-in scalar observation only; never exposes requests, headers, URLs or response contents. */
interface ApiHttpObserver {
    fun onResponse(statusCode: Int, fromCache: Boolean)
    /** Bytes consumed from the response body after OkHttp's transparent decompression, when any. */
    fun onBodyBytes(count: Long)
    fun onBodyCompleted()
    fun onParseStarted()
    fun onParseCompleted(success: Boolean)
}

private fun ResponseBody.readObservedString(observer: ApiHttpObserver?): String {
    if (observer == null) return string()
    val original = this
    val observed = object : ResponseBody() {
        private val counted = object : ForwardingSource(original.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount).also { count ->
                if (count > 0) observer.notifySafely { onBodyBytes(count) }
            }
        }.buffer()
        override fun contentType() = original.contentType()
        override fun contentLength() = original.contentLength()
        override fun source(): BufferedSource = counted
    }
    return observed.string()
}

private inline fun ApiHttpObserver?.notifySafely(block: ApiHttpObserver.() -> Unit) {
    if (this != null) try { block() } catch (_: Exception) { /* Diagnostics never change request behavior. */ }
}

private data class HttpResponseBody(
    val status: Int,
    val retryAfter: String?,
    val body: String,
)

/** Why a service turns a key down, in terms of what can be changed in its console. */
enum class KeyProblem {
    /** Unknown, mistyped, expired or deleted. */
    INVALID,

    /** The key asks for signed requests, which need a second secret that this app does not take. */
    SIGNATURE,

    /** Made for another kind of client, such as an Android SDK key used for web requests. */
    WRONG_KIND,

    /** The service this app uses is switched off for the key or its project. */
    NOT_ENABLED,

    /** Limited to addresses, sites or apps that this phone is not one of. */
    RESTRICTED,

    /** The account behind it has no billing set up. */
    BILLING,
}

/** What keeps the user's own server from answering, in terms of what its owner can look at. */
enum class OwnServerProblem {
    /** Nothing answers at the address. */
    UNREACHABLE,

    /** Something answers, but it is not a server of this app or it is out of order. */
    NOT_WORKING,

    /** It has no key for the provider. */
    PROVIDER_OFF,

    /** The provider turned it down or did not answer it. */
    UPSTREAM,

    /** It reached the limit it was set up with. */
    QUOTA,
}

/** Who put an end to the requests once an allowance was used up. */
enum class QuotaStop {
    /** The service, or the official server, turned the request down. */
    REFUSED,

    /** This phone counts what it asks with the user's key, and stops by itself. */
    OWN_COUNT,

    /** This phone could not write its count down. What it does not count might cost the user money. */
    NOT_COUNTED,
}

sealed class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotFound : ApiException("Resource not found")
    class RateLimited(val retryAfterMillis: Long? = null) : ApiException("API rate limit reached")
    class Server(val status: Int) : ApiException("API server error $status")
    class Http(val status: Int) : ApiException("HTTP $status")
    class InvalidCredentials : ApiException("API credentials were rejected")
    class Forbidden : ApiException("API access was forbidden")
    class Network(cause: IOException) : ApiException("Network request failed", cause)
    class InvalidResponse(cause: Throwable) : ApiException("API response could not be parsed", cause)
    class Unauthenticated(cause: Throwable? = null) : ApiException("Authentication failed", cause)
    class InvalidArgument : ApiException("The request is invalid")
    class NoRoute : ApiException("No route is available")

    /**
     * Nothing more is asked for the time being. [provider] is set when it answers to the user's own
     * key; without one it was the official server's allowance. [asked] is who was to answer either
     * way, and null when it may have been one of several.
     */
    class QuotaExhausted(
        val provider: MapProvider? = null,
        val stop: QuotaStop = QuotaStop.REFUSED,
        val asked: MapProvider? = provider,
    ) : ApiException(if (stop == QuotaStop.NOT_COUNTED) "The usage could not be counted" else "The routing quota is exhausted")

    /** The user has not given a key for a service that answers only to one. */
    class KeyMissing(val service: KeyService) : ApiException("No key is set for $service")

    /** The service knows the key and refuses it. [problem] says what its owner can change. */
    class KeyRejected(val service: KeyService, val problem: KeyProblem) : ApiException("$service refused the key: $problem")
    class UpstreamUnavailable : ApiException("The routing provider is unavailable")
    class BackendUnavailable : ApiException("The routing backend is unavailable")

    /** A server that has no key for the provider the route needs. */
    class ProviderDisabled : ApiException("The server has no key for the provider")

    /** The user's own server did not give a route; [provider] is the one the route needed. */
    class OwnServer(val problem: OwnServerProblem, val provider: MapProvider? = null, cause: Throwable? = null) :
        ApiException("The user's own server failed: $problem", cause)
    class MixedMapProviders : ApiException("All journey locations must use the same map provider")
    class MixedTransitRegions : ApiException("Japanese and non-Japanese transit locations cannot be mixed")
    class RegionUnresolved : ApiException("The map region could not be resolved safely")
    class RegionDataOutdated : ApiException("The approved region data must be updated")
    class ClientUpgradeRequired : ApiException("A newer app version is required")

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun fromStatus(status: Int, body: String): ApiException = when {
            status == 401 -> InvalidCredentials()
            status == 403 -> Forbidden()
            status == 404 -> NotFound()
            status == 429 -> RateLimited()
            status >= 500 -> Server(status)
            else -> Http(status)
        }
    }
}
