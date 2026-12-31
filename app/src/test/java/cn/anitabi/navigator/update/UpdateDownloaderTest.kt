package cn.anitabi.navigator.update

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateDownloaderTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: MockWebServer
    private lateinit var directory: File
    private lateinit var downloader: UpdateDownloader
    private val bytes = Random(7).nextBytes(300 * 1024)
    private val half = bytes.size / 2
    private val version = AppVersion(0, 4, 2)

    private fun release(sha256: String = hex(bytes)) =
        AppRelease(version, server.url("/download/anitabi-v0.4.2.apk").toString(), bytes.size.toLong(), sha256)

    private fun hex(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).toHex()
    private fun body(data: ByteArray) = Buffer().write(data)
    private fun target() = File(directory, "anitabi-v0.4.2.apk")
    private fun partial() = File(directory, "anitabi-v0.4.2.apk.${bytes.size}.${hex(bytes)}.part")

    private fun secondHalf() = MockResponse().setResponseCode(206)
        .setHeader("Content-Range", "bytes $half-${bytes.size - 1}/${bytes.size}")
        .setBody(body(bytes.copyOfRange(half, bytes.size)))

    private fun failureOf(block: suspend () -> Unit): UpdateFailure {
        try {
            runBlocking { block() }
        } catch (failure: UpdateException) {
            return failure.failure
        }
        fail("Expected an UpdateException")
        error("unreachable")
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        directory = File(folder.root, "updates")
        downloader = UpdateDownloader(OkHttpClient(), directory)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun aDownloadIsKeptOnlyWhenItMatchesGitHubsSha256() = runBlocking {
        server.enqueue(MockResponse().setBody(body(bytes)))
        val progress = mutableListOf<Long>()
        val apk = downloader.fetch(release()) { progress += it }
        assertEquals(target(), apk)
        assertArrayEquals(bytes, apk.readBytes())
        assertFalse(partial().exists())
        assertEquals(bytes.size.toLong(), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b > a })
        assertNull(server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Range"))
    }

    @Test
    fun aFinishedDownloadIsReusedWithoutTheNetwork() = runBlocking {
        server.enqueue(MockResponse().setBody(body(bytes)))
        downloader.fetch(release()) {}
        assertEquals(target(), downloader.complete(release()))
        assertEquals(target(), downloader.fetch(release()) { fail("No download expected") })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aChangedFileOnDiskIsNotComplete() = runBlocking {
        directory.mkdirs()
        target().writeBytes(bytes.copyOf().also { it[10] = (it[10] + 1).toByte() })
        assertNull(downloader.complete(release()))
        server.enqueue(MockResponse().setBody(body(bytes)))
        assertArrayEquals(bytes, downloader.fetch(release()) {}.readBytes())
    }

    @Test
    fun aMismatchedSha256DeletesTheDownload() {
        server.enqueue(MockResponse().setBody(body(bytes)))
        assertEquals(UpdateFailure.BROKEN_DOWNLOAD, failureOf { downloader.fetch(release(sha256 = "0".repeat(64))) {} })
        assertTrue(directory.listFiles().isNullOrEmpty())
    }

    @Test
    fun moreBytesThanGitHubSaidAreRefused() {
        server.enqueue(MockResponse().setBody(body(bytes + ByteArray(10))))
        assertEquals(UpdateFailure.BROKEN_DOWNLOAD, failureOf { downloader.fetch(release()) {} })
        assertTrue(directory.listFiles().isNullOrEmpty())
    }

    @Test
    fun aBrokenOffDownloadKeepsWhatArrived() {
        server.enqueue(MockResponse().setBody(body(bytes)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertEquals(UpdateFailure.DOWNLOAD_FAILED, failureOf { downloader.fetch(release()) {} })
        assertFalse(target().exists())
        assertTrue(partial().length() < bytes.size)
    }

    @Test
    fun theNextAttemptContinuesWhereTheLastStopped() = runBlocking {
        directory.mkdirs()
        partial().writeBytes(bytes.copyOfRange(0, half))
        server.enqueue(secondHalf())
        val apk = downloader.fetch(release()) {}
        assertArrayEquals(bytes, apk.readBytes())
        assertEquals("bytes=$half-", server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Range"))
    }

    @Test
    fun aContinuedDownloadThatBreaksOffAgainKeepsWhatArrived() {
        directory.mkdirs()
        partial().writeBytes(bytes.copyOfRange(0, half))
        server.enqueue(secondHalf().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertEquals(UpdateFailure.DOWNLOAD_FAILED, failureOf { downloader.fetch(release()) {} })
        assertEquals("A lost connection is no reason to start over", 1, server.requestCount)
        assertArrayEquals(bytes.copyOfRange(0, half), partial().readBytes().copyOfRange(0, half))
    }

    /** The first half is from an APK that was replaced under the same version, or was damaged since. */
    private fun halfOfSomethingElse() {
        directory.mkdirs()
        partial().writeBytes(ByteArray(half) { 1 })
        server.enqueue(secondHalf())
    }

    @Test
    fun aContinuedDownloadThatDoesNotFitTogetherStartsOver() = runBlocking {
        halfOfSomethingElse()
        server.enqueue(MockResponse().setBody(body(bytes)))
        val progress = mutableListOf<Long>()
        assertArrayEquals(bytes, downloader.fetch(release()) { progress += it }.readBytes())
        assertEquals(listOf("bytes=$half-", null), List(2) { server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Range") })
        assertEquals(listOf(bytes.size.toLong(), bytes.size.toLong()), progress.filter { it == bytes.size.toLong() })
        assertEquals(listOf(target().name), directory.list()!!.toList())
    }

    @Test
    fun onlyADownloadInOneGoSpeaksAgainstTheRelease() {
        halfOfSomethingElse()
        server.enqueue(MockResponse().setBody(body(ByteArray(bytes.size) { 2 })))
        assertEquals(UpdateFailure.BROKEN_DOWNLOAD, failureOf { downloader.fetch(release()) {} })
        assertEquals(2, server.requestCount)
        assertTrue(directory.listFiles().isNullOrEmpty())

        halfOfSomethingElse()
        server.enqueue(MockResponse().setBody(body(bytes)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertEquals(UpdateFailure.DOWNLOAD_FAILED, failureOf { downloader.fetch(release()) {} })
        assertEquals(4, server.requestCount)
    }

    @Test
    fun aDownloadThatOnlyLackedItsCheckIsTakenWithoutTheNetwork() = runBlocking {
        directory.mkdirs()
        partial().writeBytes(bytes)
        target().writeBytes(ByteArray(10))
        assertEquals(target(), downloader.fetch(release()) { fail("No download expected") })
        assertArrayEquals(bytes, target().readBytes())
        assertFalse(partial().exists())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aFullLengthDownloadWithOtherBytesStartsOver() = runBlocking {
        directory.mkdirs()
        partial().writeBytes(bytes.copyOf().also { it[10] = (it[10] + 1).toByte() })
        assertNull(downloader.complete(release()))
        server.enqueue(MockResponse().setBody(body(bytes)))
        assertArrayEquals(bytes, downloader.fetch(release()) {}.readBytes())
        assertNull(server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Range"))
    }

    @Test
    fun aServerThatIgnoresTheRangeStartsOver() = runBlocking {
        directory.mkdirs()
        partial().writeBytes(bytes.copyOfRange(0, 1000))
        server.enqueue(MockResponse().setBody(body(bytes)))
        assertArrayEquals(bytes, downloader.fetch(release()) {}.readBytes())
    }

    @Test
    fun aRangeThatDoesNotFitStartsOverNextTime() {
        directory.mkdirs()
        partial().writeBytes(bytes.copyOfRange(0, 1000))
        server.enqueue(
            MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-99/${bytes.size}").setBody(body(bytes.copyOfRange(0, 100))),
        )
        assertEquals(UpdateFailure.DOWNLOAD_FAILED, failureOf { downloader.fetch(release()) {} })
        assertFalse(partial().exists())
        partial().writeBytes(bytes.copyOfRange(0, 1000))
        server.enqueue(MockResponse().setResponseCode(416))
        assertEquals(UpdateFailure.DOWNLOAD_FAILED, failureOf { downloader.fetch(release()) {} })
        assertFalse(partial().exists())
    }

    @Test
    fun errorsFromGitHubAreDownloadFailures() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals(UpdateFailure.DOWNLOAD_FAILED, failureOf { downloader.fetch(release()) {} })
        server.shutdown()
        assertEquals(UpdateFailure.DOWNLOAD_FAILED, failureOf { downloader.fetch(release()) {} })
    }

    @Test
    fun anotherReleaseClearsOlderFilesAndClearEmptiesTheFolder() = runBlocking {
        directory.mkdirs()
        File(directory, "anitabi-v0.4.1.apk").writeBytes(ByteArray(10))
        File(directory, "anitabi-v0.4.1.apk.part").writeBytes(ByteArray(10))
        server.enqueue(MockResponse().setBody(body(bytes)))
        downloader.fetch(release()) {}
        assertEquals(listOf("anitabi-v0.4.2.apk"), directory.list()!!.toList())
        downloader.clear()
        assertTrue(directory.list()!!.isEmpty())
    }

    @Test
    fun mirrorResumesPartialAndIsRememberedOnlyOnceAccepted() = runBlocking {
        directory.mkdirs()
        val choices = mutableListOf<Boolean>()
        val client = OkHttpClient()
        val dual = UpdateDownloader(client, directory, client, remember = choices::add) { server.url("/site").toString() }
        partial().writeBytes(bytes.copyOfRange(0, half))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(secondHalf())
        assertArrayEquals(bytes, dual.fetch(release()) {}.readBytes())
        assertTrue(choices.isEmpty())
        dual.accepted()
        assertEquals(listOf(true), choices)
        assertEquals("/download/anitabi-v0.4.2.apk", server.takeRequest().path)
        val next = server.takeRequest()
        assertEquals("/site", next.path)
        assertEquals("bytes=$half-", next.getHeader("Range"))
    }

    @Test
    fun switchAtFiveSecondsWithoutDataOrTenSecondsBelowThreshold() {
        val second = 1_000_000_000L
        assertTrue(TransferMeter(0).stalled(5 * second, true))
        for (rate in listOf(299_999L, 300_000L)) {
            val meter = TransferMeter(0)
            for (t in 1L..10L) {
                meter.received(t * second, t * rate)
                assertEquals(t == 10L && rate < 300_000, meter.stalled(t * second, true))
            }
            assertFalse(meter.stalled(11 * second, false))
        }
    }

    @Test
    fun silentResponseIsCancelledAndRetriedOnOtherLine() = runBlocking {
        val client = OkHttpClient()
        val dual = UpdateDownloader(client, directory, client, preferMirror = { true }) { server.url("/site").toString() }
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setBody(body(bytes)))
        val result = kotlinx.coroutines.withTimeout(9_000L) { dual.fetch(release()) {} }
        assertArrayEquals(bytes, result.readBytes())
        assertEquals("/site", server.takeRequest().path)
        assertEquals("/download/anitabi-v0.4.2.apk", server.takeRequest().path)
    }
}
