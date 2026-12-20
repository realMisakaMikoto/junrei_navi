package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.security.ApiKey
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

    /**
     * Mapbox says that a token is good even when it may not open a map, so one page of letters and one
     * tile are asked for as well. Without its letters a map would hold back the app's own places too.
     */
    private suspend fun checkMapboxToken() {
        val token = keys.key(KeyService.MAPBOX) ?: throw ApiException.KeyMissing(KeyService.MAPBOX)
        val answer = http.json(mapbox("tokens/v2", token), TIMEOUT_MILLIS) { status, _ ->
            mapboxFailure(status, KeyProblem.INVALID)
        }.requireObject()
        if (answer["code"].stringOrNull() != MAPBOX_TOKEN_VALID) {
            throw ApiException.KeyRejected(KeyService.MAPBOX, KeyProblem.INVALID)
        }
        for (path in listOf(MAPBOX_LETTERS, MAPBOX_TILE)) {
            http.reach(mapbox(path, token), TIMEOUT_MILLIS) { status -> mapboxFailure(status, KeyProblem.NOT_ENABLED) }
        }
    }

    private fun mapbox(path: String, token: ApiKey): Request = Request.Builder()
        .url(mapboxUrl.newBuilder().addPathSegments(path).addQueryParameter("access_token", token.value).build())
        .get()
        .build()

    private fun mapboxFailure(status: Int, refused: KeyProblem): ApiException = when (status) {
        401, 403 -> ApiException.KeyRejected(KeyService.MAPBOX, refused)
        429 -> ApiException.RateLimited()
        else -> ApiException.UpstreamUnavailable()
    }

    private companion object {
        const val TIMEOUT_MILLIS = 8_000L
        const val MAPBOX_TOKEN_VALID = "TokenValid"

        // The same letters and tiles the map styles in assets/map use.
        const val MAPBOX_LETTERS = "fonts/v1/mapbox/DIN Pro Medium,Arial Unicode MS Regular/0-255.pbf"
        const val MAPBOX_TILE = "v4/mapbox.mapbox-streets-v8/0/0/0.vector.pbf"
    }
}
