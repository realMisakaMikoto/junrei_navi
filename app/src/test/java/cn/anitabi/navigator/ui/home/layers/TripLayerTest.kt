package cn.anitabi.navigator.ui.home.layers

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.search.SearchUiState
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a tap on a chosen place in the trip card does. */
class TripLayerTest {
    private val onMap = Anime(1, "On the map")
    private val fromBangumi = Anime(2, "Found on Bangumi")
    private val place = DiscoveryPoint(1, "a", GeoPoint(1.0, 2.0), name = "Synthetic place")
    private val loaded = DiscoveryUiState(
        data = DiscoveryState(
            snapshot = DiscoverySnapshot("v", 1, 1, listOf(DiscoverySubject(onMap, pointIds = listOf(place.id))), listOf(place)),
            initialized = true,
        ),
        pointsById = mapOf(place.id to place),
    )

    @Test
    fun aPlaceOnTheMapIsOpened() = assertEquals(listOf("place 1::a"), tap(loaded, onMap, "1::a"))

    @Test
    fun aPlaceTheMapDoesNotHaveIsShownByTheCardOfItsWork() {
        assertEquals(listOf("work 2"), tap(loaded, fromBangumi, "2::b"))
        // One that has left the public data since it was chosen.
        assertEquals(listOf("work 1"), tap(loaded, onMap, "1::gone"))
    }

    @Test
    fun beforeThePlacesAreThereATapOnlySaysSo() {
        val loading = DiscoveryUiState(data = DiscoveryState(refreshing = true))
        assertEquals(listOf("says ${CommonCopy.LOADING}"), tap(loading, onMap, "1::a"))
        val failed = DiscoveryUiState(data = DiscoveryState(initialized = true))
        assertEquals(listOf("says ${WorkCopy.COULD_NOT_LOAD}"), tap(failed, onMap, "1::a"))
    }

    private fun tap(discovery: DiscoveryUiState, work: Anime, pointId: String): List<String> {
        val done = mutableListOf<String>()
        val actions = HomeActions(
            onPoint = { id, _ -> done += "place $id" },
            onBangumiWork = { done += "work ${it.subjectId}" },
        )
        val ui = HomeUi(discovery = discovery, selection = SearchUiState())
        openChosen(LayerContext(ui, actions, emptyMap(), toast = { done += "says $it" }), work, pointId)
        return done
    }
}
