package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/** Asks a service the smallest question that shows whether the stored key works. */
class ProviderKeyCheck internal constructor(
    private val http: ProviderHttp,
    private val keys: ApiKeys,
    private val google: GoogleRoutesClient,
    private val amap: AmapClient,
    private val mapboxUrl: HttpUrl = "https://api.mapbox.com/".toHttpUrl(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Returns when the key works and otherwise throws what is wrong with it or with the connection. */
    suspend fun check(service: KeyService): Unit = withContext(dispatcher) {
        when (service) {
            KeyService.GOOGLE -> google.checkKey()
            KeyService.AMAP -> amap.checkKey()
            KeyService.MAPBOX -> checkMapboxToken()
            KeyService.OWN_SERVER -> error("The user's own server is no provider")
        }
    }

    private suspend fun checkMapboxToken() {
        val token = keys.key(KeyService.MAPBOX) ?: throw ApiException.KeyMissing(KeyService.MAPBOX)
        val url = mapboxUrl.newBuilder()
            .addPathSegments("tokens/v2")
            .addQueryParameter("access_token", token.value)
            .build()
        val answer = http.json(Request.Builder().url(url).get().build(), TIMEOUT_MILLIS) { status, _ ->
            when (status) {
                401, 403 -> ApiException.KeyRejected(KeyService.MAPBOX, KeyProblem.INVALID)
                429 -> ApiException.RateLimited()
                else -> ApiException.UpstreamUnavailable()
            }
        }.requireObject()
        if (answer["code"].stringOrNull() != MAPBOX_TOKEN_VALID) {
            throw ApiException.KeyRejected(KeyService.MAPBOX, KeyProblem.INVALID)
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 8_000L
        const val MAPBOX_TOKEN_VALID = "TokenValid"
    }
}
