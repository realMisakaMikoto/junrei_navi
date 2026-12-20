package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProviderHttpTest {
    private val server = MockWebServer()
    private lateinit var relay: Relay

    // Google answers over HTTP/2, where all requests share one connection.
    private val http = ProviderHttp.create(
        UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org"),
        OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)),
    )

    @Before
    fun start() {
        server.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = json("{}")
        }
        server.start()
        relay = Relay(server.port)
    }

    @After
    fun stop() {
        relay.close()
        server.shutdown()
    }

    private fun ask() = runBlocking {
        val request = Request.Builder().url("http://127.0.0.1:${relay.port}/").build()
        http.json(request, timeoutMillis = 1_000) { status, _ -> ApiException.Http(status) }
    }

    @Test
    fun `a connection that went silent is given up after one request`() {
        ask()
        ask()
        assertEquals(1, relay.connections)

        relay.silence()
        val failure = assertThrows(ApiException.Network::class.java) { ask() }
        assertTrue("${failure.cause}", failure.cause is SocketTimeoutException)

        // OkHttp gives the silent connection one second to answer a ping before it drops it.
        Thread.sleep(1_200)
        ask()
        assertEquals(2, relay.connections)
    }

    /** Passes bytes on, until the connections it has at that moment are told to swallow them. */
    private class Relay(private val target: Int) : Closeable {
        private class Line(val ends: List<Socket>) { @Volatile var silent = false }

        private val door = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        private val lines = CopyOnWriteArrayList<Line>()
        val port: Int get() = door.localPort
        val connections: Int get() = lines.size

        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val near = door.accept()
                        val far = Socket("127.0.0.1", target)
                        val line = Line(listOf(near, far)).also(lines::add)
                        pass(line, near.getInputStream(), far.getOutputStream())
                        pass(line, far.getInputStream(), near.getOutputStream())
                    }
                }
            }
        }

        fun silence() = lines.forEach { it.silent = true }

        private fun pass(line: Line, from: InputStream, to: OutputStream) = thread(isDaemon = true) {
            runCatching {
                val buffer = ByteArray(8_192)
                while (true) {
                    val count = from.read(buffer)
                    if (count < 0) break
                    if (!line.silent) { to.write(buffer, 0, count); to.flush() }
                }
            }
        }

        override fun close() {
            door.close()
            lines.flatMap(Line::ends).forEach { runCatching(it::close) }
        }
    }
}
