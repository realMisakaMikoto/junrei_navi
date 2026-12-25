package cn.anitabi.navigator.data.network.bangumi

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.series.BangumiSeriesSource
import cn.anitabi.navigator.data.series.SeriesEntry
import cn.anitabi.navigator.data.series.SeriesLink
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The two relation calls against a local server, with synthetic entries. */
class BangumiRelationsTest {
    private val server = MockWebServer()
    private lateinit var api: BangumiApi

    @Before fun setUp() {
        server.start()
        val http = ApiHttpClient(UserAgentInterceptor("AnitabiNavigator", "0.2.1", "https://example.org"))
        api = BangumiApi(http, baseUrl = server.url("/").toString().trimEnd('/'))
    }

    @After fun tearDown() = server.shutdown()

    private fun answer(body: String, code: Int = 200) =
        server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body))

    @Test fun aWorkIsReadWithItsTypeAndNames() = runBlocking {
        answer("""{"id":7,"type":2,"name":"うみ","name_cn":"海","summary":"ignored"}""")
        assertEquals(BangumiSubjectInfoDto(7, 2, "うみ", "海"), api.subject(7))
        val request = server.takeRequest()
        assertEquals("GET /v0/subjects/7", "${request.method} ${request.path}")
        assertTrue(request.getHeader("User-Agent").orEmpty().startsWith("AnitabiNavigator"))
    }

    @Test fun relationsAreReadInOrder() = runBlocking {
        answer(
            """[{"id":8,"type":2,"name":"うみ2","name_cn":"","relation":"续集"},""" +
                """{"id":9,"type":1,"name":"B","relation":"书籍"}]""",
        )
        val expected = listOf(
            SeriesLink(SeriesEntry(8, 2, listOf("うみ2")), "续集"),
            SeriesLink(SeriesEntry(9, 1, listOf("B")), "书籍"),
        )
        assertEquals(expected, BangumiSeriesSource(api).links(7))
        assertEquals("/v0/subjects/7/subjects", server.takeRequest().path)
    }

    @Test fun aWorkWithoutAPublicPageIsNotAnError() = runBlocking {
        repeat(2) { answer("""{"title":"Not Found"}""", 404) }
        assertNull(BangumiSeriesSource(api).entry(7))
        assertNull(BangumiSeriesSource(api).links(7))
    }

    /** One lost request used to end the lookup of a whole series. */
    @Test fun aRequestThatGotLostIsAskedOnceMore() = runBlocking {
        val work = """{"id":7,"type":2,"name":"A"}"""
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        answer(work)
        assertEquals(SeriesEntry(7, 2, listOf("A")), BangumiSeriesSource(api).entry(7))
        answer("busy", 503)
        answer("""[{"id":8,"type":2,"name":"B","relation":"续集"}]""")
        assertEquals(listOf(8L), BangumiSeriesSource(api).links(7)!!.map { it.entry.id })
        assertEquals(4, server.requestCount)
    }

    @Test fun onlyWhatMayWorkASecondTimeIsAskedAgain() {
        fun failure(): Throwable? = runCatching { runBlocking { BangumiSeriesSource(api).links(7) } }.exceptionOrNull()
        repeat(2) { answer("busy", 503) }
        assertTrue(failure() is ApiException.Server)
        assertEquals(2, server.requestCount)
        // A refusal, a limit and an answer that makes no sense would only be the same again.
        for ((code, body) in listOf(403 to "", 429 to "", 200 to "nonsense")) {
            val before = server.requestCount
            answer(body, code)
            assertTrue(failure() is ApiException)
            assertEquals("$code", before + 1, server.requestCount)
        }
    }

    @Test fun entriesThatMakeNoSenseAreDropped() = runBlocking {
        answer("""[{"id":0,"type":2},{"id":-4,"type":2},{"id":5,"type":5},{"type":2},{"id":6,"type":6,"relation":"三次元"}]""")
        assertEquals(listOf(6L), api.relatedSubjects(7)!!.map { it.id })
    }

    @Test fun aListFarTooLongIsCut() = runBlocking {
        answer((1..900).joinToString(",", "[", "]") { """{"id":$it,"type":2,"relation":"续集"}""" })
        assertEquals((1L..500L).toList(), api.relatedSubjects(7)!!.map { it.id })
    }

    @Test fun anAnswerAboutAnotherWorkIsNotUsed() = runBlocking {
        answer("""{"id":8,"type":2}""")
        assertNull(api.subject(7))
    }

    @Test fun aBrokenAnswerAndARefusalAreFailures() {
        answer("""{"id":"x"}""")
        answer("""{"title":"refused"}""", 400)
        for (call in listOf<suspend () -> Any?>({ api.relatedSubjects(7) }, { api.subject(7) })) {
            val failure = runCatching { runBlocking { call() } }.exceptionOrNull()
            assertTrue("$failure", failure is ApiException && failure !is ApiException.NotFound)
        }
    }
}
