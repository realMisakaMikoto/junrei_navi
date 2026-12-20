package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.rules.ExternalResource

// None of these is a real key.
internal const val TEST_KEY_FOR_AMAP = "0000000000000000000000000000amap"
internal const val TEST_GOOGLE_KEY = "test-only-google-key"
internal const val TEST_MAPBOX_TOKEN = "pk.test-only-mapbox-token"
internal const val TEST_USER_AGENT = "AnitabiNavigator/test (https://example.org)"
internal val TEST_NOW: Instant = Instant.parse("2026-12-15T01:00:00Z")

internal class FakeKeys(vararg keys: Pair<KeyService, String>) : ApiKeys {
    override val keys = MutableStateFlow(keys.associate { (service, text) -> service to ApiKey(text) })

    companion object {
        fun all() = FakeKeys(
            KeyService.AMAP to TEST_KEY_FOR_AMAP,
            KeyService.GOOGLE to TEST_GOOGLE_KEY,
            KeyService.MAPBOX to TEST_MAPBOX_TOKEN,
        )
    }
}

internal class MemoryUsageStore : UsageStore {
    private val lines = ConcurrentHashMap<UsageCounter, String>()
    @Volatile var canWrite = true

    override fun read(counter: UsageCounter): String? = lines[counter]
    override fun write(counter: UsageCounter, value: String): Boolean = canWrite.also { if (it) lines[counter] = value }
}

/** A web server that answers with [answer] and keeps every request it was sent. */
internal class FakeProvider : ExternalResource() {
    private val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile var answer: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(500) }

    val url: HttpUrl get() = server.url("/")
    val http: ProviderHttp = ProviderHttp.create(UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org"))

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return answer(request)
            }
        }
        server.start()
    }

    override fun after() = server.shutdown()

    fun urls(path: String): List<HttpUrl> = requests.mapNotNull { it.requestUrl }.filter { it.encodedPath == path }
}

internal fun json(body: String, status: Int = 200): MockResponse =
    MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

internal fun HttpUrl.query(name: String): String? = queryParameter(name)

/** Places in the sea of numbers only; nobody's journey. */
internal fun syntheticPlaces(count: Int): List<GeoPoint> =
    List(count) { index -> GeoPoint(30 + index / 10_000.0, 110 + index / 10_000.0) }
