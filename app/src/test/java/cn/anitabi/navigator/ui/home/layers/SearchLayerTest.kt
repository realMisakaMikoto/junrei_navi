package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.discovery.DiscoverySearchResults
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.home.SEARCH_GROUP_LIMIT
import cn.anitabi.navigator.ui.home.SearchGroup
import cn.anitabi.navigator.ui.home.SearchPage
import cn.anitabi.navigator.ui.home.SearchRow
import cn.anitabi.navigator.ui.search.SearchUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** What becomes of the search page while someone types and the answers come in; nothing of it is drawn. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchLayerTest {
    private val snapshot = DiscoverySnapshot("v1", 1, 1, emptyList(), emptyList(), endVersionVerified = true)
    private var ui by mutableStateOf(HomeUi(DiscoveryUiState(data = DiscoveryState(snapshot, initialized = true))))
    private var shownInFull by mutableStateOf(emptyList<String>())
    private var list = LazyListState()
    private lateinit var page: SearchPage

    @Test
    fun theResultsOfAnotherTextStartAtTheirTop() = pageTest { frame ->
        type("abc")
        found("abc")
        frame()
        list.requestScrollToItem(5, 20)

        type("abcd")
        frame()
        assertEquals("There is nothing new to read yet", 5 to 20, place())
        found("abcd")
        frame()
        assertEquals(0 to 0, place())

        list.requestScrollToItem(5, 20)
        found("abcd", places = 40)
        frame()
        assertEquals("More was found for the same text", 5 to 20, place())
    }

    @Test
    fun comingBackToTheResultsKeepsThePlaceInTheList() {
        type("abc")
        found("abc")
        list = LazyListState(5, 20)
        pageTest { frame ->
            frame()
            assertEquals("abc", page.query)
            assertEquals(5 to 20, place())
        }
    }

    @Test
    fun onlyALateFirstAnswerIsSaidToBeComing() = pageTest { frame ->
        type(" abc ")
        frame()
        advanceTimeBy(999)
        frame()
        assertEquals(emptyList<String>(), notes())
        advanceTimeBy(1)
        frame()
        assertEquals(listOf(CommonCopy.LOADING), notes())
        found("abc")
        frame()
        assertEquals(emptyList<String>(), notes())

        // From then on there is always a list to look at.
        type("abcd")
        frame()
        advanceTimeBy(5_000)
        frame()
        assertEquals(emptyList<String>(), notes())
    }

    @Test
    fun anEmptyFieldIsNotWaitedFor() = pageTest { frame ->
        type("  ")
        frame()
        advanceTimeBy(5_000)
        frame()
        assertEquals(emptyList<SearchRow>(), page.rows)

        type("a")
        frame()
        assertEquals("The wait begins with the first letter", emptyList<String>(), notes())
    }

    @Test
    fun whatIsShownInFullIsShortAgainForAnotherText() = pageTest { frame ->
        type("abc")
        found("abc", places = 12)
        frame()
        assertEquals(SEARCH_GROUP_LIMIT, places())
        shownInFull = shownInFull + SearchGroup.POINTS.keyFor(page.query)
        frame()
        assertEquals(12, places())

        type("abcd")
        frame()
        assertEquals("The list of before stays as it is", 12, places())
        found("abcd", places = 11)
        frame()
        assertEquals(SEARCH_GROUP_LIMIT, places())
        type("abc")
        found("abc", places = 12)
        frame()
        assertEquals(12, places())
    }

    private fun type(text: String) { ui = ui.copy(selection = SearchUiState(query = text)) }

    private fun found(query: String, places: Int = 30) {
        val points = (1..places).map { DiscoveryPoint(1, "$it", GeoPoint(1.0, 2.0), name = "Synthetic $it") }
        ui = ui.copy(search = DiscoverySearchResults(points = points, complete = true, query = query))
    }

    private fun place() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset

    private fun notes() = page.rows.filterIsInstance<SearchRow.Note>().map { it.text }

    private fun places() = page.rows.count { it is SearchRow.Place }

    /** Composes the page as the card does; `frame` brings it up to date with what has changed since the last one. */
    private fun pageTest(body: TestScope.(frame: () -> Unit) -> Unit) = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val running = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(NoTree, recomposer)
        composition.setContent {
            page = rememberSearchPage(LayerContext(ui, HomeActions(), emptyMap()) {}, shownInFull)
            StartAtTheTop(page.query, list)
        }
        val frame = {
            runCurrent()
            Snapshot.sendApplyNotifications()
            runCurrent()
            clock.sendFrame(testScheduler.currentTime)
            runCurrent()
        }
        frame()
        body(frame)
        composition.dispose()
        recomposer.cancel()
        running.join()
    }

    /** Only what the page remembers is of interest here, and there is nothing to keep of what it draws. */
    private object NoTree : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }
}
