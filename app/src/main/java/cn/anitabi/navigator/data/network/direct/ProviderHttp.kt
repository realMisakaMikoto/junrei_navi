package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request

/** How long the answer to one request may stay silent. */
private class SilenceLimit(val millis: Int)

/** One question to a provider, with a single time limit from the first byte to the last. */
internal class ProviderHttp(private val client: ApiHttpClient) {
    suspend fun json(
        request: Request,
        timeoutMillis: Long,
        onError: (status: Int, body: String) -> ApiException,
    ): JsonElement = ask(request, timeoutMillis) { limited ->
        client.execute(limited, JsonElement.serializer(), errorMapper = { status, body, _ -> onError(status, body) })
    }

    /** Returns when the provider has answered with a success; what it sent does not matter. */
    suspend fun reach(request: Request, timeoutMillis: Long, onError: (status: Int) -> ApiException): Unit =
        ask(request, timeoutMillis) { limited -> client.reach(limited) { status, _, _ -> onError(status) } }

    private suspend fun <T : Any> ask(
        request: Request,
        timeoutMillis: Long,
        send: suspend (Request) -> T,
    ): T = withTimeoutOrNull(timeoutMillis) {
        // OkHttp only looks whether a connection is dead after its own limit has passed. Left to the
        // limit above, a connection that a network change cut off would be used for every later request.
        val limit = SilenceLimit((timeoutMillis - SILENCE_MARGIN_MILLIS).coerceAtLeast(1).toInt())
        send(request.newBuilder().tag(SilenceLimit::class.java, limit).build())
    } ?: throw ApiException.Network(InterruptedIOException("No answer in time"))

    companion object {
        private const val CONNECT_TIMEOUT_SECONDS = 8L

        private const val SILENCE_MARGIN_MILLIS = 250L

        /** Google says why it refuses a key in a long answer. */
        private const val MAX_ERROR_BODY_LENGTH = 4_000

        fun create(
            userAgent: UserAgentInterceptor,
            builder: OkHttpClient.Builder = OkHttpClient.Builder(),
        ): ProviderHttp = ProviderHttp(
            ApiHttpClient(
                userAgentInterceptor = userAgent,
                // These requests carry the user's keys, so they go to the named host and nowhere else.
                clientBuilder = builder
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .addInterceptor { chain ->
                        val limit = chain.request().tag(SilenceLimit::class.java)
                        (limit?.let { chain.withReadTimeout(it.millis, TimeUnit.MILLISECONDS) } ?: chain).proceed(chain.request())
                    },
                maxErrorBodyLength = MAX_ERROR_BODY_LENGTH,
            ),
        )
    }
}
