package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.data.network.UserAgentInterceptor
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteServerHttpClientTest {
    private val agent = UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org")
    private val limits = mutableListOf<Int>()

    /** Notes how long the client would wait for an answer, and asks nobody. */
    private fun watched() = OkHttpClient.Builder().addInterceptor { chain ->
        limits += chain.readTimeoutMillis()
        throw SocketTimeoutException()
    }

    @Test
    fun `both servers get the time Transitous may take them`() = runBlocking {
        val request = Request.Builder().url("https://routes.example.org/").build()
        for (client in listOf(createRouteServerHttpClient(agent, Json, watched()), createOwnServerHttpClient(agent, Json, watched()))) {
            runCatching { client.reach(request) { _, _, _ -> error("Nobody was asked") } }
        }

        assertEquals(2, limits.size)
        // 12 seconds for the ride and 5 for the second question, as in backend/src/transitous/routes.ts.
        assertTrue("$limits", limits.all { it > 17_000 })
    }
}
