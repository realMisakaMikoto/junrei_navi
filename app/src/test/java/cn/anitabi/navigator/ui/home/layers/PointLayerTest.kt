package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryPanelState
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.effectsTest
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** The list of the places at one spot of the map. */
class PointLayerTest {
    private var shown by mutableStateOf(DiscoveryUiState(panel = DiscoveryPanelState()))
    private lateinit var list: LazyListState

    @Test
    fun theListOfAnotherSpotStartsAtItsTop() = test { frame ->
        tap("1::a", "1::b", "1::c")
        frame()
        list.requestScrollToItem(2, 9)
        frame()
        assertEquals("What a card comes back to", 2, shown.panel.presentation.firstVisibleItem)

        tap("2::a", "2::b")
        frame()
        assertEquals(0 to 0, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
    }

    @Test
    fun theListStaysWhereItIsWhileItsSpotStays() = test { frame ->
        tap("1::a", "1::b", "1::c")
        frame()
        val before = list
        list.requestScrollToItem(2, 9)
        frame()
        // The places are loaded again behind it.
        shown = shown.copy(overlapIds = shown.overlapIds.toList(), dataPreparing = true)
        frame()
        assertSame(before, list)
        assertEquals(2 to 9, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
    }

    @Test
    fun aSpotIsNotSaidToHaveNoPlacesBeforeTheyAreRead() {
        fun title(data: DiscoveryState, places: Int = 0) =
            spotTitle(LayerContext(HomeUi(DiscoveryUiState(data = data)), HomeActions(), emptyMap()) {}, places)
        assertEquals(CommonCopy.LOADING, title(DiscoveryState()))
        assertEquals(WorkCopy.COULD_NOT_LOAD, title(DiscoveryState(initialized = true, error = DiscoveryError.NETWORK)))
        assertEquals(PointCopy.overlap(2), title(DiscoveryState(initialized = true), places = 2))
    }

    /** What the view model makes of a tap on a spot. */
    private fun tap(vararg ids: String) {
        shown = shown.copy(overlapIds = ids.toList(), panel = shown.panel.forget(DiscoveryPanel.Overlap).openFromMap(DiscoveryPanel.Overlap))
    }

    private fun test(body: (frame: () -> Unit) -> Unit) = effectsTest({
        list = rememberSpotListState(shown) { key, reported -> shown = shown.copy(panel = shown.panel.remember(key, reported)) }
    }) { frame -> body(frame) }
}
