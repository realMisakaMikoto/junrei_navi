package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/**
 * How long a route server may stay silent. It gives Transitous 12 seconds for a ride and 5 more for
 * a second question, and an answer nobody waits for any longer has still used up the day's allowance.
 */
private const val SILENCE_LIMIT_SECONDS = 20L

/** Speaks to a server that has to ask somebody else for the route before it can answer. */
fun createRouteServerHttpClient(
    userAgentInterceptor: UserAgentInterceptor,
    json: Json,
    builder: OkHttpClient.Builder = OkHttpClient.Builder(),
): ApiHttpClient = ApiHttpClient(
    userAgentInterceptor = userAgentInterceptor,
    json = json,
    clientBuilder = builder.readTimeout(SILENCE_LIMIT_SECONDS, TimeUnit.SECONDS),
)
