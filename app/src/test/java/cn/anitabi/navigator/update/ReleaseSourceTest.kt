package cn.anitabi.navigator.update

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReleaseSourceTest {
    private lateinit var server: MockWebServer
    private lateinit var source: GitHubReleaseSource
    private val digest = "a".repeat(64)
    private val body = """
        {"tag_name":"v0.4.2","draft":false,"prerelease":false,"assets":[{"name":"anitabi-v0.4.2.apk","size":55747628,
         "state":"uploaded","digest":"sha256:$digest",
         "browser_download_url":"https://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.2/anitabi-v0.4.2.apk"}]}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        source = GitHubReleaseSource(OkHttpClient(), url = server.url("/repos/x/y/releases/latest").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun theLatestReleaseComesWithItsEtag() = runBlocking {
        server.enqueue(MockResponse().setBody(body).setHeader("ETag", "W/\"one\""))
        val check = source.latest(etag = null) as ReleaseCheck.Latest
        assertEquals(AppVersion(0, 4, 2), check.release?.version)
        assertEquals(digest, check.release?.sha256)
        assertEquals("W/\"one\"", check.etag)
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
        assertEquals("2022-11-28", request.getHeader("X-GitHub-Api-Version"))
        assertNull(request.getHeader("If-None-Match"))
    }

    @Test
    fun anUnchangedReleaseIsAnEmpty304() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(304))
        assertEquals(ReleaseCheck.Unchanged, source.latest(etag = "W/\"one\""))
        assertEquals("W/\"one\"", server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("If-None-Match"))
    }

    @Test
    fun a304NobodyAskedForIsAnError() {
        server.enqueue(MockResponse().setResponseCode(304))
        assertThrows(IOException::class.java) { runBlocking { source.latest(etag = null) } }
    }

    @Test
    fun noReleaseAtAllIsNothingToInstall() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        assertEquals(ReleaseCheck.Latest(release = null, etag = null), source.latest(etag = null))
    }

    @Test
    fun aReleaseTheAppMayNotInstallComesBackEmpty() = runBlocking {
        server.enqueue(MockResponse().setBody(body.replace("\"prerelease\":false", "\"prerelease\":true")))
        assertNull((source.latest(etag = null) as ReleaseCheck.Latest).release)
    }

    @Test
    fun rateLimitsAndServerErrorsAreFailures() {
        for (status in listOf(403, 429, 500, 502)) {
            server.enqueue(MockResponse().setResponseCode(status))
            assertThrows(IOException::class.java) { runBlocking { source.latest(etag = null) } }
        }
    }

    @Test
    fun aBrokenOrHugeAnswerIsAFailure() {
        server.enqueue(MockResponse().setBody("{not json"))
        assertThrows(Exception::class.java) { runBlocking { source.latest(etag = null) } }
        server.enqueue(MockResponse().setBody("{\"tag_name\":\"" + "x".repeat(1 shl 20) + "\"}"))
        assertThrows(IOException::class.java) { runBlocking { source.latest(etag = null) } }
    }

    @Test
    fun requestsLeaveOnlyForGitHubOverHttps() {
        assertTrue(isGitHubUrl(okhttp3.HttpUrl.Builder().scheme("https").host("api.github.com").build()))
        for (allowed in listOf(
            "https://api.github.com/repos/realMisakaMikoto/junrei_navi/releases/latest",
            "https://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.2/anitabi-v0.4.2.apk",
            "https://release-assets.githubusercontent.com/github-production-release-asset/1/2?sp=r",
            "https://objects.githubusercontent.com/github-production-release-asset-2e65be/1/2",
        )) {
            assertTrue(allowed, isGitHubUrl(Request.Builder().url(allowed).build().url))
        }
        for (refused in listOf(
            "http://github.com/realMisakaMikoto/junrei_navi/releases/latest",
            "http://release-assets.githubusercontent.com/x",
            "https://github.com:8443/x",
            "https://example.org/anitabi-v0.4.2.apk",
            "https://githubusercontent.com/x",
            "https://evilgithubusercontent.com/x",
            "https://release-assets.githubusercontent.com.example.org/x",
            "https://gist.github.com/x",
        )) {
            assertTrue(refused, !isGitHubUrl(Request.Builder().url(refused).build().url))
        }
    }

    @Test
    fun theGitHubOnlyInterceptorStopsOtherHostsBeforeAnythingIsSent() {
        val client = OkHttpClient.Builder().addNetworkInterceptor(GitHubOnly).build()
        server.enqueue(MockResponse().setBody(body))
        val blocked = GitHubReleaseSource(client, url = server.url("/latest").toString())
        assertThrows(IOException::class.java) { runBlocking { blocked.latest(etag = null) } }
        assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
    }

    @Test
    fun redirectsAreCheckedHopByHop() {
        // A redirect away from GitHub is refused even when the first request was allowed.
        val other = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/elsewhere")))
            val firstHopOnly = object : okhttp3.Interceptor {
                var hops = 0
                override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
                    hops++
                    if (chain.request().url.port == other.port) throw IOException("Update requests go to GitHub only")
                    return chain.proceed(chain.request())
                }
            }
            val client = OkHttpClient.Builder().addNetworkInterceptor(firstHopOnly).build()
            val redirected = GitHubReleaseSource(client, url = server.url("/latest").toString())
            assertThrows(IOException::class.java) { runBlocking { redirected.latest(etag = null) } }
            assertEquals(2, firstHopOnly.hops)
            assertNull(other.takeRequest(200, TimeUnit.MILLISECONDS))
        } finally {
            other.shutdown()
        }
    }
}
