package cn.anitabi.navigator.ui.map

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class NetworkHoldTest {
    private val server = MockWebServer()
    private val hold = NetworkHold(isOnline = false)
    private val client = OkHttpClient.Builder()
        .addInterceptor(LocalTileServer.interceptor).addInterceptor(hold).build()

    @Before fun start() = server.start()

    @After fun stop() {
        client.dispatcher.cancelAll()
        server.shutdown()
    }

    @Test fun aRequestMadeOfflineIsSentOnceTheNetworkIsBack() {
        server.enqueue(MockResponse().setBody("tile"))
        val answer = request(server.url("/1/0/0.pbf").toString()).second
        assertNull("Nothing is sent offline", server.takeRequest(300, TimeUnit.MILLISECONDS))
        assertFalse("It waits and does not fail", answer.isDone)
        hold.setOnline(true)
        assertEquals(200, answer.get(5, TimeUnit.SECONDS))
    }

    @Test fun aRequestThatIsNoLongerWantedEndsWhileOffline() {
        val (call, answer) = request(server.url("/1/0/0.pbf").toString())
        Thread.sleep(50)
        call.cancel()
        val failure = runCatching { answer.get(5, TimeUnit.SECONDS) }.exceptionOrNull()
        assertTrue("$failure", failure is ExecutionException && failure.cause is IOException)
        assertEquals(0, server.requestCount)
    }

    @Test fun theAppsOwnTilesNeedNoNetwork() {
        // As many as OkHttp sends to one host at a time are already waiting.
        repeat(client.dispatcher.maxRequestsPerHost) { request(server.url("/1/0/$it.pbf").toString()) }
        val id = LocalTileServer.register({ _, _, _ -> byteArrayOf(1) })
        try {
            val url = LocalTileServer.urlTemplate(id).replace("{z}", "1").replace("{x}", "0").replace("{y}", "0")
            assertEquals(200, request(url).second.get(5, TimeUnit.SECONDS))
        } finally {
            LocalTileServer.unregister(id)
        }
    }

    private fun request(url: String): Pair<Call, CompletableFuture<Int>> {
        val answer = CompletableFuture<Int>()
        val call = client.newCall(Request.Builder().url(url).build())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { answer.completeExceptionally(e) }
            override fun onResponse(call: Call, response: Response) { response.use { answer.complete(it.code) } }
        })
        return call to answer
    }
}
