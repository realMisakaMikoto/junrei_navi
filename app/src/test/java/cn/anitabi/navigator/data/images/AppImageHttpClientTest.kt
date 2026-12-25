package cn.anitabi.navigator.data.images

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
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
    private val outOfReach = mutableSetOf<String>()
    @Volatile private var silenceMillis = 0L
    @Volatile private var now = 0L

    @Before fun answerForEveryPictureHost() {
        val names = HeldCertificate.Builder().apply { AnitabiImageReference.hosts.forEach(::addSubjectAlternativeName) }.build()
        val tls = HandshakeCertificates.Builder().heldCertificate(names).addTrustedCertificate(names.certificate).build()
        server.useHttps(tls.sslSocketFactory(), false)
        server.start()
        client = createAppImageHttpClient(nowMillis = { now }).newBuilder()
            .sslSocketFactory(tls.sslSocketFactory(), tls.trustManager)
            .dns { host -> if (host in outOfReach) givenUp(host) else listOf(InetAddress.getLoopbackAddress()) }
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
            assertEquals("Bangumi is asked for its own covers", AT_BANGUMI, asked.requestUrl.toString())
            listOf("Authorization", "Cookie").forEach { assertNull(asked.getHeader(it)) }
        }
    }

    @Test fun whatBangumiDoesNotGiveComesFromTheCopy() {
        repeat(2) {
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody("SYNTHETIC"))

            assertEquals(200, codeOf(ON_THE_COPY))
            assertEquals("it did answer, so it is asked again", listOf(AT_BANGUMI, ON_THE_COPY), asked(2))
        }
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals("nothing else has the covers it names itself", 404, codeOf(AT_BANGUMI))
    }

    /** As in networks where its host is blocked: waiting for it once is enough for all covers of a list. */
    @Test fun whereBangumiCanNotBeReachedTheCopyIsAskedAtOnceForAWhile() {
        outOfReach += "lain.bgm.tv"
        repeat(3) { server.enqueue(MockResponse().setBody("SYNTHETIC")) }
        assertEquals(200, codeOf(ON_THE_COPY))
        outOfReach.clear()

        now = 9 * 60_000L
        assertEquals(200, codeOf(ON_THE_COPY))
        now = 11 * 60_000L
        assertEquals(200, codeOf(ON_THE_COPY))
        assertEquals(listOf(ON_THE_COPY, ON_THE_COPY, AT_BANGUMI), asked(3))
    }

    @Test fun whatTheCopyRefusesMeanwhileIsAskedForAtBangumi() {
        outOfReach += "lain.bgm.tv"
        server.enqueue(MockResponse().setBody("SYNTHETIC"))
        assertEquals(200, codeOf(ON_THE_COPY))
        outOfReach.clear()

        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setBody("SYNTHETIC"))
        assertEquals("the copy is used up, and Bangumi can be reached again", 200, codeOf(ON_THE_COPY))
        server.enqueue(MockResponse().setBody("SYNTHETIC"))
        assertEquals(200, codeOf(ON_THE_COPY))
        assertEquals("then it goes first again", listOf(ON_THE_COPY, ON_THE_COPY, AT_BANGUMI, AT_BANGUMI), asked(4))
    }

    /** As in a network where Bangumi is blocked, on an afternoon on which the copy is used up. */
    @Test fun aCoverThatNeitherOfThemGivesIsRefusedWhoeverGoesFirst() {
        outOfReach += "lain.bgm.tv"
        silenceMillis = 5_000
        repeat(2) { server.enqueue(MockResponse().setResponseCode(429).setBody("SYNTHETIC")) }

        assertEquals("Bangumi goes first", 429, codeOf(ON_THE_COPY))
        assertEquals("the copy goes first", 429, codeOf(ON_THE_COPY))
        assertEquals("so a lost connection is not what they are taken for", listOf(ON_THE_COPY, ON_THE_COPY), asked(2))
    }

    @Test fun aCoverThatBreaksOffOnTheWayComesFromTheCopy() {
        assertWholeAfterBreakingOff()
        assertEquals(listOf(AT_BANGUMI, ON_THE_COPY), asked(2))
    }

    @Test fun whereTheCopyGoesFirstACoverThatBreaksOffComesFromBangumi() {
        scrollPastACover(afterMillis = 4_000)

        assertWholeAfterBreakingOff()
        assertEquals(listOf(ON_THE_COPY, AT_BANGUMI), asked(2))
    }

    @Test fun beingOfflineOrRefusedByTheCopySaysNothingAboutBangumi() {
        outOfReach += AnitabiImageReference.hosts
        assertThrows(IOException::class.java) { codeOf(ON_THE_COPY) }
        outOfReach -= "bgm-api.anitabi.cn"
        server.enqueue(MockResponse().setResponseCode(429))
        assertEquals("used up for today", 429, codeOf(ON_THE_COPY))
        outOfReach.clear()
        server.enqueue(MockResponse().setBody("SYNTHETIC"))

        assertEquals(200, codeOf(ON_THE_COPY))
        assertEquals(listOf(ON_THE_COPY, AT_BANGUMI), asked(2))
    }

    @Test fun aCoverNobodyWaitsForAnyMoreIsNotAskedForAtTheCopy() {
        scrollPastACover(afterMillis = 2_000)
        assertEquals(1, server.requestCount)

        server.enqueue(MockResponse().setBody("SYNTHETIC"))
        assertEquals(200, codeOf(ON_THE_COPY))
        assertEquals("nobody waited for long, so that says nothing", listOf(AT_BANGUMI), asked(1))
    }

    /** Nobody who scrolls through a list waits until a host is given up. */
    @Test fun afterALongWaitInVainTheNextCoverIsAskedForAtTheCopy() {
        scrollPastACover(afterMillis = 4_000)

        server.enqueue(MockResponse().setBody("SYNTHETIC"))
        assertEquals(200, codeOf(ON_THE_COPY))
        assertEquals(listOf(ON_THE_COPY), asked(1))
    }

    @Test fun aHostGivenUpAfterALongSilenceIsNotWaitedForAgainEvenWhenNobodyWaitsForTheCopy() {
        outOfReach += "lain.bgm.tv"
        silenceMillis = 5_000
        scrollPastACover(afterMillis = 100)
        outOfReach.clear()

        server.enqueue(MockResponse().setBody("SYNTHETIC"))
        assertEquals(200, codeOf(ON_THE_COPY))
        assertEquals(listOf(ON_THE_COPY), asked(1))
    }

    /** As after a tunnel: neither of them answered there, and that says nothing about who does now. */
    @Test fun whereTheCopyGoesFirstAndCanNotBeReachedBangumiIsAskedAfterAll() {
        outOfReach += AnitabiImageReference.hosts
        silenceMillis = 5_000
        assertThrows(IOException::class.java) { codeOf(ON_THE_COPY) }
        outOfReach -= "lain.bgm.tv"
        server.enqueue(MockResponse().setBody("SYNTHETIC"))

        assertEquals(200, codeOf(ON_THE_COPY))
        assertEquals(listOf(AT_BANGUMI), asked(1))
    }

    @Test fun noPictureHostCanSendTheAppAnywhereElse() {
        (COVERS + "https://image.anitabi.cn/points/17/synthetic.jpg?plan=h160").forEach { picture ->
            listOf("https://denied.invalid/never.jpg", picture.replace("https://", "http://")).forEach { elsewhere ->
                val sources = if (picture == ON_THE_COPY) 2 else 1
                repeat(sources) { server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere)) }
                val before = server.requestCount
                val refused = assertThrows(IOException::class.java) { codeOf(picture) }
                assertEquals("Image redirect is unavailable", refused.message)
                assertEquals(sources, server.requestCount - before)
            }
        }
    }

    /** The first one asked loses the connection half way, and the next one has the cover as well. */
    private fun assertWholeAfterBreakingOff() {
        val cover = "SYNTHETIC".repeat(10_000)
        server.enqueue(MockResponse().setBody(cover).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setBody(cover))
        assertEquals(cover, client.newCall(Request.Builder().url(ON_THE_COPY).build()).execute().use { it.body.string() })
    }

    /** Asks for a cover that does not come, and leaves it after [afterMillis]. */
    private fun scrollPastACover(afterMillis: Long) {
        server.enqueue(MockResponse().setHeadersDelay(30, TimeUnit.SECONDS))
        val call = client.newCall(Request.Builder().url(ON_THE_COPY).build())
        val leaving = thread {
            server.takeRequest()
            now += afterMillis
            call.cancel()
        }
        assertThrows(IOException::class.java) { call.execute() }
        leaving.join()
    }

    private fun givenUp(host: String): Nothing {
        now += silenceMillis
        throw UnknownHostException(host)
    }

    private fun codeOf(picture: String): Int = client.newCall(Request.Builder().url(picture).build()).execute().use { it.code }

    private fun asked(count: Int): List<String> = List(count) { server.takeRequest().requestUrl.toString() }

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
        const val ON_THE_COPY = "https://bgm-api.anitabi.cn/pic/cover/c/0a/1b/17_Synth.jpg"
        const val AT_BANGUMI = "https://lain.bgm.tv/pic/cover/c/0a/1b/17_Synth.jpg"
        val COVERS = listOf(ON_THE_COPY, AT_BANGUMI)
    }
}
