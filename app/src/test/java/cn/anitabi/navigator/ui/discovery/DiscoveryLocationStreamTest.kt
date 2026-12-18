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
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The own point following a stream of positions. Synthetic coordinates and virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryLocationStreamTest {
    private val dispatcher = StandardTestDispatcher()
    private val owners = mutableListOf<ViewModelStore>()
    private val ownerJobs = mutableListOf<Job>()
    private val first = GeoPoint(35.0, 135.0)

    /** Ten and thirty metres north of [first]. */
    private val near = GeoPoint(35.00009, 135.0)
    private val far = GeoPoint(35.00027, 135.0)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private class Stream(private val open: (Int) -> Flow<DiscoveryLocationFix>) : DiscoveryLocationSource {
        var collections = 0
        override suspend fun recentFix(): DiscoveryLocationFix? = null
        override suspend fun freshFix(): DiscoveryLocationFix = DiscoveryLocationFix(GeoPoint(35.0, 135.0), 5.0)
        override fun fixes(): Flow<DiscoveryLocationFix> = flow { emitAll(open(collections++)) }
    }

    @Test fun everyPositionOfTheStreamMovesTheOwnPointAndNeverTheCamera() = locationTest {
        val positions = MutableSharedFlow<DiscoveryLocationFix>()
        val vm = owner(Stream { positions })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        val camera = vm.state.value.cameraCommand
        positions.emit(DiscoveryLocationFix(near, 5.0))
        runCurrent()
        assertEquals(near, vm.state.value.location)
        positions.emit(DiscoveryLocationFix(far, 5.0))
        runCurrent()
        assertEquals(far, vm.state.value.location)
        assertEquals(first, (camera as DiscoveryCameraCommand.Locate).coordinate)
        assertEquals(camera, vm.state.value.cameraCommand)
    }

    @Test fun halfAMinuteOfSilenceTurnsTheOwnPointRough() = locationTest {
        val positions = MutableSharedFlow<DiscoveryLocationFix>()
        val vm = owner(Stream { positions })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        positions.emit(DiscoveryLocationFix(near, 5.0))
        runCurrent()
        advanceTimeBy(29_999)
        runCurrent()
        assertFalse(vm.state.value.isLocationApproximate)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(vm.state.value.isLocationApproximate)
        assertEquals(near, vm.state.value.location)
        positions.emit(DiscoveryLocationFix(far, 5.0))
        runCurrent()
        assertFalse(vm.state.value.isLocationApproximate)
    }

    @Test fun aStreamThatNeverSpeaksIsAsSilentAsOneThatStopped() = locationTest {
        val positions = MutableSharedFlow<DiscoveryLocationFix>()
        val vm = owner(Stream { attempt -> if (attempt == 0) positions else MutableSharedFlow() })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        positions.emit(DiscoveryLocationFix(near, 5.0))
        runCurrent()
        // Back on the map with no signal: the sources were stopped and never report again.
        vm.setMapLocationActive(false)
        runCurrent()
        vm.setMapLocationActive(true)
        runCurrent()
        assertFalse(vm.state.value.isLocationApproximate)
        advanceTimeBy(30_000)
        runCurrent()
        assertTrue(vm.state.value.isLocationApproximate)
        assertEquals(near, vm.state.value.location)
    }

    @Test fun aStreamWithoutPermissionHidesTheOwnPointAndIsNotTriedAgain() = locationTest {
        val source = Stream { flow { throw MissingLocationPermissionException() } }
        val vm = owner(source)
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(1, source.collections)
    }

    @Test fun aStreamThatCannotListenIsTriedAgainLater() = locationTest {
        val positions = MutableSharedFlow<DiscoveryLocationFix>()
        val source = Stream { attempt -> if (attempt == 0) flow { throw LocationUnavailableException("No provider") } else positions }
        val vm = owner(source)
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertEquals(1, source.collections)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(2, source.collections)
        positions.emit(DiscoveryLocationFix(near, 5.0))
        runCurrent()
        assertEquals(near, vm.state.value.location)
        assertFalse(vm.state.value.isLocationApproximate)
    }

    @Test fun leavingTheMapStopsCollectingTheStream() = locationTest {
        val positions = MutableSharedFlow<DiscoveryLocationFix>()
        val vm = owner(Stream { positions })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertEquals(1, positions.subscriptionCount.value)
        vm.setMapLocationActive(false)
        runCurrent()
        assertEquals(0, positions.subscriptionCount.value)
    }

    @Test fun nearbyIsMeasuredAgainOnlyAfterTwentyFiveMetres() = locationTest {
        val positions = MutableSharedFlow<DiscoveryLocationFix>()
        val vm = owner(Stream { positions })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertEquals(first, vm.state.value.nearbyAnchor)
        positions.emit(DiscoveryLocationFix(near, 5.0))
        runCurrent()
        assertEquals(first, vm.state.value.nearbyAnchor)
        positions.emit(DiscoveryLocationFix(far, 5.0))
        runCurrent()
        assertEquals(far, vm.state.value.nearbyAnchor)
    }

    private fun locationTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try {
            block()
        } finally {
            // Cancel map tracking before runTest drains its scheduler.
            withContext(NonCancellable) {
                owners.forEach(ViewModelStore::clear)
                owners.clear()
                ownerJobs.joinAll()
                ownerJobs.clear()
            }
        }
    }

    private fun TestScope.owner(locationSource: DiscoveryLocationSource): DiscoveryViewModel {
        val repository = DiscoveryRepository(object : DiscoverySource {
            override suspend fun index(cacheToken: String): JsonElement = error("No network in location tests")
            override suspend fun page(page: Int, cacheToken: String): JsonElement = error("No network in location tests")
            override suspend fun subject(subjectId: Long): JsonElement = error("No network in location tests")
        }, object : DiscoveryCache {
            override fun read(): DiscoverySnapshot? = null
            override fun write(snapshot: DiscoverySnapshot) = Unit
        }, this, requestIntervalMillis = 0)
        val vm = DiscoveryViewModel(repository, object : DiscoveryCameraStore {
            override fun lastCamera(): DiscoveryCameraPosition? = null
            override fun saveCamera(camera: DiscoveryCameraPosition) = Unit
        }, object : CurrentLocationProvider {
            override suspend fun currentLocation(): GeoPoint = error("Use the injected source")
        }, SavedStateHandle(), locationSource = locationSource, elapsedMillis = { testScheduler.currentTime })
        owners += ViewModelStore().apply { put("location", vm) }
        ownerJobs += requireNotNull(vm.viewModelScope.coroutineContext[Job])
        return vm
    }
}
