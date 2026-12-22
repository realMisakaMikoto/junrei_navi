package cn.anitabi.navigator.ui.trips

import androidx.lifecycle.ViewModelStore
import cn.anitabi.navigator.data.repository.SavedTrips
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SavedTripsViewModelTest {
    private val main = StandardTestDispatcher()
    private val stores = mutableListOf<ViewModelStore>()

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() {
        stores.forEach(ViewModelStore::clear)
        Dispatchers.resetMain()
    }

    private fun owned(vm: SavedTripsViewModel) = vm.also { stores += ViewModelStore().apply { put("trips", it) } }

    @Test fun loadsOnceAndReportsLoaded() = runTest(main) {
        var calls = 0
        val vm = owned(SavedTripsViewModel({ calls++; SavedTrips(unreadable = 1) }))
        assertFalse(vm.state.value.loaded)
        vm.refresh()
        assertTrue(vm.state.value.loading)
        runCurrent()
        assertEquals(SavedTripsState(trips = emptyList(), unreadable = 1, loaded = true), vm.state.value)
        assertEquals(1, calls)
    }

    @Test fun failureIsShownAndStopsLoading() = runTest(main) {
        val vm = owned(SavedTripsViewModel({ throw IllegalStateException("synthetic") }))
        vm.refresh()
        runCurrent()
        assertTrue(vm.state.value.failed)
        assertTrue(vm.state.value.loaded)
        assertFalse(vm.state.value.loading)
    }

    @Test fun newerRefreshReplacesAnOlderOne() = runTest(main) {
        val first = CompletableDeferred<SavedTrips>()
        val second = CompletableDeferred<SavedTrips>()
        val answers = ArrayDeque(listOf(first, second))
        val vm = owned(SavedTripsViewModel({ answers.removeFirst().await() }))
        vm.refresh()
        runCurrent()
        vm.refresh()
        runCurrent()
        second.complete(SavedTrips())
        runCurrent()
        assertTrue(vm.state.value.loaded)
        assertFalse(vm.state.value.loading)
        assertTrue(answers.isEmpty())
    }

    @Test fun whileFollowedTheListIsReadAgainAfterEveryChange() = runTest(main) {
        val changes = MutableStateFlow(0L)
        var calls = 0
        val vm = owned(SavedTripsViewModel({ calls++; SavedTrips() }, changes))
        val shown = launch { vm.follow() }
        runCurrent()
        assertEquals(1, calls)
        changes.value = 1L
        runCurrent()
        assertEquals(2, calls)
        shown.cancel()
        changes.value = 2L
        runCurrent()
        assertEquals(2, calls)
    }
}
