package cn.anitabi.navigator.ui.search

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.local.PilgrimageCacheDao
import cn.anitabi.navigator.data.local.PilgrimageCacheEntity
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.anitabi.AnitabiApi
import cn.anitabi.navigator.data.network.bangumi.BangumiApi
import cn.anitabi.navigator.data.repository.MemoryDraftStorage
import cn.anitabi.navigator.data.repository.PilgrimageRepository
import cn.anitabi.navigator.data.repository.PlannerDraftProblem
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import java.util.TimeZone
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scopes = mutableListOf<CoroutineScope>()
    private val phoneZone = TimeZone.getDefault()
    private val first = Anime(1, "Synthetic A")
    private val second = Anime(2, "Synthetic B")
    private val near = PilgrimagePoint("p", "Near", GeoPoint(10.0, 20.0))
    private val far = PilgrimagePoint("q", "Far", GeoPoint(11.0, 21.0))
    private val storage = MemoryDraftStorage()

    private val network = InPlaceExecutor()

    /** The paths that were asked for, in order. */
    private val asked = mutableListOf<String>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
    }

    @After
    fun tearDown() {
        scopes.forEach(CoroutineScope::cancel)
        TimeZone.setDefault(phoneZone)
        Dispatchers.resetMain()
    }

    @Test
    fun `a work whose places were all taken out again leaves no trace in the trip`() = runTest(dispatcher) {
        val drafts = drafts()
        val search = search(drafts)
        search.selectDiscoveryPoints(first, listOf(near))
        search.selectDiscoveryPoints(second, listOf(far))
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L), drafts.state.value.draft?.selectedAnimes?.map { it.subjectId })

        search.togglePoint("2::q")
        advanceUntilIdle()

        val draft = requireNotNull(drafts.state.value.draft)
        assertEquals(listOf(first), draft.selectedAnimes)
        assertEquals(first, draft.displayAnime)
        // One work needs no name in front of its places.
        assertEquals("Near", draft.selectedPoints.single().name)
    }

    @Test
    fun `all places of one work are taken out at once and the other works stay`() = runTest(dispatcher) {
        val drafts = drafts()
        val search = search(drafts)
        search.selectDiscoveryPoints(first, listOf(near, far))
        search.selectDiscoveryPoints(second, listOf(far))
        advanceUntilIdle()

        search.removeSelections(setOf("1::p", "1::q"))
        advanceUntilIdle()

        assertEquals(setOf("2::q"), search.state.value.selectedPointIds)
        assertEquals(listOf(second), drafts.state.value.draft?.selectedAnimes)

        search.removeSelections(setOf("2::q"))
        advanceUntilIdle()

        assertTrue(search.state.value.selectedPointIds.isEmpty())
        assertNull(drafts.state.value.draft)
    }

    @Test
    fun `the places of an old trip are all chosen, also those that do not say their work`() = runTest(dispatcher) {
        val drafts = drafts()
        val search = search(drafts)
        val later = far.copy(id = "2::q", name = "《Synthetic B》· Far")
        drafts.replace(
            PlannerDraft(
                draftId = "TEST_ONLY", selectedAnimes = listOf(first, second), displayAnime = first,
                selectedPoints = listOf(near, later),
                transitDate = "2026-12-23", transitTime = "09:00", transitZoneId = "Asia/Tokyo",
            ),
        )
        advanceUntilIdle()

        assertEquals(setOf("1::p", "2::q"), search.state.value.selectedPointIds)
        assertEquals(mapOf(1L to listOf(near), 2L to listOf(far)), search.state.value.selectedAnimeData.mapValues { it.value.points })
    }

    @Test
    fun `times are read on the clock of the places and stay as typed`() = runTest(dispatcher) {
        val drafts = drafts()
        var region: TerritoryRegion? = null
        val search = search(drafts) { region }
        search.selectDiscoveryPoints(first, listOf(near))
        advanceUntilIdle()
        val id = requireNotNull(drafts.state.value.draft).draftId
        assertEquals("Asia/Shanghai", drafts.state.value.draft?.transitZoneId)
        drafts.update(id) { it.copy(transitDate = "2026-12-23", transitTime = "09:00") }

        region = TerritoryRegion.JAPAN
        search.selectDiscoveryPoints(first, listOf(far))
        advanceUntilIdle()

        val draft = requireNotNull(drafts.state.value.draft)
        assertEquals("Asia/Tokyo", draft.transitZoneId)
        assertEquals("2026-12-23", draft.transitDate)
        assertEquals("09:00", draft.transitTime)
    }

    @Test
    fun `without regions a draft keeps the zone it has`() = runTest(dispatcher) {
        val drafts = drafts()
        val search = search(drafts)
        search.selectDiscoveryPoints(first, listOf(near))
        val id = requireNotNull(drafts.state.value.draft).draftId
        drafts.update(id) { it.copy(transitZoneId = "Europe/Paris") }

        search.selectDiscoveryPoints(first, listOf(far))

        assertEquals("Europe/Paris", drafts.state.value.draft?.transitZoneId)
    }

    @Test
    fun `places that can not be stored are still planned and the user is told once`() = runTest(dispatcher) {
        val drafts = drafts()
        val search = search(drafts)
        advanceUntilIdle()
        storage.failWrites = true
        search.selectDiscoveryPoints(first, listOf(near, far))

        val id = search.preparePlanner()
        advanceUntilIdle()

        assertEquals(drafts.state.value.draft?.draftId, id)
        assertEquals(PlannerDraftProblem.WRITE_FAILED, drafts.state.value.problem)
        assertNotNull(search.state.value.errorMessage)
        search.clearMessage()
        advanceUntilIdle()
        assertNull(search.state.value.errorMessage)
        assertEquals(setOf("1::p", "1::q"), search.state.value.selectedPointIds)
    }

    @Test
    fun `clearing the trip forgets the works as well as the places`() = runTest(dispatcher) {
        val drafts = drafts()
        val search = search(drafts)
        search.selectDiscoveryPoints(first, listOf(near))
        search.clearSelection()
        advanceUntilIdle()

        assertTrue(search.state.value.selectedAnimeData.isEmpty())
        assertNull(search.state.value.draftId)
        search.selectDiscoveryPoints(second, listOf(far))
        advanceUntilIdle()
        assertEquals(listOf(second), drafts.state.value.draft?.selectedAnimes)
    }

    @Test
    fun `planning needs a chosen place`() = runTest(dispatcher) {
        val search = search(drafts())
        advanceUntilIdle()
        assertNull(search.preparePlanner())
    }

    @Test
    fun `planning needs a place that is still chosen once it is stored`() = runTest(dispatcher) {
        val search = search(drafts())
        advanceUntilIdle()
        val slowStorage = CompletableDeferred<Unit>().also { storage.gate = it }
        search.selectDiscoveryPoints(first, listOf(near))
        val draftId = async { search.preparePlanner() }
        runCurrent()

        search.clearSelection()
        slowStorage.complete(Unit)

        assertNull("The planner would open and find nothing", draftId.await())
    }

    @Test
    fun `a work the place service does not know has no places and did not fail`() = runTest(dispatcher) {
        val search = search(drafts()) { null }
        search.openRemoteWork(first)
        advanceUntilIdle()

        val work = search.state.value.remoteWorks.getValue(1)
        assertFalse(work.failed)
        assertEquals(0, work.data?.points?.size)
    }

    @Test
    fun `a work that could not be asked for failed`() = runTest(dispatcher) {
        val search = search(drafts(), status = 503)
        search.openRemoteWork(first)
        advanceUntilIdle()

        val work = search.state.value.remoteWorks.getValue(1)
        assertTrue(work.failed)
        assertNull(work.data)
    }

    @Test
    fun `reopening a work asks again until all its places have positions`() = runTest(dispatcher) {
        var places = PARTIAL_PLACES
        val search = search(drafts(), reply = { path -> 200 to if (path.endsWith("/lite")) WORK else places })
        fun shown() = search.state.value.remoteWorks.getValue(1).data?.points?.map { it.id }

        search.openRemoteWork(first)
        advanceUntilIdle()
        assertEquals(listOf("p"), shown())

        places = """[{"id":"p","geo":[10,20]},{"id":"q","geo":[11,21]}]"""
        search.openRemoteWork(first)
        assertTrue(search.state.value.remoteWorks.getValue(1).loading)
        assertEquals("What is known stays while the rest is asked for", listOf("p"), shown())
        search.openRemoteWork(first)
        advanceUntilIdle()
        assertEquals(listOf("p", "q"), shown())
        assertEquals("One request for the work and one for its places each time", 4, asked.size)

        search.openRemoteWork(first)
        advanceUntilIdle()
        assertEquals("The complete answer is reused", 4, asked.size)
    }

    @Test
    fun `without a stored copy a place keeps its position until the list leaves it out`() = runTest(dispatcher) {
        var places = PARTIAL_PLACES
        val search = search(drafts(), reply = { path -> 200 to if (path.endsWith("/lite")) WORK else places })
        fun shown() = search.state.value.remoteWorks.getValue(1).data?.points?.map { it.id to it.coordinate }

        search.openRemoteWork(first)
        advanceUntilIdle()
        assertEquals(listOf("p" to near.coordinate), shown())

        places = """[{"id":"p","geo":[10,null]},{"id":"q","geo":[11,21]}]"""
        search.openRemoteWork(first)
        advanceUntilIdle()
        assertEquals(listOf("q" to far.coordinate, "p" to near.coordinate), shown())

        places = """[{"id":"q","geo":[11,21]},{"id":"r","geo":[12,22]}]"""
        search.openRemoteWork(first)
        advanceUntilIdle()
        assertEquals(listOf("q" to far.coordinate, "r" to GeoPoint(12.0, 22.0)), shown())
    }

    @Test
    fun `a failed refresh keeps the places already shown unless the work is gone`() = runTest(dispatcher) {
        var status = 200
        val search = search(drafts(), reply = { path ->
            if (path.endsWith("/lite")) status to WORK else 200 to PARTIAL_PLACES
        })
        search.openRemoteWork(first)
        advanceUntilIdle()

        status = 503
        search.openRemoteWork(first)
        advanceUntilIdle()
        val kept = search.state.value.remoteWorks.getValue(1)
        assertEquals(2, asked.count { it.endsWith("/lite") })
        assertFalse(kept.loading)
        assertFalse(kept.failed)
        assertEquals(listOf("p"), kept.data?.points?.map { it.id })

        status = 404
        search.openRemoteWork(first)
        advanceUntilIdle()
        assertEquals(0, search.state.value.remoteWorks.getValue(1).data?.points?.size)
    }

    @Test
    fun `a failed Bangumi search says nothing about the chosen places`() = runTest(dispatcher) {
        val search = search(drafts(), status = 503)
        search.updateQuery("anything")
        search.search()
        advanceUntilIdle()

        assertEquals(BangumiSearch("anything", BangumiStatus.FAILED), search.state.value.bangumi)
        assertNull(search.state.value.errorMessage)
    }

    @Test
    fun `a phone without a network is told apart from a Bangumi that does not answer`() = runTest(dispatcher) {
        var isOffline = true
        val search = search(drafts(), status = 503, isOffline = { isOffline })
        search.updateQuery("anything")
        search.search()
        advanceUntilIdle()
        assertEquals(BangumiStatus.OFFLINE, search.state.value.bangumi?.status)

        isOffline = false
        search.search()
        assertEquals("asked once more", BangumiStatus.ASKING, search.state.value.bangumi?.status)
        advanceUntilIdle()
        assertEquals(BangumiStatus.FAILED, search.state.value.bangumi?.status)
    }

    @Test
    fun `what Bangumi found names the text it was asked for`() = runTest(dispatcher) {
        val search = search(drafts(), status = 200, body = TWO_WORKS_ONE_OF_THEM_TWICE)
        search.updateQuery("  synthetic ")
        search.search()
        assertEquals(BangumiSearch("synthetic"), search.state.value.bangumi)
        // Whatever is typed while Bangumi is thinking, the answer is not taken for one to that.
        search.updateQuery("something else")
        advanceUntilIdle()

        val answer = requireNotNull(search.state.value.bangumi)
        assertEquals("synthetic", answer.query)
        assertEquals(BangumiStatus.ANSWERED, answer.status)
        assertEquals("a list with one row twice cannot be shown", listOf(1L, 2L), answer.works.map { it.subjectId })
    }

    @Test
    fun `a question that is still being asked is not asked twice`() = runTest(dispatcher) {
        val search = search(drafts(), status = 200, body = NO_WORKS)
        search.updateQuery("anything")
        network.isSlow = true
        search.search()
        advanceUntilIdle()
        search.search()
        advanceUntilIdle()
        assertEquals("the first one is still on its way", 1, network.underway.size)

        network.answer()
        advanceUntilIdle()
        assertEquals(BangumiStatus.ANSWERED, search.state.value.bangumi?.status)
        assertEquals(1, asked.size)
        search.search()
        advanceUntilIdle()
        assertEquals("but it may be asked again later", 2, asked.size)
    }

    @Test
    fun `an answer that comes too late does not take the place of the next question`() = runTest(dispatcher) {
        val search = search(drafts(), status = 200, body = NO_WORKS)
        network.isSlow = true
        listOf("one", "two").forEach { text ->
            search.updateQuery(text)
            search.search()
            advanceUntilIdle()
        }

        network.underway.removeAt(0).run()
        advanceUntilIdle()
        assertEquals(BangumiSearch("two"), search.state.value.bangumi)
        network.answer()
        advanceUntilIdle()
        assertEquals(BangumiSearch("two", BangumiStatus.ANSWERED), search.state.value.bangumi)
    }

    @Test
    fun `nothing is asked while nothing is typed`() = runTest(dispatcher) {
        val search = search(drafts(), status = 200, body = NO_WORKS)
        search.updateQuery("  ")
        search.search()
        advanceUntilIdle()
        assertNull(search.state.value.bangumi)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `a new opening of the search starts empty`() = runTest(dispatcher) {
        val search = search(drafts(), status = 503)
        assertNull(search.state.value.searchOpening)
        search.startSearch()
        val first = search.state.value.searchOpening
        search.updateQuery("anything")
        network.isSlow = true
        search.search()
        advanceUntilIdle()

        // Bangumi has not answered yet, and nobody waits for it any more.
        search.startSearch()
        network.answer()
        advanceUntilIdle()
        val state = search.state.value
        assertEquals("", state.query)
        assertNull(state.bangumi)
        assertNotNull(first)
        assertNotNull(state.searchOpening)
        assertNotEquals(first, state.searchOpening)
    }

    private fun drafts(): PlannerDraftRepository {
        val scope = CoroutineScope(SupervisorJob() + dispatcher).also(scopes::add)
        return PlannerDraftRepository(storage, scope)
    }

    private fun search(
        drafts: PlannerDraftRepository,
        status: Int = 404,
        body: String = "{}",
        isOffline: () -> Boolean = { false },
        reply: (String) -> Pair<Int, String> = { status to body },
        classify: ((GeoPoint) -> TerritoryRegion?)? = null,
    ): SearchViewModel {
        val answer = Interceptor { chain ->
            val path = chain.request().url.encodedPath
            asked += path
            val (code, text) = reply(path)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("Synthetic").body(text.toResponseBody()).build()
        }
        val http = ApiHttpClient(
            UserAgentInterceptor("TEST_ONLY", "1", "mailto:test@example.invalid"),
            clientBuilder = OkHttpClient.Builder().dispatcher(Dispatcher(network)).addInterceptor(answer),
        )
        val places = PilgrimageRepository(AnitabiApi(http), NoCache, ApiHttpClient.defaultJson)
        return SearchViewModel(BangumiApi(http), places, drafts, classify, isOffline)
    }

    private companion object {
        const val WORK = """{"id":1,"pointsLength":2}"""
        const val PARTIAL_PLACES = """[{"id":"p","geo":[10,20]},{"id":"q","geo":[null,21]}]"""
        const val NO_WORKS = """{"total":0,"data":[]}"""
        const val TWO_WORKS_ONE_OF_THEM_TWICE =
            """{"total":3,"data":[{"id":1,"name":"Synthetic A"},{"id":2,"name":"Synthetic B"},{"id":1,"name":"Synthetic A"}]}"""
    }
}

private object NoCache : PilgrimageCacheDao {
    override suspend fun get(subjectId: Long): PilgrimageCacheEntity? = null
    override suspend fun upsert(entity: PilgrimageCacheEntity) = error("Nothing to keep")
}

/** Runs each call where it is made, so a test never waits for another thread. */
private class InPlaceExecutor : AbstractExecutorService() {
    /** While it is, every request stays [underway] until [answer]. */
    var isSlow = false
    val underway = mutableListOf<Runnable>()

    fun answer() {
        isSlow = false
        underway.toList().also { underway.clear() }.forEach(Runnable::run)
    }

    override fun execute(command: Runnable) {
        if (isSlow) underway += command else command.run()
    }

    override fun shutdown() = Unit
    override fun shutdownNow(): List<Runnable> = emptyList()
    override fun isShutdown() = false
    override fun isTerminated() = false
    override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
}
