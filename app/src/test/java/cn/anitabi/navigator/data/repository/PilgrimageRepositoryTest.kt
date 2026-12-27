package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.Anime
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

    /** Rows without a position are what the service gave for every work that was looked at in September 2026. */
    @Test
    fun `places that cannot be shown are a failure and not a work without places`() = runTest {
        service.places = listOf("a", "b")
        service.unplaced = setOf("a", "b")
        assertCannotBeShown("listed without a position")

        service.places = emptyList()
        service.announced = 2
        assertCannotBeShown("announced and not listed")

        service.listStatus = 404
        assertCannotBeShown("announced without a list")
        assertTrue("There is nothing to keep", copies.held.isEmpty())
    }

    @Test
    fun `a work that really has no places yet is told so and asked for once a day`() = runTest {
        assertEquals(emptyList<String>(), namesOfPlaces())
        assertEquals(emptyList<String>(), namesOfPlaces())
        assertEquals(2, service.requests)

        clock += DAY
        service.listStatus = 404
        assertEquals("The work is known, and nothing is announced", emptyList<String>(), namesOfPlaces())
        assertEquals(4, service.requests)
    }

    /** Saying that there are none would be wrong by now, and would leave nothing to try again with. */
    @Test
    fun `an old copy without places does not stand in for an answer`() = runTest {
        namesOfPlaces()
        clock += DAY

        service.places = listOf("first")
        service.unplaced = setOf("first")
        assertCannotBeShown("the work has got a place, and nobody knows where")

        service.status = 503
        assertTrue(runCatching { namesOfPlaces() }.exceptionOrNull() is ApiException.Server)

        service.status = 200
        service.unplaced = emptySet()
        assertEquals(listOf("first"), namesOfPlaces())
    }

    @Test
    fun `a place that lost its position in the answer keeps the one it had`() = runTest {
        service.places = listOf("a", "b", "c")
        namesOfPlaces()
        clock += DAY

        // The list is whole: "c" was taken away, "b" is still there, and nobody knows where "d" is.
        service.places = listOf("a", "b", "d")
        service.unplaced = setOf("b", "d")
        assertEquals(listOf("a", "b"), namesOfPlaces())

        service.unplaced = setOf("a", "b", "d")
        assertEquals("The copy knows them both", listOf("a", "b"), namesOfPlaces())
    }

    @Test
    fun `a malformed position does not hide the other places or shift their coordinates`() = runTest {
        service.announced = 3
        service.details = """[
            {"id":"a","geo":[null,35.0,135.0]},
            {"id":"b","geo":{"lat":35.0,"lon":135.0}},
            {"id":"c","geo":[36.0,136.0]}
        ]"""

        val data = repository.load(WORK)
        assertEquals(listOf("c"), data.points.map { it.id })
        assertEquals(listOf(136.0, 36.0), data.points.single().coordinate.toGeoJsonPosition())
        assertTrue(PilgrimageWarning.INVALID_COORDINATES_SKIPPED in data.warnings)
        assertTrue(PilgrimageWarning.PARTIAL_DATA in data.warnings)

        service.details = null
        service.places = listOf("a", "b", "c")
        assertEquals("The next opening asks again", service.places, namesOfPlaces())
    }

    @Test
    fun `a malformed position keeps the old place without hiding a new one`() = runTest {
        service.places = listOf("station", "gone")
        val station = repository.load(WORK).points.first()
        clock += DAY

        service.details = """[
            {"id":"station","geo":[35.0,"unknown"]},
            {"id":"new","geo":[36.0,136.0]}
        ]"""
        val data = repository.load(WORK)
        assertEquals(listOf("new", "station"), data.points.map { it.id })
        assertEquals(station.coordinate, data.points.last().coordinate)
    }

    @Test
    fun `no usable positions or a missing place id still make the answer invalid`() = runTest {
        service.announced = 1
        service.details = """[{"id":"a","geo":[35.0,null]}]"""
        assertCannotBeShown("no usable position")
        service.details = """[{"id":"a","geo":[35.0,135.0]},{"geo":[36.0,136.0]}]"""
        assertCannotBeShown("missing id")
        assertTrue(copies.held.isEmpty())
    }

    @Test
    fun `a list that is shorter than announced takes no place away`() = runTest {
        service.places = listOf("a", "b", "c")
        namesOfPlaces()
        clock += DAY

        service.places = listOf("d", "a")
        service.announced = 4
        assertEquals(listOf("d", "a", "b", "c"), namesOfPlaces())

        service.places = emptyList()
        assertEquals(listOf("d", "a", "b", "c"), namesOfPlaces())

        // Without the number there is no telling whether the list is whole.
        service.announcesNumber = false
        service.places = listOf("a")
        assertEquals(setOf("a", "b", "c", "d"), namesOfPlaces().toSet())

        service.announcesNumber = true
        service.announced = null
        assertEquals("A whole list does", listOf("a"), namesOfPlaces())
    }

    @Test
    fun `what a partial answer gave is asked for again at the next opening`() = runTest {
        service.places = listOf("a", "b")
        service.unplaced = setOf("b")
        assertEquals(listOf("a"), namesOfPlaces())

        service.failure = IOException("Synthetic failure")
        assertEquals("It still stands in for the service", listOf("a"), namesOfPlaces())

        service.failure = null
        service.unplaced = emptySet()
        assertEquals(listOf("a", "b"), namesOfPlaces())
        val asked = service.requests
        assertEquals(listOf("a", "b"), namesOfPlaces())
        assertEquals("The whole answer serves for a day", asked, service.requests)
    }

    @Test
    fun `an empty copy of an answer that could not be shown counts as none`() = runTest {
        for (warning in PilgrimageWarning.entries) {
            val empty = PilgrimageData(Anime(WORK, "Synthetic work"), emptyList(), expectedPointCount = 0, setOf(warning))
            copies.held[WORK] = PilgrimageCacheEntity(
                WORK, ApiHttpClient.defaultJson.encodeToString(PilgrimageData.serializer(), empty), START,
            )
            service.places = listOf("new")
            assertEquals(listOf("new"), namesOfPlaces())

            copies.held[WORK] = copies.held.getValue(WORK).copy(
                payloadJson = ApiHttpClient.defaultJson.encodeToString(PilgrimageData.serializer(), empty),
            )
            service.status = 503
            assertTrue("$warning", runCatching { namesOfPlaces() }.exceptionOrNull() is ApiException.Server)
            service.status = 200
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

    private suspend fun assertCannotBeShown(what: String) {
        val failure = runCatching { namesOfPlaces() }.exceptionOrNull()
        assertTrue("$what: $failure", failure is ApiException.InvalidResponse)
    }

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
        var details: String? = null

        /** Those of [places] that are listed without a position. */
        var unplaced = emptySet<String>()

        /** How many places the work is said to have, or null for as many as are listed. */
        var announced: Int? = null
        var announcesNumber = true
        var status = 200

        /** The status of the list alone. */
        var listStatus: Int? = null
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
            val isWork = chain.request().url.encodedPath.endsWith("/lite")
            val body = if (isWork) work() else details ?: places.joinToString(",", "[", "]", transform = ::row)
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(listStatus.takeUnless { isWork } ?: status).message("Synthetic").body(body.toResponseBody()).build()
        }

        private fun work(): String {
            val number = if (announcesNumber) ""","pointsLength":${announced ?: places.size}""" else ""
            return """{"id":$WORK,"title":"Synthetic work"$number}"""
        }

        private fun row(name: String): String {
            val position = if (name in unplaced) "" else ""","geo":[35.0,135.0]"""
            return """{"id":"$name","name":"$name"$position}"""
        }
    }

    private companion object {
        const val WORK = 42L
        const val START = 1_800_000_000_000L
        const val DAY = 24L * 60 * 60 * 1_000
    }
}
