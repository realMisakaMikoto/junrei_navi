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
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Which card a tap on the map opens, over which others, and what of it is there after a restart. The places are made up. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryMapTapViewModelTest {
    private val main = StandardTestDispatcher()
    private val stores = mutableListOf<ViewModelStore>()
    private val jobs = mutableListOf<Job>()

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() {
        runTest(main) {
            stores.forEach(ViewModelStore::clear)
            jobs.joinAll()
        }
        Dispatchers.resetMain()
    }

    private val catalogue = DiscoverySnapshot(
        version = "100:synthetic-taps", modified = 100, pageSize = 1,
        subjects = listOf(DiscoverySubject(Anime(1, "W1"), pointIds = listOf("1::a", "1::b", "1::c", "1::d"))),
        points = listOf("a", "b", "c", "d").mapIndexed { index, id -> DiscoveryPoint(1, id, GeoPoint(1.0, index.toDouble())) },
        loadedPages = setOf(0), endVersionVerified = true,
    )

    private suspend fun TestScope.viewModel(
        saved: SavedStateHandle = SavedStateHandle(),
        catalogue: DiscoverySnapshot = this@DiscoveryMapTapViewModelTest.catalogue,
    ): DiscoveryViewModel {
        val repository = DiscoveryRepository(object : DiscoverySource {
            override suspend fun index(cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun page(page: Int, cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun subject(subjectId: Long): JsonElement = awaitCancellation()
        }, object : DiscoveryCache {
            override fun read(): DiscoverySnapshot = catalogue
            override fun write(snapshot: DiscoverySnapshot) = Unit
        }, backgroundScope, now = { 0 }, requestIntervalMillis = 0)
        val vm = DiscoveryViewModel(repository, object : DiscoveryCameraStore {
            override fun lastCamera(): DiscoveryCameraPosition? = null
            override fun saveCamera(camera: DiscoveryCameraPosition) = Unit
        }, object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint = awaitCancellation()
        }, saved, preparationDispatcher = main, nearbyDispatcher = main)
        stores += ViewModelStore().apply { put("taps-${stores.size}", vm) }
        jobs += requireNotNull(vm.viewModelScope.coroutineContext[Job])
        repository.initialize()
        vm.state.first { !it.dataPreparing && it.mapPoints.isNotEmpty() }
        runCurrent()
        return vm
    }

    /** What Android hands to the app it starts again after ending it in the background. */
    private fun SavedStateHandle.afterProcessDeath() = SavedStateHandle(keys().associateWith { get<Any>(it) })

    private val DiscoveryViewModel.stack: List<DiscoveryPanel> get() = state.value.panel.stack
    private val DiscoveryViewModel.presentation: PanelPresentation get() = state.value.panel.presentation

    @Test fun goingFromDotToDotIsOneStepBack() = runTest(main) {
        val vm = viewModel()
        listOf("1::a", "1::b", "1::c", "1::d").forEach { vm.openPoint(it, fromMap = true) }
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Point("1::d")), vm.stack)
        val focus = vm.state.value.cameraCommand as DiscoveryCameraCommand.Focus
        assertEquals("1::d", focus.pointId)
        assertTrue("What was tapped is in view already", focus.minimallyPan)
        vm.backPanel()
        assertEquals(listOf(DiscoveryPanel.Overview), vm.stack)
    }

    @Test fun placesOpenedFromListsKeepTheirSteps() = runTest(main) {
        val vm = viewModel()
        vm.openSubject(1)
        vm.openPoint("1::a")
        vm.openPoint("1::b", fromMap = true)
        vm.openPoint("1::c", fromMap = true)
        assertEquals(
            listOf(DiscoveryPanel.Overview, DiscoveryPanel.Subject(1), DiscoveryPanel.Point("1::a"), DiscoveryPanel.Point("1::c")),
            vm.stack,
        )
    }

    @Test fun aPlaceTuckedAwayComesUpWhenItIsTappedAgain() = runTest(main) {
        val vm = viewModel()
        vm.openPoint("1::a", fromMap = true)
        vm.setDetent(PanelDetent.COLLAPSED)
        vm.openPoint("1::a", fromMap = true)
        assertEquals(PanelDetent.HALF, vm.presentation.detent)
        assertEquals(2, vm.stack.size)
    }

    /** The place of the trip is of another work than the one kept on the map, and shares its spot. */
    @Test fun thePlacesOfAListedSpotStayOnTheMap() = runTest(main) {
        val spot = listOf("2::a", "2::b")
        val vm = viewModel(
            catalogue = catalogue.copy(
                subjects = catalogue.subjects + DiscoverySubject(Anime(2, "W2"), pointIds = spot),
                points = catalogue.points + listOf("a", "b").map { DiscoveryPoint(2, it, GeoPoint(2.0, 2.0)) },
                loadedPages = setOf(0, 1),
            ),
        )
        vm.setPinned(listOf(1), true)
        vm.openPoint("2::a")
        assertEquals(setOf(1L, 2L), vm.state.value.scope.shownIds)

        vm.openOverlap(spot)
        assertEquals("they are still there", setOf(1L, 2L), vm.state.value.scope.shownIds)
        vm.backPanel()
        assertEquals(DiscoveryPanel.Point("2::a"), vm.stack.last())
        vm.backPanel()
        assertEquals(setOf(1L), vm.state.value.scope.shownIds)
    }

    @Test fun theListOfEverySpotOpensAtItsTop() = runTest(main) {
        val vm = viewModel()
        vm.openOverlap(listOf("1::a", "1::b"))
        assertEquals(DiscoveryPanel.Overlap, vm.stack.last())
        vm.rememberPanel(PanelPresentation(PanelDetent.EXPANDED, firstVisibleItem = 1, scrollOffset = 20))
        vm.openOverlap(listOf("1::c", "1::d"))
        assertEquals(listOf("1::c", "1::d"), vm.state.value.overlapIds)
        assertEquals(PanelPresentation(PanelDetent.HALF), vm.presentation)
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Overlap), vm.stack)
    }

    @Test fun theListAtOneSpotIsThereAfterProcessDeath() = runTest(main) {
        val saved = SavedStateHandle()
        viewModel(saved).openOverlap(listOf("1::a", "1::b"))
        val restored = viewModel(saved.afterProcessDeath())
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Overlap), restored.stack)
        assertEquals(listOf("1::a", "1::b"), restored.state.value.overlapIds)
        restored.openPoint("1::c", fromMap = true)
        assertEquals("It still gives way to the next tap", listOf(DiscoveryPanel.Overview, DiscoveryPanel.Point("1::c")), restored.stack)
    }
}
