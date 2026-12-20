package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProviderKeyCheckTest {
    @get:Rule internal val provider = FakeProvider()

    private val usage = ProviderUsageMeter(MemoryUsageStore()) { TEST_NOW }

    private fun check(service: KeyService, keys: FakeKeys = FakeKeys.all()) = runBlocking {
        ProviderKeyCheck(
            http = provider.http,
            keys = keys,
            google = GoogleRoutesClient(provider.http, keys, usage, GoogleOptions(baseUrl = provider.url)),
            amap = AmapClient(provider.http, keys, AmapOptions(baseUrl = provider.url)),
            mapboxUrl = provider.url,
        ).check(service)
    }

    @Test
    fun `each check asks one small question about a fixed place`() {
        provider.answer = { request ->
            when (request.requestUrl?.encodedPath) {
                "/v3/assistant/coordinate/convert" -> amapConversion(request)
                "/tokens/v2" -> json("""{"code":"TokenValid"}""")
                MAPBOX_TILE -> MockResponse().setBody("not JSON")
                else -> json("""{"routes":[{"legs":[{}]}]}""")
            }
        }
        PROVIDERS.forEach { check(it) }

        assertEquals("three questions about the Mapbox token, one about each other key", 5, provider.requests.size)
        assertEquals("116.397,39.909", provider.urls("/v3/assistant/coordinate/convert").single().query("locations"))
        assertEquals(TEST_MAPBOX_TOKEN, provider.urls("/tokens/v2").single().query("access_token"))
        assertEquals(TEST_MAPBOX_TOKEN, provider.urls(MAPBOX_TILE).single().query("access_token"))
        assertEquals("the check counts like any route", 1, usage.used(UsageCounter.GOOGLE_ROUTES))
    }

    @Test
    fun `a token Mapbox does not accept is refused whichever way Mapbox says so`() {
        for (answer in listOf(json("""{"code":"TokenInvalid"}"""), json("""{"message":"Not Authorized"}""", 401))) {
            provider.answer = { answer }
            val failure = assertThrows(ApiException.KeyRejected::class.java) { check(KeyService.MAPBOX) }
            assertEquals(KeyService.MAPBOX to KeyProblem.INVALID, failure.service to failure.problem)
        }
        provider.answer = { json("{}", 500) }
        assertThrows(ApiException.UpstreamUnavailable::class.java) { check(KeyService.MAPBOX) }
    }

    @Test
    fun `a good token that may not open the map is refused`() {
        for (closed in listOf("/fonts/", "/v4/")) {
            provider.answer = { request ->
                if (request.requestUrl?.encodedPath.orEmpty().startsWith(closed)) json("{}", 403) else json("""{"code":"TokenValid"}""")
            }
            val failure = assertThrows(ApiException.KeyRejected::class.java) { check(KeyService.MAPBOX) }
            assertEquals(KeyService.MAPBOX to KeyProblem.NOT_ENABLED, failure.service to failure.problem)
        }
    }

    @Test
    fun `without a key there is nothing to check`() {
        PROVIDERS.forEach { service ->
            val failure = assertThrows(ApiException.KeyMissing::class.java) { check(service, FakeKeys()) }
            assertEquals(service, failure.service)
        }
        assertTrue(provider.requests.isEmpty())
    }

    private companion object {
        /** A user's own server is asked by its own client and not by this check. */
        val PROVIDERS = KeyService.entries - KeyService.OWN_SERVER
        const val MAPBOX_TILE = "/v4/mapbox.mapbox-streets-v8/0/0/0.vector.pbf"
    }
}
