package cn.anitabi.navigator.ui.discovery

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryCache
import cn.anitabi.navigator.data.discovery.DiscoveryRepository
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySource
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Card layer actions added for the v0.3 home. No data is loaded; only panel state is checked. */
class HomeLayerViewModelTest {
    private val main = StandardTestDispatcher()
    private val stores = mutableListOf<ViewModelStore>()
    private val jobs = mutableListOf<Job>()

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() {
        // Work on another dispatcher resumes on Main. Wait for the cleared view models to finish
        // before removing Main, or that resume fails in whichever test runs next.
        runTest(main) {
            stores.forEach(ViewModelStore::clear)
            jobs.joinAll()
        }
        Dispatchers.resetMain()
    }

    private class Store(var recent: List<Long> = emptyList()) : DiscoveryCameraStore {
        override fun lastCamera(): DiscoveryCameraPosition? = null
        override fun saveCamera(camera: DiscoveryCameraPosition) = Unit
        override fun recentSubjects(): List<Long> = recent
        override fun saveRecentSubjects(ids: List<Long>) { recent = ids }
    }

    private fun TestScope.viewModel(
        store: Store = Store(),
        saved: SavedStateHandle = SavedStateHandle(),
        location: suspend () -> GeoPoint = { awaitCancellation() },
    ): DiscoveryViewModel {
        val repository = DiscoveryRepository(object : DiscoverySource {
            override suspend fun index(cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun page(page: Int, cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun subject(subjectId: Long): JsonElement = awaitCancellation()
        }, object : DiscoveryCache {
            override fun read(): DiscoverySnapshot? = null
            override fun write(snapshot: DiscoverySnapshot) = Unit
        }, backgroundScope, now = { 0 }, requestIntervalMillis = 0)
        val vm = DiscoveryViewModel(repository, store, object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint = location()
        }, saved, preparationDispatcher = main, nearbyDispatcher = main)
        stores += ViewModelStore().apply { put("home-${stores.size}", vm) }
        jobs += requireNotNull(vm.viewModelScope.coroutineContext[Job])
        return vm
    }

    @Test fun layersOpenAtTheirOwnStagesAndGoBackInOrder() = runTest(main) {
        val vm = viewModel()
        vm.openSearch()
        assertEquals(DiscoveryPanel.Search, vm.state.value.panel.current)
        assertEquals(PanelDetent.EXPANDED, vm.state.value.panel.presentation.detent)
        vm.openSubject(7)
        vm.openTrip()
        assertEquals(DiscoveryPanel.Trip, vm.state.value.panel.current)
        assertEquals(PanelDetent.HALF, vm.state.value.panel.presentation.detent)
        vm.backPanel()
        assertEquals(DiscoveryPanel.Subject(7), vm.state.value.panel.current)
        vm.backPanel()
        assertEquals(DiscoveryPanel.Search, vm.state.value.panel.current)
        vm.openHome()
        assertEquals(DiscoveryPanel.Overview, vm.state.value.panel.current)
        assertFalse(vm.state.value.panel.canGoBack)
    }

    @Test fun homeOpensFromItsTopHoweverItWasLeft() = runTest(main) {
        val vm = viewModel()
        vm.rememberPanel(PanelPresentation(PanelDetent.COLLAPSED, firstVisibleItem = 4, scrollOffset = 30))
        vm.openTrip()
        vm.openHome()
        assertEquals(PanelPresentation(PanelDetent.HALF), vm.state.value.panel.presentation)

        vm.setDetent(PanelDetent.COLLAPSED)
        vm.openHome()
        assertEquals(PanelDetent.HALF, vm.state.value.panel.presentation.detent)
    }

    @Test fun aNewSearchStartsAtTheTopButAResultComesBackToItsPlaceInTheList() = runTest(main) {
        val vm = viewModel()
        vm.openSearch()
        val left = PanelPresentation(PanelDetent.EXPANDED, firstVisibleItem = 12, scrollOffset = 30)
        vm.rememberPanel(left)
        vm.openSubject(7)
        vm.backPanel()
        assertEquals(left, vm.state.value.panel.presentation)
        vm.backPanel()
        vm.openSearch()
        assertEquals(PanelPresentation(PanelDetent.EXPANDED), vm.state.value.panel.presentation)
    }

    @Test fun aCityFoundInTheSearchLeadsBackToTheSearch() = runTest(main) {
        val vm = viewModel()
        val city = DiscoveryCity("CityA", setOf("1::a"), workCount = 1)
        vm.openSearch()
        val left = PanelPresentation(PanelDetent.EXPANDED, firstVisibleItem = 12, scrollOffset = 30)
        vm.rememberPanel(left)
        vm.openCity(city)
        assertEquals(DiscoveryPanel.Overview, vm.state.value.panel.current)
        vm.backPanel()
        assertEquals(DiscoveryPanel.Search, vm.state.value.panel.current)
        assertEquals(left, vm.state.value.panel.presentation)

        vm.openCity(city)
        vm.openHome()
        assertFalse("Coming home from a trip is a new start", vm.state.value.panel.canGoBack)
        vm.openCity(city)
        assertFalse("On the home card a city is only a move of the map", vm.state.value.panel.canGoBack)
    }

    @Test fun stageChangesStayWithTheirLayer() = runTest(main) {
        val vm = viewModel()
        vm.openTrips()
        vm.setDetent(PanelDetent.EXPANDED)
        assertEquals(PanelDetent.EXPANDED, vm.state.value.panel.presentation.detent)
        vm.setDetent(PanelDetent.COLLAPSED)
        assertEquals(PanelDetent.COLLAPSED, vm.state.value.panel.presentation.detent)
        vm.backPanel()
        assertEquals(PanelDetent.HALF, vm.state.value.panel.presentation.detent)
    }

    @Test fun stageChangeInvalidatesTheViewportOnlyWhenTheStageChanges() = runTest(main) {
        val vm = viewModel()
        val token = vm.state.value.viewportToken
        vm.setDetent(vm.state.value.panel.presentation.detent)
        assertEquals(token, vm.state.value.viewportToken)
        vm.setDetent(PanelDetent.COLLAPSED)
        assertTrue(vm.state.value.viewportToken != token)
    }

    @Test fun recentWorksAreSavedMostRecentFirst() = runTest(main) {
        val store = Store()
        val vm = viewModel(store)
        vm.openSubject(1)
        vm.openSubject(2)
        vm.openSubject(1)
        assertEquals(listOf(1L, 2L), vm.state.value.recentSubjectIds)
        assertEquals(listOf(1L, 2L), store.recent)
        assertEquals(listOf(1L, 2L), viewModel(store).state.value.recentSubjectIds)
    }

    @Test fun mapRetryClearsTheFailure() = runTest(main) {
        val vm = viewModel()
        vm.mapUnavailable()
        assertTrue(vm.state.value.mapFailed)
        assertTrue(vm.state.value.listMode)
        val token = vm.state.value.viewportToken
        vm.retryMap()
        assertFalse(vm.state.value.mapFailed)
        assertFalse(vm.state.value.listMode)
        assertNull(vm.state.value.message)
        assertTrue(vm.state.value.viewportToken != token)
    }

    @Test fun messageCanBeDismissed() = runTest(main) {
        // A failed location fix is the one action that still reports through a message.
        val vm = viewModel(location = { error("no fix") })
        vm.setForeground(true)
        vm.locate()
        runCurrent()
        assertTrue(vm.state.value.message != null)
        vm.clearMessage()
        assertNull(vm.state.value.message)
        // Stop periodic location work so the virtual clock can finish.
        vm.setForeground(false)
        runCurrent()
    }

    @Test fun mapFailureShowsInTheMapAreaInsteadOfAMessage() = runTest(main) {
        val vm = viewModel()
        vm.mapUnavailable()
        assertTrue(vm.state.value.mapFailed)
        assertNull(vm.state.value.message)
    }

    @Test fun newLayersSurviveProcessDeath() = runTest(main) {
        val saved = SavedStateHandle()
        val vm = viewModel(saved = saved)
        vm.openSearch()
        vm.openRemoteWorkLayer(42)
        vm.setDetent(PanelDetent.EXPANDED)
        runCurrent()
        val restored = viewModel(saved = SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Search, DiscoveryPanel.RemoteWork(42)), restored.state.value.panel.stack)
        assertEquals(PanelDetent.EXPANDED, restored.state.value.panel.presentation.detent)
    }
}
