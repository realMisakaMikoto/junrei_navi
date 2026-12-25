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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What becomes of a camera move, of the card and of the works around when the user goes on before
 * the map has arrived. The works, their places and the own position are made up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryCameraViewModelTest {
    private val main = StandardTestDispatcher()
    private val stores = mutableListOf<ViewModelStore>()
    private val jobs = mutableListOf<Job>()
    private val here = GeoPoint(10.0, 20.0)
    private val before = DiscoveryCameraPosition(GeoPoint(1.0, 1.0), 12f, bearing = 30f)
    private val there = DiscoveryCameraPosition(here, 16f, bearing = 30f)

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() = Dispatchers.resetMain()

    /** On the map the own position is read again and again, so the view models go before the clock runs out. */
    private fun mapTest(body: suspend TestScope.() -> Unit) = runTest(main) {
        try {
            body()
        } finally {
            withContext(NonCancellable) {
                stores.forEach(ViewModelStore::clear)
                jobs.joinAll()
            }
        }
    }

    private class Store(var camera: DiscoveryCameraPosition?) : DiscoveryCameraStore {
        override fun lastCamera(): DiscoveryCameraPosition? = camera
        override fun saveCamera(camera: DiscoveryCameraPosition) { this.camera = camera }
    }

    /** Works 1 to 3 have two places each, work 4 has none. */
    private val catalogue = DiscoverySnapshot(
        version = "100:synthetic-camera", modified = 100, pageSize = 1,
        subjects = (1L..3L).map { id -> DiscoverySubject(Anime(id, "W$id"), pointIds = listOf("$id::a", "$id::b")) } +
            DiscoverySubject(Anime(4, "W4")),
        points = (1L..3L).flatMap { work ->
            listOf(DiscoveryPoint(work, "a", GeoPoint(work.toDouble(), 1.0)), DiscoveryPoint(work, "b", GeoPoint(work.toDouble(), 2.0)))
        },
        loadedPages = (0..3).toSet(), endVersionVerified = true,
    )

    /** [saved] is what Android kept of an app it has ended; a new one is a start from nothing. */
    private suspend fun TestScope.viewModel(
        store: Store = Store(null),
        saved: SavedStateHandle = SavedStateHandle(),
        places: DiscoverySnapshot = catalogue,
    ): DiscoveryViewModel {
        val repository = DiscoveryRepository(object : DiscoverySource {
            override suspend fun index(cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun page(page: Int, cacheToken: String): JsonElement = awaitCancellation()
            override suspend fun subject(subjectId: Long): JsonElement = awaitCancellation()
        }, object : DiscoveryCache {
            override fun read(): DiscoverySnapshot = places
            override fun write(snapshot: DiscoverySnapshot) = Unit
        }, backgroundScope, now = { 0 }, requestIntervalMillis = 0)
        val vm = DiscoveryViewModel(repository, store, object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint = here
        }, saved, preparationDispatcher = main, nearbyDispatcher = main)
        stores += ViewModelStore().apply { put("camera-${stores.size}", vm) }
        jobs += requireNotNull(vm.viewModelScope.coroutineContext[Job])
        repository.initialize()
        vm.state.first { !it.dataPreparing && it.mapPoints.isNotEmpty() }
        runCurrent()
        return vm
    }

    /** A view model whose map showed [from] and is on its way to the own position. */
    private suspend fun TestScope.flying(store: Store, from: DiscoveryCameraPosition = before): DiscoveryViewModel {
        val vm = viewModel(store)
        vm.state.value.cameraCommand?.let { vm.cameraCommandApplied(it.sequence, from) }
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertEquals(here, (vm.state.value.cameraCommand as DiscoveryCameraCommand.Locate).coordinate)
        return vm
    }

    private val DiscoveryViewModel.command: DiscoveryCameraCommand? get() = state.value.cameraCommand
    private val DiscoveryViewModel.detent: PanelDetent get() = state.value.panel.presentation.detent

    @Test fun whoLeavesTheMapInFlightFindsWhereItWasGoing() = mapTest {
        val ways = mapOf<String, (DiscoveryViewModel) -> Unit>(
            "another screen" to { it.mapDetached() },
            "the background" to { it.setForeground(false) },
            "a map that is not seen" to { it.setMapLocationActive(false) },
        )
        for ((name, goTo) in ways) {
            val store = Store(before)
            val vm = flying(store)
            goTo(vm)
            assertEquals(name, there, (vm.command as DiscoveryCameraCommand.Restore).camera)
            assertEquals(name, there, vm.state.value.camera)
            assertEquals("$name, and the app is started anew", there, store.camera)
        }
    }

    /** The app was ended in the background after [used] and is opened again from the recent apps. */
    private suspend fun TestScope.restoredAfter(used: (DiscoveryViewModel) -> Unit): DiscoveryViewModel {
        val saved = SavedStateHandle()
        used(viewModel(saved = saved))
        val vm = viewModel(Store(before), saved)
        vm.setMapLocationActive(true)
        vm.initializeLocation(hasPermission = true)
        runCurrent()
        assertEquals(here, vm.state.value.location)
        return vm
    }

    @Test fun anAppEndedInTheBackgroundComesBackToTheMapTheUserLeft() = mapTest {
        val ways = mapOf<String, (DiscoveryViewModel) -> Unit>(
            "a work far away" to { it.openSubject(2) },
            "a place on the map" to { it.openPoint("2::a", fromMap = true) },
            "a map moved by hand" to { it.manualMove() },
            "a map moved after the own position was found" to { it.locate(); it.manualMove() },
        )
        for ((name, used) in ways) {
            val vm = restoredAfter(used)
            assertEquals(name, before, (vm.command as? DiscoveryCameraCommand.Restore)?.camera)
        }
    }

    @Test fun aMapNobodyMovedStillOpensAtTheOwnPosition() = mapTest {
        val ways = mapOf<String, (DiscoveryViewModel) -> Unit>(
            "nothing was done" to { },
            "only a card was opened" to { it.openTrips() },
            "the own position was the last thing asked for" to { it.openSubject(2); it.locate() },
        )
        for ((name, used) in ways) {
            assertEquals(name, here, (restoredAfter(used).command as? DiscoveryCameraCommand.Locate)?.coordinate)
        }
    }

    @Test fun aCloserViewStaysAsCloseForWhoeverIsBack() = mapTest {
        val store = Store(before)
        val vm = flying(store, from = before.copy(zoom = 18f))
        vm.mapDetached()
        assertEquals(18f, store.camera!!.zoom)
    }

    @Test fun leavingAMapAtRestKeepsWhatItShows() = mapTest {
        val store = Store(before)
        val vm = flying(store)
        vm.cameraCommandApplied(vm.command!!.sequence, there)
        val looked = DiscoveryCameraPosition(GeoPoint(5.0, 5.0), 14f)
        vm.manualMove()
        vm.cameraChanged(looked)
        vm.mapDetached()
        assertEquals(looked, (vm.command as DiscoveryCameraCommand.Restore).camera)
        assertEquals(looked, store.camera)
    }

    @Test fun aLostPermissionEndsTheFlightWithoutKeepingThePosition() = mapTest {
        val store = Store(before)
        val vm = flying(store)
        vm.initializeLocation(hasPermission = false)
        assertNull(vm.command)
        assertEquals(before, vm.state.value.camera)
        assertEquals(before, store.camera)
    }

    @Test fun turningNorthUpInFlightGoesThereAtOnce() = mapTest {
        val vm = flying(Store(before))
        vm.resetBearing()
        assertEquals(there.copy(bearing = 0f), (vm.command as DiscoveryCameraCommand.Restore).camera)
        vm.cameraCommandApplied(vm.command!!.sequence, there.copy(bearing = 0f))
        vm.resetBearing()
        assertTrue("At rest it only turns", vm.command is DiscoveryCameraCommand.ResetBearing)
    }

    @Test fun lookingAtACardDoesNotStopTheFlight() = mapTest {
        val vm = flying(Store(before))
        val flight = vm.command
        vm.openSearch()
        vm.openTrip()
        vm.openTrips()
        vm.openShown()
        vm.setDetent(PanelDetent.EXPANDED)
        vm.backPanel()
        vm.openSubject(4)
        assertSame("Nor does a work without a place to show", flight, vm.command)
    }

    @Test fun framingBringsAFullHeightCardDownToHalf() = mapTest {
        val vm = viewModel()
        vm.setDetent(PanelDetent.EXPANDED)
        vm.openCity(DiscoveryCity("CityA", setOf("1::a", "2::a"), workCount = 2))
        assertEquals(PanelDetent.HALF, vm.detent)
        assertEquals(setOf("1::a", "2::a"), (vm.command as DiscoveryCameraCommand.FitAll).pointIds)

        vm.openSubject(1)
        vm.setDetent(PanelDetent.EXPANDED)
        vm.fitAll(setOf("1::a", "1::b"))
        assertEquals(PanelDetent.HALF, vm.detent)
        assertEquals(setOf("1::a", "1::b"), (vm.command as DiscoveryCameraCommand.FitAll).pointIds)

        vm.setDetent(PanelDetent.EXPANDED)
        vm.backPanel()
        vm.openSubject(1)
        assertEquals("Also when the work was last left at full height", PanelDetent.HALF, vm.detent)
    }

    @Test fun framingLeavesACardThatMakesRoomAlone() = mapTest {
        val vm = viewModel()
        vm.openSubject(1)
        vm.setDetent(PanelDetent.COLLAPSED)
        vm.fitAll(setOf("1::a", "1::b"))
        assertEquals(PanelDetent.COLLAPSED, vm.detent)
    }

    @Test fun aCityIsFramedAlsoWhenItsPlacesAreNotOnTheMap() = mapTest {
        val vm = viewModel()
        vm.setPinned(listOf(1), pinned = true)
        vm.setDetent(PanelDetent.EXPANDED)
        vm.openCity(DiscoveryCity("CityB", setOf("2::a", "3::b"), workCount = 2))
        assertEquals(listOf(GeoPoint(2.0, 1.0), GeoPoint(3.0, 2.0)), (vm.command as DiscoveryCameraCommand.FitCoordinates).coordinates)
        assertEquals(PanelDetent.HALF, vm.detent)
    }

    /** The works named after a city go on to other places. With all of them on it, the map would show half the world. */
    @Test fun aCityIsFramedWithoutWhatItsWorksShowElsewhere() = mapTest {
        val abroad = DiscoveryPoint(3, "a", GeoPoint(51.5, 0.0))
        val travelling = catalogue.copy(points = catalogue.points.map { if (it.id == abroad.id) abroad else it })
        val vm = viewModel(places = travelling)
        val city = DiscoveryCity("CityA", travelling.points.map { it.id }.toSet(), workCount = 1)
        vm.openCity(city)
        assertEquals(city.pointIds - abroad.id, (vm.command as DiscoveryCameraCommand.FitAll).pointIds)

        vm.setPinned(listOf(1), pinned = true)
        vm.openCity(city)
        assertFalse(abroad.coordinate in (vm.command as DiscoveryCameraCommand.FitCoordinates).coordinates)
    }

    @Test fun aCityIsLookedForWhereTheMapOfItsWorkOpens() = mapTest {
        val inTown = GeoPoint(2.0, 1.0)
        val subjects = listOf(DiscoverySubject(Anime(2, "TWO"), pointIds = listOf("2::a", "2::b", "2::c"), center = inTown))
        val elsewhere = listOf("b", "c").map { DiscoveryPoint(2, it, GeoPoint(40.0, 100.0)) }
        val vm = viewModel(places = catalogue.copy(subjects = subjects, points = listOf(DiscoveryPoint(2, "a", inTown)) + elsewhere))
        vm.openCity(DiscoveryCity("CityA", setOf("2::a", "2::b", "2::c"), workCount = 1))
        assertEquals(setOf("2::a"), (vm.command as DiscoveryCameraCommand.FitAll).pointIds)
    }

    @Test fun theWorksAroundStayWhileTheMapMoves() = mapTest {
        val vm = viewModel()
        assertTrue(vm.viewportCalculated(vm.state.value.viewportToken, setOf("1::a", "2::a")))
        vm.manualMove()
        assertEquals(setOf("1::a", "2::a"), vm.state.value.areaIds)
        assertEquals("What is in view is not known", emptySet<String>(), vm.state.value.visibleIds)
        assertFalse(vm.state.value.canSelectViewport)
        assertFalse(vm.selectViewport { throw AssertionError("An old answer must not select anything") })

        assertTrue(vm.viewportCalculated(vm.state.value.viewportToken, setOf("3::a")))
        assertEquals(setOf("3::a"), vm.state.value.areaIds)
        vm.manualMove()
        assertTrue(vm.viewportCalculated(vm.state.value.viewportToken, emptySet()))
        assertEquals("An empty stretch has no works", emptySet<String>(), vm.state.value.areaIds)
    }

    @Test fun backAtHomeTheWorksAroundAreThoseFromBefore() = mapTest {
        val vm = viewModel()
        vm.viewportCalculated(vm.state.value.viewportToken, setOf("1::a", "2::a"))
        vm.openSubject(1)
        vm.cameraCommandApplied(vm.command!!.sequence, before)
        assertTrue(vm.viewportCalculated(vm.state.value.viewportToken, setOf("1::a", "1::b")))
        vm.backPanel()
        assertEquals(setOf("1::a", "2::a"), vm.state.value.areaIds)
    }

    @Test fun withoutAMapThereAreNoWorksAround() = mapTest {
        val vm = viewModel()
        vm.viewportCalculated(vm.state.value.viewportToken, setOf("1::a"))
        vm.mapUnavailable()
        assertEquals(emptySet<String>(), vm.state.value.areaIds)
        vm.retryMap()
        vm.viewportCalculated(vm.state.value.viewportToken, setOf("1::a"))
        vm.setListMode(true)
        assertEquals(emptySet<String>(), vm.state.value.areaIds)
    }
}
