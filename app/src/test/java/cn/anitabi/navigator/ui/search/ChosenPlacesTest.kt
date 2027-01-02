package cn.anitabi.navigator.ui.search

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.data.local.PilgrimageCacheDao
import cn.anitabi.navigator.data.local.PilgrimageCacheEntity
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.anitabi.AnitabiApi
import cn.anitabi.navigator.data.network.bangumi.BangumiApi
import cn.anitabi.navigator.data.repository.MemoryDraftStorage
import cn.anitabi.navigator.data.repository.PilgrimageRepository
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** What becomes of the start, the end and the user's order when places leave the trip or join it. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChosenPlacesTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val work = Anime(1, "Synthetic")
    private val storage = MemoryDraftStorage()
    private val drafts by lazy { PlannerDraftRepository(storage, scope) }
    private val search by lazy { searchFor(drafts) }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `an end that was taken out does not make the start the end`() = runTest(dispatcher) {
        choose("a", "b", "c")
        set { copy(startPointId = "1::c", fixedEndPointId = "1::b", endPolicy = EndPolicy.FIXED) }

        takeOut("b")

        assertEquals("1::c", draft.startPointId)
        assertEquals("1::a", draft.fixedEndPointId)
        assertEquals(EndPolicy.FIXED, draft.endPolicy)
        assertEquals(listOf("1::c", "1::a"), draft.manualOrderPointIds)
    }

    @Test
    fun `a trip down to its end and then longer again does not begin where it ends`() = runTest(dispatcher) {
        choose("a", "b")
        set { copy(endPolicy = EndPolicy.FIXED) }
        assertEquals("1::b", draft.fixedEndPointId)

        takeOut("a")
        assertEquals("1::b", draft.startPointId)
        assertNull("The only place is the start, so the end is free", draft.fixedEndPointId)
        assertEquals(EndPolicy.OPEN, draft.endPolicy)

        choose("c")
        assertEquals("1::b", draft.startPointId)
        assertEquals("1::c", draft.fixedEndPointId)
        assertEquals(listOf("1::b", "1::c"), draft.manualOrderPointIds)
    }

    @Test
    fun `the user's own order stays when its first place is taken out`() = runTest(dispatcher) {
        choose("a", "c", "b")
        set { copy(manualOrderPointIds = listOf("1::a", "1::b", "1::c"), manualOrderRequested = true) }

        takeOut("a")

        assertEquals("1::b", draft.startPointId)
        assertEquals("1::c", draft.fixedEndPointId)
        assertEquals(listOf("1::b", "1::c"), draft.manualOrderPointIds)
    }

    @Test
    fun `the user's own order stays when its last place is taken out`() = runTest(dispatcher) {
        choose("a", "b", "c", "d")
        set {
            copy(
                manualOrderPointIds = listOf("1::a", "1::d", "1::b", "1::c"),
                manualOrderRequested = true, fixedEndPointId = "1::c", endPolicy = EndPolicy.FIXED,
            )
        }

        takeOut("c")

        assertEquals("1::b", draft.fixedEndPointId)
        assertEquals(listOf("1::a", "1::d", "1::b"), draft.manualOrderPointIds)
    }

    @Test
    fun `another place joins before a chosen end and changes neither end of the trip`() = runTest(dispatcher) {
        choose("a", "b", "c")
        set { copy(startPointId = "1::b", fixedEndPointId = "1::a", endPolicy = EndPolicy.FIXED) }

        choose("d")

        assertEquals("1::b", draft.startPointId)
        assertEquals("1::a", draft.fixedEndPointId)
        assertEquals(listOf("1::b", "1::c", "1::d", "1::a"), draft.manualOrderPointIds)
    }

    @Test
    fun `a trip from the current position keeps beginning there`() = runTest(dispatcher) {
        choose("a", "b")
        set { copy(startPointId = null, useCurrentLocation = true, endPolicy = EndPolicy.FIXED) }

        takeOut("b")

        assertNull(draft.startPointId)
        assertEquals("1::a", draft.fixedEndPointId)
        assertEquals(EndPolicy.FIXED, draft.endPolicy)
    }

    @Test
    fun `batch undo preserves the initial shot and independent work`() = runTest(dispatcher) {
        choose("1")
        val all = (1..384).map { work to PilgrimagePoint("$it", "Shot $it", GeoPoint(10.0, 20.0)) }
        search.addSelections(all)
        advanceUntilIdle()
        assertEquals(384, draft.selectedPoints.size)
        search.selectDiscoveryPoints(Anime(2, "B"), listOf(all.first().second))
        advanceUntilIdle()
        assertEquals(383, search.undoWork(1))
        advanceUntilIdle()
        assertEquals(setOf("1::1", "2::1"), search.state.value.selectedPointIds)
    }

    @Test
    fun `manual retoggles survive undo even after an empty draft`() = runTest(dispatcher) {
        choose("a", "b", "c")
        assertEquals(3, search.removeWork(1))
        advanceUntilIdle()
        assertNull(drafts.state.value.draft)
        choose("a")
        takeOut("a")
        assertEquals(2, search.undoWork(1))
        advanceUntilIdle()
        assertEquals(setOf("1::b", "1::c"), search.state.value.selectedPointIds)
        search.addSelections(listOf(work to PilgrimagePoint("a", "A", GeoPoint(10.0, 20.0))))
        advanceUntilIdle()
        takeOut("a")
        choose("a")
        assertEquals(0, search.undoWork(1))
        assertEquals(3, draft.selectedPoints.size)
    }

    @Test
    fun `area then work then two undos preserve the original shot across a restart`() = runTest(dispatcher) {
        choose("1")
        val all = (1..114).map { work to PilgrimagePoint("$it", "Shot $it", GeoPoint(10.0, 20.0)) }
        val original = draft.selectedPoints.single()
        search.addSelections(all.take(14))
        advanceUntilIdle()
        assertEquals(14, draft.selectedPoints.size)
        search.addSelections(all)
        advanceUntilIdle()
        assertEquals(114, draft.selectedPoints.size)
        assertEquals(listOf(13, 100), draft.addedBatches.getValue(1L).map { it.size })
        assertEquals(true, drafts.flush())
        val restoredDrafts = PlannerDraftRepository(storage, scope)
        val restored = searchFor(restoredDrafts)
        advanceUntilIdle()
        assertEquals(100, restored.undoWork(1))
        advanceUntilIdle()
        assertEquals(14, restored.state.value.selectedPointIds.size)
        assertEquals(13, restored.undoWork(1))
        advanceUntilIdle()
        assertEquals(listOf(original), restoredDrafts.state.value.draft?.selectedPoints)
        assertEquals(0, restored.undoWork(1))
    }

    @Test
    fun `retoggling a shot in an earlier batch protects it from both undo actions`() = runTest(dispatcher) {
        val all = (1..4).map { work to PilgrimagePoint("$it", "Shot $it", GeoPoint(10.0, 20.0)) }
        search.addSelections(all.take(2))
        search.addSelections(all)
        advanceUntilIdle()
        takeOut("1")
        choose("1")
        assertEquals(2, search.undoWork(1))
        assertEquals(1, search.undoWork(1))
        advanceUntilIdle()
        assertEquals(setOf("1::1"), search.state.value.selectedPointIds)
    }

    private val draft: PlannerDraft get() = requireNotNull(drafts.state.value.draft)

    private fun TestScope.choose(vararg ids: String) {
        search.selectDiscoveryPoints(work, ids.map { PilgrimagePoint(it, "Place $it", GeoPoint(10.0 + it[0].code / 1000.0, 20.0)) })
        advanceUntilIdle()
    }

    private fun TestScope.takeOut(id: String) {
        search.togglePoint("1::$id")
        advanceUntilIdle()
    }

    /** A change in the settings of the planner. */
    private fun set(change: PlannerDraft.() -> PlannerDraft) {
        drafts.update(draft.draftId) { it.change().withValidEndpointOrder() }
    }
}

/** A search whose services are never asked. */
internal fun searchFor(drafts: PlannerDraftRepository): SearchViewModel {
    val http = ApiHttpClient(UserAgentInterceptor("TEST_ONLY", "1", "mailto:test@example.invalid"))
    val nothingKept = object : PilgrimageCacheDao {
        override suspend fun get(subjectId: Long): PilgrimageCacheEntity? = null
        override suspend fun upsert(entity: PilgrimageCacheEntity) = error("Nothing to keep")
    }
    return SearchViewModel(BangumiApi(http), PilgrimageRepository(AnitabiApi(http), nothingKept, ApiHttpClient.defaultJson), drafts)
}
