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
import cn.anitabi.navigator.navigation.LocationServicesDisabledException
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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

/** Synthetic coordinates and virtual time; these are lifecycle/state tests, not GNSS evidence. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryLocationTrackingTest {
    private val dispatcher = StandardTestDispatcher()
    private val owners = mutableListOf<ViewModelStore>()
    private val ownerJobs = mutableListOf<Job>()
    private val gates = mutableListOf<CompletableDeferred<GeoPoint>>()
    private val first = GeoPoint(1.0, 2.0)
    private val second = GeoPoint(2.0, 3.0)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() {
        runTest(dispatcher) {
            owners.forEach(ViewModelStore::clear)
            gates.forEach { it.complete(first) }
            // Worker cancellation must finish before Main is restored, including real Default work.
            ownerJobs.joinAll()
        }
        Dispatchers.resetMain()
    }

    @Test fun locateUsesInjectedQualifiedFixAndShowsIt() = locationTest {
        var calls = 0
        val vm = owner({ calls++; first })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertEquals(1, calls)
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertTrue(vm.state.value.locationEstablished)
        assertEquals(first, (vm.state.value.cameraCommand as DiscoveryCameraCommand.Locate).coordinate)
        assertFalse(vm.state.value.locating)
    }

    @Test fun periodicMovementUpdatesOwnPointWithoutRecentering() = locationTest {
        var calls = 0
        val vm = owner({ if (calls++ == 0) first else second })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        val command = vm.state.value.cameraCommand!!
        vm.cameraCommandApplied(command.sequence, DiscoveryCameraPosition(first, 15f))
        vm.manualMove()
        val token = vm.state.value.viewportToken
        advanceTimeBy(14_999)
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(second, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertNull(vm.state.value.cameraCommand)
        assertEquals(token, vm.state.value.viewportToken)
    }

    @Test fun mapStopHidesIndicatorAndResumeObtainsFreshFixImmediately() = locationTest {
        var calls = 0
        val vm = owner({ if (calls++ == 0) first else second })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        vm.setMapLocationActive(false)
        assertFalse(vm.state.value.locationShown)
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationEstablished)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(1, calls)
        vm.setMapLocationActive(true)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(second, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
    }

    @Test fun stoppedLocateCannotPublishALateNonCooperativeResult() = locationTest {
        val gate = locationGate()
        val vm = owner({ withContext(NonCancellable) { gate.await() } })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        vm.setMapLocationActive(false)
        assertFalse(vm.state.value.locating)
        gate.complete(first)
        runCurrent()
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
        assertNull(vm.state.value.cameraCommand)
    }

    @Test fun stoppedPollCannotReplaceANewerResumedFix() = locationTest {
        var calls = 0
        val gate = locationGate()
        val vm = owner({ when (calls++) {
            0 -> first
            1 -> withContext(NonCancellable) { gate.await() }
            else -> second
        } })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(2, calls)
        vm.setMapLocationActive(false)
        vm.setMapLocationActive(true)
        runCurrent()
        assertEquals(second, vm.state.value.location)
        gate.complete(first)
        runCurrent()
        assertEquals(second, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
    }

    @Test fun permissionFailureClearsIndicatorStopsPollingAndExplicitRetryRecovers() = locationTest {
        var calls = 0
        val vm = owner({ when (calls++) {
            0 -> first
            1 -> throw MissingLocationPermissionException()
            else -> second
        } })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
        assertTrue(vm.state.value.locationEstablished)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(2, calls)
        vm.locate()
        runCurrent()
        assertEquals(3, calls)
        assertEquals(second, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
    }

    @Test fun explicitLocateFromListReturnsToMapAfterAFix() = locationTest {
        val vm = owner({ first })
        vm.setListMode(true)
        vm.setMapLocationActive(false)
        vm.locate()
        runCurrent()
        assertFalse(vm.state.value.listMode)
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertTrue(vm.state.value.cameraCommand is DiscoveryCameraCommand.Locate)
    }

    @Test fun observedPermissionRevocationHidesOwnPointImmediatelyWithoutWaitingForPoll() = locationTest {
        var calls = 0
        val vm = owner({ calls++; first })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        vm.initializeLocation(false)
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
        assertNull(vm.state.value.cameraCommand)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(1, calls)
    }

    @Test fun noPeriodicRequestsBeforeUserOrPermittedInitialLocate() = locationTest {
        var calls = 0
        val vm = owner({ calls++; first })
        vm.setMapLocationActive(true)
        vm.initializeLocation(false)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, calls)
        vm.locate()
        runCurrent()
        assertEquals(1, calls)
    }

    @Test fun boundedTimeoutLeavesAnExplicitRetryAvailable() = locationTest {
        var calls = 0
        val gate = locationGate()
        val vm = owner({ if (calls++ == 0) gate.await() else first })
        vm.locate()
        runCurrent()
        advanceTimeBy(19_999)
        runCurrent()
        assertTrue(vm.state.value.locating)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(vm.state.value.locating)
        assertFalse(vm.state.value.locationShown)
        assertTrue(!vm.state.value.message.isNullOrBlank())
        vm.locate()
        runCurrent()
        assertEquals(2, calls)
        assertEquals(first, vm.state.value.location)
    }

    @Test fun backgroundCancelsAndHidesOwnPointUntilFreshForegroundFix() = locationTest {
        var calls = 0
        val vm = owner({ if (calls++ == 0) first else second })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        vm.setForeground(false)
        assertFalse(vm.state.value.locationShown)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(1, calls)
        vm.setForeground(true)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(second, vm.state.value.location)
    }

    @Test fun cachedFixMovesTheMapAtOnceWhileTheFreshReadContinues() = locationTest {
        val gate = locationGate()
        var freshCalls = 0
        val vm = owner(source(recent = { DiscoveryLocationFix(first, 20.0) }, fresh = { freshCalls++; DiscoveryLocationFix(gate.await()) }))
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        val command = vm.state.value.cameraCommand as DiscoveryCameraCommand.Locate
        assertFalse(vm.state.value.locating)
        assertEquals(first, command.coordinate)
        assertTrue(command.animate)
        assertEquals(1, freshCalls)
        assertNull(vm.state.value.message)
    }

    @Test fun farRefinementRecentresOnceWhenTheMapWasNotTouched() = locationTest {
        val gate = locationGate()
        val vm = owner(source(recent = { DiscoveryLocationFix(first, 20.0) }, fresh = { DiscoveryLocationFix(gate.await(), 10.0) }))
        vm.locate()
        runCurrent()
        val quick = vm.state.value.cameraCommand!!
        vm.cameraCommandApplied(quick.sequence, DiscoveryCameraPosition(first, 16f))
        gate.complete(second)
        runCurrent()
        val refined = vm.state.value.cameraCommand as DiscoveryCameraCommand.Locate
        assertEquals(second, refined.coordinate)
        assertTrue(refined.sequence > quick.sequence)
        assertEquals(second, vm.state.value.location)
    }

    @Test fun refinementAfterAManualMoveOnlyUpdatesTheOwnPoint() = locationTest {
        val gate = locationGate()
        val vm = owner(source(recent = { DiscoveryLocationFix(first, 20.0) }, fresh = { DiscoveryLocationFix(gate.await(), 10.0) }))
        vm.locate()
        runCurrent()
        vm.manualMove()
        gate.complete(second)
        runCurrent()
        assertNull(vm.state.value.cameraCommand)
        assertEquals(second, vm.state.value.location)
    }

    @Test fun refinementTimeoutAfterACachedFixIsSilent() = locationTest {
        val vm = owner(source(recent = { DiscoveryLocationFix(first, 20.0) }, fresh = { awaitForever() }))
        vm.locate()
        runCurrent()
        advanceTimeBy(20_001)
        runCurrent()
        assertNull(vm.state.value.message)
        assertEquals(first, vm.state.value.location)
        assertFalse(vm.state.value.locating)
    }

    @Test fun switchedOffLocationSaysSoWithoutWaitingForAFreshRead() = locationTest {
        var freshCalls = 0
        val vm = owner(source(recent = { throw LocationServicesDisabledException() }, fresh = { freshCalls++; DiscoveryLocationFix(first) }))
        vm.locate()
        runCurrent()
        assertEquals(MessageCopy.LOCATION_OFF, vm.state.value.message)
        assertFalse(vm.state.value.locating)
        assertEquals(0, freshCalls)
    }

    @Test fun anotherTapCancelsTheRunningRefinement() = locationTest {
        var freshCalls = 0
        val vm = owner(source(recent = { DiscoveryLocationFix(first, 20.0) }, fresh = {
            freshCalls++
            if (freshCalls == 1) awaitForever() else DiscoveryLocationFix(second, 10.0)
        }))
        vm.locate()
        runCurrent()
        vm.locate()
        runCurrent()
        assertEquals(2, freshCalls)
        assertEquals(second, vm.state.value.location)
    }

    @Test fun aRefreshThatTimesOutKeepsTheOwnPointAsARoughPosition() = locationTest {
        var calls = 0
        val vm = owner({ if (calls++ == 0) first else awaitForever() })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertFalse(vm.state.value.isLocationApproximate)
        // The refresh starts after 15 seconds and gives up 12 seconds later.
        advanceTimeBy(26_999)
        runCurrent()
        assertFalse(vm.state.value.isLocationApproximate)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertTrue(vm.state.value.isLocationApproximate)
        assertNull(vm.state.value.message)
    }

    @Test fun theOwnPointIsHiddenOnceItIsTenMinutesOld() = locationTest {
        var calls = 0
        val vm = owner({ if (calls++ == 0) first else throw LocationUnavailableException("No signal") })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertTrue(vm.state.value.isLocationApproximate)
        advanceTimeBy(15_000)
        runCurrent()
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
    }

    @Test fun theNextGoodReadRestoresThePreciseOwnPoint() = locationTest {
        var calls = 0
        val vm = owner({ when (calls++) {
            0 -> first
            1 -> throw LocationUnavailableException("No signal")
            else -> second
        } })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.isLocationApproximate)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(second, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertFalse(vm.state.value.isLocationApproximate)
    }

    @Test fun switchedOffLocationRemovesTheOwnPointAtOnce() = locationTest {
        var calls = 0
        val vm = owner({ if (calls++ == 0) first else throw LocationServicesDisabledException() })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
    }

    @Test fun aHeldPositionComesBackAsARoughOneWhenTheMapResumesWithoutSignal() = locationTest {
        var calls = 0
        val vm = owner({ if (calls++ == 0) first else throw LocationUnavailableException("No signal") })
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        vm.setMapLocationActive(false)
        assertFalse(vm.state.value.locationShown)
        advanceTimeBy(180_000)
        vm.setMapLocationActive(true)
        runCurrent()
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertTrue(vm.state.value.isLocationApproximate)
        vm.setMapLocationActive(false)
        advanceTimeBy(420_001)
        vm.setMapLocationActive(true)
        runCurrent()
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
    }

    @Test fun aCoarseFixIsShownAsARoughPosition() = locationTest {
        val vm = owner(source(recent = { null }, fresh = { DiscoveryLocationFix(first, 800.0) }))
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertTrue(vm.state.value.isLocationApproximate)
        assertNull(vm.state.value.message)
    }

    @Test fun locateWithoutSignalShowsTheLastKnownPositionAndSaysSo() = locationTest {
        var lastKnownCalls = 0
        val vm = owner(source(
            recent = { null },
            fresh = { awaitForever() },
            lastKnown = { lastKnownCalls++; DiscoveryLocationFix(first, 60.0, ageMillis = 300_000) },
        ))
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        advanceTimeBy(19_999)
        runCurrent()
        assertTrue(vm.state.value.locating)
        assertEquals(0, lastKnownCalls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, lastKnownCalls)
        assertFalse(vm.state.value.locating)
        assertEquals(first, vm.state.value.location)
        assertTrue(vm.state.value.locationShown)
        assertTrue(vm.state.value.isLocationApproximate)
        assertEquals(first, (vm.state.value.cameraCommand as DiscoveryCameraCommand.Locate).coordinate)
        assertEquals(MessageCopy.EARLIER_LOCATION, vm.state.value.message)
    }

    @Test fun theLastKnownPositionIsHiddenWhenItIsTenMinutesOld() = locationTest {
        val vm = owner(source(
            recent = { null },
            fresh = { throw LocationUnavailableException("No signal") },
            lastKnown = { DiscoveryLocationFix(first, 60.0, ageMillis = 300_000) },
        ))
        vm.setMapLocationActive(true)
        vm.locate()
        runCurrent()
        assertTrue(vm.state.value.locationShown)
        // It was five minutes old when it was shown, so five more are left.
        advanceTimeBy(300_000)
        runCurrent()
        assertTrue(vm.state.value.locationShown)
        advanceTimeBy(15_000)
        runCurrent()
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
    }

    @Test fun locateWithoutSignalOrLastKnownPositionStillSaysNoPositionCanBeHad() = locationTest {
        val vm = owner(source(recent = { null }, fresh = { throw LocationUnavailableException("No signal") }))
        vm.locate()
        runCurrent()
        assertEquals(MessageCopy.NO_LOCATION, vm.state.value.message)
        assertNull(vm.state.value.location)
        assertFalse(vm.state.value.locationShown)
        assertFalse(vm.state.value.locating)
    }

    @Test fun theLastKnownPositionIsNotAskedForWhenLocationIsSwitchedOff() = locationTest {
        var lastKnownCalls = 0
        val vm = owner(source(
            recent = { null },
            fresh = { throw LocationServicesDisabledException() },
            lastKnown = { lastKnownCalls++; DiscoveryLocationFix(first) },
        ))
        vm.locate()
        runCurrent()
        assertEquals(0, lastKnownCalls)
        assertEquals(MessageCopy.LOCATION_OFF, vm.state.value.message)
        assertNull(vm.state.value.location)
    }

    /** What the next read of the position finds, in the tests where that changes. */
    private var answer: suspend () -> GeoPoint = { first }

    /** On the map and still looking for the own position: at the start of the app, or because it was asked for. */
    private fun TestScope.waiting(initial: Boolean): DiscoveryViewModel {
        val vm = owner({ answer() })
        vm.setMapLocationActive(true)
        answer = { if (initial) awaitForever() else throw LocationUnavailableException("No signal") }
        vm.initializeLocation(hasPermission = true)
        runCurrent()
        if (!initial) {
            answer = { awaitForever() }
            vm.locate()
            runCurrent()
        }
        assertTrue(vm.state.value.locating)
        return vm
    }

    /** The old screen goes and the new one comes. */
    private fun DiscoveryViewModel.turnPhone(hasPermission: Boolean = true) {
        setForeground(false)
        setMapLocationActive(false)
        assertFalse(state.value.locating)
        setForeground(true)
        setMapLocationActive(true)
        initializeLocation(hasPermission)
    }

    @Test fun whoTurnsThePhoneWhileWaitingIsStillTakenToTheOwnPosition() = locationTest {
        for (initial in listOf(true, false)) {
            val vm = waiting(initial)
            answer = { first }
            vm.turnPhone()
            runCurrent()
            assertEquals("first: $initial", first, (vm.state.value.cameraCommand as? DiscoveryCameraCommand.Locate)?.coordinate)
            assertFalse(vm.state.value.locating)
        }
    }

    @Test fun theMapMayBeBackBeforeTheApp() = locationTest {
        val vm = waiting(initial = false)
        vm.setMapLocationActive(false)
        vm.setForeground(false)
        answer = { first }
        vm.setMapLocationActive(true)
        assertFalse("Nothing is asked in the background", vm.state.value.locating)
        vm.setForeground(true)
        runCurrent()
        assertEquals(first, (vm.state.value.cameraCommand as? DiscoveryCameraCommand.Locate)?.coordinate)
    }

    @Test fun whoLeavesTheHomeScreenWhileWaitingIsTakenToTheOwnPositionWhenBack() = locationTest {
        val vm = waiting(initial = false)
        vm.setMapLocationActive(false)
        advanceTimeBy(60_000)
        answer = { first }
        vm.setMapLocationActive(true)
        runCurrent()
        assertEquals(first, (vm.state.value.cameraCommand as? DiscoveryCameraCommand.Locate)?.coordinate)
    }

    @Test fun whoHasMovedTheMapSinceIsNotTakenAway() = locationTest {
        for (initial in listOf(true, false)) {
            val vm = waiting(initial)
            vm.manualMove()
            answer = { first }
            vm.turnPhone()
            runCurrent()
            assertNull("first: $initial", vm.state.value.cameraCommand)
            assertEquals("The own point is there all the same", first, vm.state.value.location)
        }
    }

    @Test fun whoGetsNoPositionAfterTurningThePhoneIsTold() = locationTest {
        val vm = waiting(initial = false)
        advanceTimeBy(10_000)
        vm.turnPhone()
        assertTrue("It goes on looking", vm.state.value.locating)
        advanceTimeBy(20_001)
        runCurrent()
        assertFalse(vm.state.value.locating)
        assertEquals(MessageCopy.NO_LOCATION, vm.state.value.message)
    }

    @Test fun aFoundPositionIsNotLookedForAgainWhenThePhoneIsTurned() = locationTest {
        val vm = waiting(initial = false)
        answer = { first }
        vm.turnPhone()
        runCurrent()
        vm.cameraCommandApplied(vm.state.value.cameraCommand!!.sequence, DiscoveryCameraPosition(first, 15f))
        answer = { second }
        vm.turnPhone()
        runCurrent()
        assertNull(vm.state.value.cameraCommand)
        assertEquals("Only the own point follows", second, vm.state.value.location)
    }

    @Test fun aPermissionTakenAwayMeanwhileEndsTheWait() = locationTest {
        val vm = waiting(initial = false)
        answer = { throw MissingLocationPermissionException() }
        vm.turnPhone(hasPermission = false)
        runCurrent()
        assertFalse(vm.state.value.locating)
        answer = { first }
        vm.turnPhone(hasPermission = false)
        runCurrent()
        assertNull(vm.state.value.location)
        assertNull(vm.state.value.cameraCommand)
    }

    private suspend fun awaitForever(): Nothing = kotlinx.coroutines.awaitCancellation()

    private fun source(
        recent: suspend () -> DiscoveryLocationFix?,
        fresh: suspend () -> DiscoveryLocationFix,
        lastKnown: suspend () -> DiscoveryLocationFix? = { null },
    ) = object : DiscoveryLocationSource {
        override suspend fun recentFix(): DiscoveryLocationFix? = recent()
        override suspend fun freshFix(): DiscoveryLocationFix = fresh()
        override suspend fun lastKnownFix(): DiscoveryLocationFix? = lastKnown()
    }

    private fun locationTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try {
            block()
        } finally {
            // Cancel map polling before runTest drains its scheduler, not in JUnit's later @After.
            withContext(NonCancellable) {
                owners.forEach(ViewModelStore::clear)
                owners.clear()
                gates.forEach { it.complete(first) }
                gates.clear()
                ownerJobs.joinAll()
                ownerJobs.clear()
            }
        }
    }

    private fun locationGate(): CompletableDeferred<GeoPoint> = CompletableDeferred<GeoPoint>().also(gates::add)

    private fun TestScope.owner(fresh: suspend () -> GeoPoint): DiscoveryViewModel =
        owner(DiscoveryLocationSource.fromFresh(fresh))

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
            override suspend fun currentLocation(): GeoPoint = error("Use the injected freshness policy")
        }, SavedStateHandle(), locationSource = locationSource, elapsedMillis = { testScheduler.currentTime })
        owners += ViewModelStore().apply { put("location", vm) }
        ownerJobs += requireNotNull(vm.viewModelScope.coroutineContext[Job])
        return vm
    }
}
