package cn.anitabi.navigator.ui.home.layers

import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.search.RemoteWork
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.sheet.LIST_PEEK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the buttons of a card stand. */
class LayerButtonsTest {
    private val place = DiscoveryPoint(1, "a", GeoPoint(1.0, 2.0), name = "Synthetic place")
    private val onMap = DiscoverySubject(Anime(1, "On the map"), pointIds = listOf(place.id))
    private val empty = DiscoverySubject(Anime(2, "Without places"), pointIds = emptyList())
    private val fromBangumi = Anime(3, "Found on Bangumi")
    private val ui = HomeUi(
        discovery = DiscoveryUiState(pointsById = mapOf(place.id to place)),
        selection = SearchUiState(
            remoteWorks = mapOf(
                3L to RemoteWork(fromBangumi, data = PilgrimageData(fromBangumi, listOf(PilgrimagePoint("b", "b", GeoPoint(1.0, 2.0))), 1)),
            ),
        ),
    )
    private val withButtons = listOf(
        DiscoveryPanel.Subject(1), DiscoveryPanel.RemoteWork(3), DiscoveryPanel.Point(place.id), DiscoveryPanel.Trip,
    )

    @Test
    fun theyStayBelowTheListOnAWholePhoneAndInHalfOfOne() {
        assertFalse("a small phone in very large text", isTooLowForButtons(640.dp, wide = false, fontScale = 2f))
        assertFalse("half of a split screen", isTooLowForButtons(370.dp, wide = false, fontScale = 1f))
        assertFalse("a phone on its side", isTooLowForButtons(360.dp, wide = true, fontScale = 1.3f))
        withButtons.forEach { panel ->
            val slots = slots(panel, isLow = false)
            assertNotNull(panel.key, slots.footer)
            assertEquals(panel.key, LIST_PEEK, slots.leastBody)
        }
    }

    @Test
    fun theyBeginTheListWhereTheyWouldLeaveItLessThanARow() {
        assertTrue("the smaller part of a split screen", isTooLowForButtons(273.dp, wide = false, fontScale = 1f))
        assertTrue("half of a split screen in very large text", isTooLowForButtons(395.dp, wide = false, fontScale = 2f))
        assertTrue("a phone on its side in very large text", isTooLowForButtons(411.dp, wide = true, fontScale = 2f))
        withButtons.forEach { panel ->
            val slots = slots(panel, isLow = true)
            assertNull(panel.key, slots.footer)
            assertTrue("${panel.key}: a row is seen below them", slots.leastBody >= LIST_PEEK * 2)
        }
    }

    @Test
    fun aCardWithoutButtonsAsksForNoRoomForThem() {
        listOf(DiscoveryPanel.Overview, DiscoveryPanel.Subject(2), DiscoveryPanel.Subject(99), DiscoveryPanel.Point("gone")).forEach { panel ->
            val slots = slots(panel, isLow = true)
            assertNull(panel.key, slots.footer)
            assertEquals(panel.key, LIST_PEEK, slots.leastBody)
        }
    }

    private fun slots(panel: DiscoveryPanel, isLow: Boolean) =
        layerSlots(LayerContext(ui, HomeActions(), listOf(onMap, empty).associateBy { it.id }, isLow) {}, panel)
}
