package cn.anitabi.navigator.data.images

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** The client pictures are fetched with, against a server on this computer that answers for every picture host. */
class AppImageHttpClientTest {
    private val server = MockWebServer()
    private lateinit var client: OkHttpClient

    @Before fun answerForEveryPictureHost() {
        val names = HeldCertificate.Builder().apply { AnitabiImageReference.hosts.forEach(::addSubjectAlternativeName) }.build()
        val tls = HandshakeCertificates.Builder().heldCertificate(names).addTrustedCertificate(names.certificate).build()
        server.useHttps(tls.sslSocketFactory(), false)
        server.start()
        client = createAppImageHttpClient().newBuilder()
            .sslSocketFactory(tls.sslSocketFactory(), tls.trustManager)
            .dns { listOf(InetAddress.getLoopbackAddress()) }
            .socketFactory(SocketsTo(server.port))
            .build()
    }

    @After fun stop() = server.shutdown()

    @Test fun aCoverIsAskedForWithoutAnythingPrivate() {
        COVERS.forEach { cover ->
            server.enqueue(MockResponse().setBody("SYNTHETIC"))
            val request = Request.Builder().url(cover).header("Authorization", "TEST_ONLY").header("Cookie", "TEST_ONLY=1").build()
            client.newCall(request).execute().use { assertEquals(200, it.code) }
            val asked = server.takeRequest()
            assertEquals(cover, asked.requestUrl.toString())
            listOf("Authorization", "Cookie").forEach { assertNull(asked.getHeader(it)) }
        }
    }

    @Test fun noPictureHostCanSendTheAppAnywhereElse() {
        (COVERS + "https://image.anitabi.cn/points/17/synthetic.jpg?plan=h160").forEach { picture ->
            listOf("https://denied.invalid/never.jpg", picture.replace("https://", "http://")).forEach { elsewhere ->
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere))
                val before = server.requestCount
                val refused = assertThrows(IOException::class.java) { client.newCall(Request.Builder().url(picture).build()).execute() }
                assertEquals("Image redirect is unavailable", refused.message)
                assertEquals(1, server.requestCount - before)
            }
        }
    }

    /** Connects to the server of the test wherever the client wants to go. */
    private class SocketsTo(private val serverPort: Int) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)
            override fun connect(endpoint: SocketAddress?, timeout: Int) =
                super.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), serverPort), timeout)
        }

        override fun createSocket(host: String?, port: Int): Socket = unsupported()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = unsupported()
        override fun createSocket(host: InetAddress?, port: Int): Socket = unsupported()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = unsupported()
        private fun unsupported(): Nothing = error("The client only asks for sockets that are not connected yet")
    }

    private companion object {
        val COVERS = listOf(
            "https://bgm-api.anitabi.cn/pic/cover/c/0a/1b/17_Synth.jpg",
            "https://lain.bgm.tv/pic/cover/c/0a/1b/17_Synth.jpg",
        )
    }
}
