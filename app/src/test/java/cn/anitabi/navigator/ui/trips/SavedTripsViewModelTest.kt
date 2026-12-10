package cn.anitabi.navigator.ui.trips

import androidx.lifecycle.ViewModelStore
import cn.anitabi.navigator.data.repository.SavedTour
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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
        val vm = owned(SavedTripsViewModel { calls++; emptyList() })
        assertFalse(vm.state.value.loaded)
        vm.refresh()
        assertTrue(vm.state.value.loading)
        runCurrent()
        assertEquals(SavedTripsState(trips = emptyList(), loaded = true), vm.state.value)
        assertEquals(1, calls)
    }

    @Test fun failureIsShownAndStopsLoading() = runTest(main) {
        val vm = owned(SavedTripsViewModel { throw IllegalStateException("synthetic") })
        vm.refresh()
        runCurrent()
        assertTrue(vm.state.value.failed)
        assertTrue(vm.state.value.loaded)
        assertFalse(vm.state.value.loading)
    }

    @Test fun newerRefreshReplacesAnOlderOne() = runTest(main) {
        val first = CompletableDeferred<List<SavedTour>>()
        val second = CompletableDeferred<List<SavedTour>>()
        val answers = ArrayDeque(listOf(first, second))
        val vm = owned(SavedTripsViewModel { answers.removeFirst().await() })
        vm.refresh()
        runCurrent()
        vm.refresh()
        runCurrent()
        second.complete(emptyList())
        runCurrent()
        assertTrue(vm.state.value.loaded)
        assertFalse(vm.state.value.loading)
        assertTrue(answers.isEmpty())
    }
}
