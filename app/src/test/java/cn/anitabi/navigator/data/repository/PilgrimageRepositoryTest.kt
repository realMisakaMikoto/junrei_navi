package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.data.local.PilgrimageCacheDao
import cn.anitabi.navigator.data.local.PilgrimageCacheEntity
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.anitabi.AnitabiApi
import java.io.IOException
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The places of a work outside the index: how long a copy serves, and what happens without the service. */
@OptIn(ExperimentalCoroutinesApi::class)
class PilgrimageRepositoryTest {
    private val copies = MemoryCopies()
    private val service = PlaceService()
    private var clock = START
    private val repository = PilgrimageRepository(AnitabiApi(service.client()), copies, ApiHttpClient.defaultJson, now = { clock })

    @Test
    fun `a copy serves for a day and is asked for again after it`() = runTest {
        service.places = listOf("old")
        assertEquals(listOf("old"), namesOfPlaces())
        assertEquals("One request for the work and one for its places", 2, service.requests)

        service.places = listOf("old", "new")
        clock = START + DAY - 1
        assertEquals(listOf("old"), namesOfPlaces())
        assertEquals("Nobody is asked within the day", 2, service.requests)

        clock = START + DAY
        assertEquals(listOf("old", "new"), namesOfPlaces())
        clock += DAY - 1
        assertEquals("The day begins anew with the new copy", listOf("old", "new"), namesOfPlaces())
        assertEquals(4, service.requests)
    }

    @Test
    fun `an old copy stands in while the service fails, and is asked for again next time`() = runTest {
        service.places = listOf("old")
        namesOfPlaces()
        clock += 30 * DAY

        service.failure = IOException("Synthetic failure")
        assertEquals(listOf("old"), namesOfPlaces())
        service.failure = null
        service.status = 503
        assertEquals(listOf("old"), namesOfPlaces())

        service.status = 200
        service.places = listOf("new")
        assertEquals(listOf("new"), namesOfPlaces())
    }

    @Test
    fun `an old copy is shown rather than waiting for a slow service`() = runTest {
        service.places = listOf("old")
        namesOfPlaces()
        clock += DAY

        service.answers = false
        val opened = async { namesOfPlaces() }
        advanceTimeBy(4_900)
        assertFalse(opened.isCompleted)
        assertEquals(listOf("old"), opened.await())
        assertEquals(5_000L, currentTime)
        assertEquals("What was asked in vain is given up", listOf(true, true), service.calls.map { it.isCanceled() })
    }

    @Test
    fun `without a copy a failure is told`() = runTest {
        service.status = 503
        try {
            namesOfPlaces()
            fail("Nothing can stand in")
        } catch (failure: ApiException) {
            assertTrue(failure is ApiException.Server)
        }
    }

    @Test
    fun `a work whose places were taken away does not live on in the copy`() = runTest {
        service.places = listOf("old")
        namesOfPlaces()
        clock += DAY
        service.status = 404
        try {
            namesOfPlaces()
            fail("The service answered that there are none")
        } catch (failure: ApiException) {
            assertTrue(failure is ApiException.NotFound)
        }
    }

    @Test
    fun `a clock set back does not keep a copy for longer`() = runTest {
        service.places = listOf("old")
        namesOfPlaces()
        clock = START - DAY
        service.places = listOf("new")
        assertEquals(listOf("new"), namesOfPlaces())
    }

    @Test
    fun `a copy that cannot be read is replaced`() = runTest {
        copies.held[WORK] = PilgrimageCacheEntity(WORK, "not what this version writes", START)
        service.places = listOf("new")
        assertEquals(listOf("new"), namesOfPlaces())
        assertEquals("It is kept from now on", listOf("new"), namesOfPlaces())
        assertEquals(2, service.requests)
    }

    @Test
    fun `places are shown although there is no room to keep them`() = runTest {
        copies.canWrite = false
        service.places = listOf("new")
        assertEquals(listOf("new"), namesOfPlaces())
        assertEquals(listOf("new"), namesOfPlaces())
        assertEquals("Without a copy they are asked for again", 4, service.requests)
    }

    @Test
    fun `a place that is named twice is one place, also in a copy an earlier version kept`() = runTest {
        service.places = listOf("a", "b", "a")
        assertEquals(listOf("a", "b"), namesOfPlaces())

        val kept = copies.held.getValue(WORK)
        val json = ApiHttpClient.defaultJson
        val once = json.decodeFromString(PilgrimageData.serializer(), kept.payloadJson)
        val twice = once.copy(points = once.points + once.points)
        copies.held[WORK] = kept.copy(payloadJson = json.encodeToString(PilgrimageData.serializer(), twice))
        assertEquals(listOf("a", "b"), namesOfPlaces())
        assertEquals("It is the copy that was read", 2, service.requests)
    }

    private suspend fun namesOfPlaces(): List<String> = repository.load(WORK).points.map { it.name }

    private class MemoryCopies : PilgrimageCacheDao {
        val held = mutableMapOf<Long, PilgrimageCacheEntity>()
        var canWrite = true

        override suspend fun get(subjectId: Long) = held[subjectId]
        override suspend fun upsert(entity: PilgrimageCacheEntity) {
            check(canWrite) { "Synthetic storage failure" }
            held[entity.subjectId] = entity
        }
    }

    /** Answers in place, so a test never waits for another thread; or not at all. */
    private class PlaceService {
        var places = emptyList<String>()
        var status = 200
        var failure: IOException? = null
        var answers = true
        var requests = 0
            private set
        val calls get() = dispatcher.runningCalls()

        private val dispatcher = Dispatcher(object : AbstractExecutorService() {
            override fun execute(command: Runnable) {
                if (answers) command.run()
            }

            override fun shutdown() = Unit
            override fun shutdownNow(): List<Runnable> = emptyList()
            override fun isShutdown() = false
            override fun isTerminated() = false
            override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
        })

        fun client() = ApiHttpClient(
            UserAgentInterceptor("TEST_ONLY", "1", "mailto:test@example.invalid"),
            clientBuilder = OkHttpClient.Builder().dispatcher(dispatcher).addInterceptor(Interceptor(::answer)),
        )

        private fun answer(chain: Interceptor.Chain): Response {
            requests++
            failure?.let { throw it }
            val path = chain.request().url.encodedPath
            val body = if (path.endsWith("/lite")) {
                """{"id":$WORK,"title":"Synthetic work","pointsLength":${places.size}}"""
            } else {
                places.joinToString(",", "[", "]") { """{"id":"$it","name":"$it","geo":[35.0,135.0]}""" }
            }
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("Synthetic").body(body.toResponseBody()).build()
        }
    }

    private companion object {
        const val WORK = 42L
        const val START = 1_800_000_000_000L
        const val DAY = 24L * 60 * 60 * 1_000
    }
}
