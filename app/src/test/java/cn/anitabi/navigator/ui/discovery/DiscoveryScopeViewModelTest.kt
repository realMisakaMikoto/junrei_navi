package cn.anitabi.navigator.ui.discovery

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryCache
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoveryRepository
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySource
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.series.SeriesCatalogue
import cn.anitabi.navigator.data.series.SeriesGroup
import cn.anitabi.navigator.data.series.SeriesLookup
import cn.anitabi.navigator.data.series.SeriesResult
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Which works the map shows as cards open and close, with synthetic works and a scripted Bangumi. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryScopeViewModelTest {
    private val main = StandardTestDispatcher()
    private val stores = mutableListOf<ViewModelStore>()
    private val jobs = mutableListOf<Job>()
    private val preferences = Store()
    private val lookup = Lookup()

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() {
        runTest(main) {
            stores.forEach(ViewModelStore::clear)
            jobs.joinAll()
        }
        Dispatchers.resetMain()
    }

    private class Store : DiscoveryCameraStore {
        var pinned: List<Long> = emptyList()
        var auto = true
        override fun lastCamera(): DiscoveryCameraPosition? = null
        override fun saveCamera(camera: DiscoveryCameraPosition) = Unit
        override fun pinnedSubjects(): List<Long> = pinned
        override fun savePinnedSubjects(ids: List<Long>) { pinned = ids }
        override fun autoSeries(): Boolean = auto
        override fun saveAutoSeries(enabled: Boolean) { auto = enabled }
    }

    /** Works 1 and 2 are one series with 3 related; every other work stands alone. */
    private class Lookup : SeriesLookup {
        val series = SeriesGroup(listOf(1, 2), related = listOf(3))
        val asked = mutableListOf<Long>()
        val remembered = mutableMapOf<Long, SeriesGroup>()
        var answer: suspend (Long) -> SeriesResult = { id ->
            SeriesResult.Found(if (id in series.members) series else SeriesGroup(listOf(id)))
        }

        override suspend fun remembered(subjectId: Long): SeriesGroup? = remembered[subjectId]
        override suspend fun find(subjectId: Long, catalogue: SeriesCatalogue): SeriesResult {
            asked += subjectId
            return answer(subjectId)
        }
    }

    private val points = (1L..5L).flatMap { work ->
        listOf(DiscoveryPoint(work, "a", GeoPoint(work.toDouble(), 1.0)), DiscoveryPoint(work, "b", GeoPoint(work.toDouble(), 2.0)))
    }
    private val catalogue = DiscoverySnapshot(
        version = "100:synthetic-scope", modified = 100, pageSize = 1,
        subjects = (1L..5L).map { id -> DiscoverySubject(Anime(id, "W$id"), pointIds = listOf("$id::a", "$id::b")) } +
            DiscoverySubject(Anime(6, "W6")),
        points = points, loadedPages = (0..5).toSet(), endVersionVerified = true,
    )

    private suspend fun TestScope.viewModel(saved: SavedStateHandle = SavedStateHandle()): DiscoveryViewModel {
        val repository = DiscoveryRepository(object : DiscoverySource {
            override suspend fun index(cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun page(page: Int, cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun subject(subjectId: Long): JsonElement = awaitCancellation()
        }, object : DiscoveryCache {
            override fun read(): DiscoverySnapshot = catalogue
            override fun write(snapshot: DiscoverySnapshot) = Unit
        }, backgroundScope, now = { 0 }, requestIntervalMillis = 0)
        val vm = DiscoveryViewModel(repository, preferences, object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint = awaitCancellation()
        }, saved, preparationDispatcher = main, nearbyDispatcher = main, seriesLookup = lookup)
        stores += ViewModelStore().apply { put("scope-${stores.size}", vm) }
        jobs += requireNotNull(vm.viewModelScope.coroutineContext[Job])
        repository.initialize()
        vm.state.first { !it.dataPreparing && it.mapPoints.isNotEmpty() }
        runCurrent()
        return vm
    }

    private val DiscoveryViewModel.shown: Set<Long> get() = state.value.scope.shownIds

    private fun TestScope.settle() {
        advanceTimeBy(1_000)
        runCurrent()
    }

    @Test fun openingAWorkShowsItAloneThenWithItsSeriesAndBackShowsEverything() = runTest(main) {
        val vm = viewModel()
        vm.openSubject(1)
        assertEquals(setOf(1L), vm.shown)
        assertEquals(setOf("1::a", "1::b"), (vm.state.value.cameraCommand as DiscoveryCameraCommand.FitAll).pointIds)
        settle()
        assertEquals(setOf(1L, 2L), vm.shown)
        assertEquals(listOf(3L), vm.state.value.series!!.related)
        vm.backPanel()
        assertFalse(vm.state.value.scope.isLimited)
        assertNull(vm.state.value.series)
    }

    @Test fun theSeriesArrivesWithoutMovingTheMap() = runTest(main) {
        val vm = viewModel()
        vm.openSubject(1)
        val command = vm.state.value.cameraCommand!!
        vm.cameraCommandApplied(command.sequence, DiscoveryCameraPosition(GeoPoint(1.0, 1.0), 12f))
        val token = vm.state.value.viewportToken
        settle()
        assertEquals(setOf(1L, 2L), vm.shown)
        assertNull(vm.state.value.cameraCommand)
        // The area on screen has to be worked out again, though, for the dots that joined.
        assertTrue(vm.state.value.viewportToken.filterRevision > token.filterRevision)
        assertEquals(token.cameraRevision, vm.state.value.viewportToken.cameraRevision)
    }

    @Test fun aSeriesThePhoneKnowsIsThereAtOnce() = runTest(main) {
        lookup.remembered[1] = lookup.series
        val vm = viewModel()
        vm.openSubject(1)
        runCurrent()
        assertEquals(setOf(1L, 2L), vm.shown)
        settle()
        assertEquals(emptyList<Long>(), lookup.asked)
    }

    @Test fun leafingThroughWorksAsksOnlyAboutTheLast() = runTest(main) {
        val vm = viewModel()
        vm.openSubject(4)
        advanceTimeBy(200)
        vm.openSubject(5)
        advanceTimeBy(200)
        vm.openSubject(1)
        settle()
        assertEquals(listOf(1L), lookup.asked)
        assertEquals(setOf(1L, 2L), vm.shown)
    }

    @Test fun aLateAnswerForAClosedWorkIsDropped() = runTest(main) {
        val gate = CompletableDeferred<Unit>()
        lookup.answer = { id -> if (id == 1L) gate.await(); SeriesResult.Found(if (id == 1L) lookup.series else SeriesGroup(listOf(id))) }
        val vm = viewModel()
        vm.openSubject(1)
        settle()
        vm.openSubject(4)
        gate.complete(Unit)
        settle()
        assertEquals(setOf(4L), vm.shown)
    }

    @Test fun steppingThroughASeriesKeepsItOnTheMap() = runTest(main) {
        val vm = viewModel()
        vm.openSubject(1)
        settle()
        vm.openSubject(2)
        assertEquals(setOf(1L, 2L), vm.shown)
        // A failed second look does not take away what is known.
        lookup.answer = { SeriesResult.Failed }
        settle()
        assertEquals(setOf(1L, 2L), vm.shown)
        assertFalse(vm.state.value.series!!.failed)
    }

    @Test fun aFailedLookupLeavesTheWorkAloneAndCanBeRetried() = runTest(main) {
        val answer = lookup.answer
        lookup.answer = { SeriesResult.Failed }
        val vm = viewModel()
        vm.openSubject(1)
        settle()
        assertTrue(vm.state.value.series!!.failed)
        assertEquals(setOf(1L), vm.shown)
        lookup.answer = answer
        vm.retrySeries()
        assertFalse(vm.state.value.series!!.failed)
        settle()
        assertEquals(setOf(1L, 2L), vm.shown)
        // Nothing has failed any more, so there is nothing to ask again.
        vm.retrySeries()
        settle()
        assertEquals(listOf(1L, 1L), lookup.asked)
    }

    @Test fun switchedOffNobodyIsAskedAndTheWorkStandsAlone() = runTest(main) {
        preferences.auto = false
        lookup.remembered[1] = lookup.series
        val vm = viewModel()
        vm.openSubject(1)
        settle()
        assertEquals(setOf(1L), vm.shown)
        assertNull(vm.state.value.series)
        assertEquals(emptyList<Long>(), lookup.asked)
        vm.setAutoSeries(true)
        settle()
        assertEquals(setOf(1L, 2L), vm.shown)
        vm.setAutoSeries(false)
        assertEquals(setOf(1L), vm.shown)
        assertFalse(preferences.auto)
    }

    @Test fun pinnedWorksStayAfterTheCardIsClosedAndAfterARestart() = runTest(main) {
        val vm = viewModel()
        vm.openSubject(4)
        settle()
        vm.setPinned(listOf(4), pinned = true)
        vm.setPinned(listOf(1, 2), pinned = true)
        vm.backPanel()
        assertEquals(setOf(4L, 1L, 2L), vm.shown)
        assertEquals(listOf(4L, 1L, 2L), preferences.pinned)

        val restarted = viewModel()
        assertEquals(setOf(4L, 1L, 2L), restarted.shown)
        restarted.setPinned(listOf(1), pinned = false)
        assertEquals(setOf(4L, 2L), restarted.shown)
        restarted.clearPins()
        assertFalse(restarted.state.value.scope.isLimited)
        assertEquals(emptyList<Long>(), preferences.pinned)
    }

    @Test fun aPinTheDataNoLongerHasIsKeptButHidesNothing() = runTest(main) {
        preferences.pinned = listOf(99)
        val vm = viewModel()
        assertFalse(vm.state.value.scope.isLimited)
        assertEquals(listOf(99L), preferences.pinned)
    }

    @Test fun aWorkWithoutPlacesLeavesTheWholeMap() = runTest(main) {
        val vm = viewModel()
        vm.openSubject(6)
        settle()
        assertFalse(vm.state.value.scope.isLimited)
        assertNull(vm.state.value.cameraCommand)
        assertEquals(emptyList<Long>(), lookup.asked)
    }

    @Test fun anOpenWorkIsStillTheOneShownAfterTheAppWasKilled() = runTest(main) {
        val saved = SavedStateHandle()
        val vm = viewModel(saved)
        vm.openSubject(1)
        vm.openPoint("1::a")
        settle()
        val restored = viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        assertEquals(1L, restored.state.value.scope.openId)
        settle()
        assertEquals(setOf(1L, 2L), restored.shown)
    }

    @Test fun aCityIsFramedByItsPlacesWhileTheyAreHidden() = runTest(main) {
        val vm = viewModel()
        val city = DiscoveryCity("CityA", setOf("4::a", "5::b"), workCount = 2)
        vm.openCity(city)
        assertEquals(city.pointIds, (vm.state.value.cameraCommand as DiscoveryCameraCommand.FitAll).pointIds)
        vm.setPinned(listOf(1), pinned = true)
        vm.openCity(city)
        val command = vm.state.value.cameraCommand as DiscoveryCameraCommand.FitCoordinates
        assertEquals(setOf(GeoPoint(4.0, 1.0), GeoPoint(5.0, 2.0)), command.coordinates.toSet())
        assertEquals(setOf(1L), vm.shown)
    }

    @Test fun aPlaceOfAHiddenWorkIsShownWhileItsCardIsOpen() = runTest(main) {
        val vm = viewModel()
        vm.setPinned(listOf(1), pinned = true)
        vm.openTrip()
        vm.openPoint("4::a")
        assertEquals(setOf(1L, 4L), vm.shown)
        vm.backPanel()
        assertEquals(setOf(1L), vm.shown)
    }

    @Test fun onlyPlacesOnTheMapCanBeFramedOrVisible() = runTest(main) {
        val vm = viewModel()
        vm.setPinned(listOf(1), pinned = true)
        vm.fitAll()
        assertEquals(setOf("1::a", "1::b"), (vm.state.value.cameraCommand as DiscoveryCameraCommand.FitAll).pointIds)
        vm.cameraCommandApplied(vm.state.value.cameraCommand!!.sequence, DiscoveryCameraPosition(GeoPoint(1.0, 1.0), 12f))
        assertFalse(vm.viewportCalculated(vm.state.value.viewportToken, setOf("4::a")))
        assertTrue(vm.viewportCalculated(vm.state.value.viewportToken, setOf("1::a")))
    }
}
