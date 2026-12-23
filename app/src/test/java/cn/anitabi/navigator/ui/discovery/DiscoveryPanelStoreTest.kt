package cn.anitabi.navigator.ui.discovery

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryPanelStoreTest {
    private val place = DiscoveryPanel.Point("1::a")

    @Test fun theOpenCardsComeBackAsTheyWere() {
        val panel = DiscoveryPanelState().open(DiscoveryPanel.Subject(1)).remember(PanelPresentation(PanelDetent.EXPANDED, 4, 17))
            .openFromMap(DiscoveryPanel.Overlap).open(place)
        val saved = SavedStateHandle()
        saved.savePanels(DiscoveryUiState(panel = panel, overlapIds = listOf("1::a", "1::b")))
        assertEquals(panel, saved.restoredPanels())
        assertEquals(setOf(DiscoveryPanel.Overlap.key), saved.restoredPanels().fromMap)
        assertEquals(listOf("1::a", "1::b"), saved.restoredOverlapIds())
    }

    @Test fun theHomeCardOnTopOfTheSearchComesBackThere() {
        val panel = DiscoveryPanelState().open(DiscoveryPanel.Search).openHomeOnTop()
        val saved = SavedStateHandle()
        saved.savePanels(DiscoveryUiState(panel = panel))
        assertEquals(panel.stack, saved.restoredPanels().stack)
        assertEquals(DiscoveryPanel.Search, saved.restoredPanels().back().current)
    }

    @Test fun withNothingKeptTheHomeCardIsOpen() {
        assertEquals(DiscoveryPanelState(), SavedStateHandle().restoredPanels())
        assertEquals(emptyList<String>(), SavedStateHandle().restoredOverlapIds())
    }

    @Test fun aListWhosePlacesAreNotKnownIsNotOpenedEmpty() {
        // An older version of the app kept the card, but not its places.
        val between = SavedStateHandle(mapOf("panels" to arrayListOf("overview", "overlap", place.key)))
        assertEquals(listOf(DiscoveryPanel.Overview, place), between.restoredPanels().stack)
        val alone = SavedStateHandle(mapOf("panels" to arrayListOf("overlap"), "panelsFromMap" to arrayListOf("overlap")))
        assertEquals(DiscoveryPanelState(), alone.restoredPanels())
    }

    @Test fun whatCannotBeReadIsLeftOut() {
        val saved = SavedStateHandle(mapOf(
            "panels" to arrayListOf("overview", "subject:bad", "trip"),
            "presentationKeys" to arrayListOf("trip", "overview"),
            "presentations" to intArrayOf(PanelDetent.EXPANDED.ordinal, 2, 5, 99),
        ))
        val restored = saved.restoredPanels()
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Trip), restored.stack)
        assertEquals(mapOf("trip" to PanelPresentation(PanelDetent.EXPANDED, 2, 5)), restored.presentations)
    }
}
