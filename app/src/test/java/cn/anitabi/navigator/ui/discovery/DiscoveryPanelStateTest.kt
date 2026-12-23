package cn.anitabi.navigator.ui.discovery

import org.junit.Assert.*
import org.junit.Test

class DiscoveryPanelStateTest {
    @Test fun returnsToEachContentsOwnDetentAndScroll() {
        val overview = PanelPresentation(PanelDetent.EXPANDED, 12, 33)
        val subject = PanelPresentation(PanelDetent.HALF, 4, 17)
        val state = DiscoveryPanelState().remember(overview)
            .open(DiscoveryPanel.Subject(42)).remember(subject)
            .open(DiscoveryPanel.Point("42::point"))
            .remember(PanelPresentation(PanelDetent.EXPANDED, 2, 0))
        assertEquals(DiscoveryPanel.Point("42::point"), state.current)
        assertEquals(subject, state.back().presentation)
        assertEquals(overview, state.back().back().presentation)
        assertFalse(state.back().back().canGoBack)
    }

    @Test fun reopeningAncestorPopsInsteadOfStackingDuplicateSheets() {
        val state = DiscoveryPanelState().open(DiscoveryPanel.Subject(42))
            .open(DiscoveryPanel.Point("42::point")).open(DiscoveryPanel.Subject(42))
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Subject(42)), state.stack)
        assertEquals(state, state.open(DiscoveryPanel.Subject(42)))
    }

    @Test fun theHomeCardLiesOnTopOfTheCardThatLedToIt() {
        val left = PanelPresentation(PanelDetent.EXPANDED, 12, 30)
        val search = DiscoveryPanelState().open(DiscoveryPanel.Search).remember(left)
        val home = search.openHomeOnTop()
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Search, DiscoveryPanel.Overview), home.stack)
        assertEquals(PanelDetent.HALF, home.presentation.detent)
        assertEquals("The search is found as it was left", search, home.back())
        assertEquals("Another city", home, home.openHomeOnTop())
        assertEquals("There is nothing to go back to from the first card", DiscoveryPanelState(), DiscoveryPanelState().openHomeOnTop())

        assertEquals(home.stack + DiscoveryPanel.Subject(1), home.open(DiscoveryPanel.Subject(1)).stack)
        assertEquals("One search at a time", search.stack, home.open(DiscoveryPanel.Search).stack)
        assertEquals("Going home leaves everything", listOf(DiscoveryPanel.Overview), home.open(DiscoveryPanel.Overview).stack)
    }

    @Test fun restoredKeysRetainCompositePointIdentity() {
        val point = DiscoveryPanel.Point("42::a:b")
        assertEquals(point, DiscoveryPanel.fromKey(point.key))
        assertNull(DiscoveryPanel.fromKey("subject:bad"))
    }

    @Test fun homeLayersRestoreFromTheirKeys() {
        listOf(DiscoveryPanel.Search, DiscoveryPanel.Trip, DiscoveryPanel.Trips, DiscoveryPanel.Shown, DiscoveryPanel.RemoteWork(7))
            .forEach { assertEquals(it, DiscoveryPanel.fromKey(it.key)) }
        assertNull(DiscoveryPanel.fromKey("remote:bad"))
    }

    @Test fun searchOpensTallAndOtherLayersOpenAtTheMiddle() {
        assertEquals(PanelDetent.EXPANDED, DiscoveryPanelState().open(DiscoveryPanel.Search).presentation.detent)
        assertEquals(PanelDetent.HALF, DiscoveryPanelState().presentation.detent)
        assertEquals(PanelDetent.HALF, DiscoveryPanelState().open(DiscoveryPanel.Trip).presentation.detent)
    }

    @Test fun whatIsTappedOnTheMapTakesThePlaceOfTheLastTap() {
        val first = DiscoveryPanelState().openFromMap(DiscoveryPanel.Point("1::a"))
        val second = first.openFromMap(DiscoveryPanel.Overlap)
        val third = second.openFromMap(DiscoveryPanel.Point("1::b"))
        assertEquals(listOf(DiscoveryPanel.Overview, DiscoveryPanel.Point("1::b")), third.stack)
        assertEquals(listOf(DiscoveryPanel.Overview), third.back().stack)
        assertEquals(third, third.openFromMap(DiscoveryPanel.Point("1::b")))
    }

    @Test fun aTapOnTheMapLeavesTheCardsOpenedInLists() {
        val listed = DiscoveryPanelState().open(DiscoveryPanel.Subject(1)).open(DiscoveryPanel.Point("1::a"))
        val tapped = listed.openFromMap(DiscoveryPanel.Point("1::b")).openFromMap(DiscoveryPanel.Point("1::c"))
        assertEquals(listed.stack + DiscoveryPanel.Point("1::c"), tapped.stack)
        assertEquals(listed.stack, tapped.back().stack)
        // The card under it may be tapped as well; what lies above it closes, as for any other card.
        assertEquals(listed.stack, tapped.openFromMap(DiscoveryPanel.Point("1::a")).stack)
    }

    @Test fun aClosedCardIsNoLongerOneFromTheMap() {
        val place = DiscoveryPanel.Point("1::a")
        val closed = DiscoveryPanelState().openFromMap(place).back()
        assertEquals(emptySet<String>(), closed.fromMap)
        val again = closed.open(place).openFromMap(DiscoveryPanel.Point("1::b"))
        assertEquals(listOf(DiscoveryPanel.Overview, place, DiscoveryPanel.Point("1::b")), again.stack)
    }

    @Test fun aCardThatIsOpenedIsNeverTuckedAway() {
        val work = DiscoveryPanel.Subject(1)
        val place = DiscoveryPanel.Point("1::a")
        val tucked = PanelPresentation(PanelDetent.COLLAPSED, 4, 17)
        val open = DiscoveryPanelState().remember(tucked).open(work).remember(tucked)
        assertEquals("It keeps its place in the list", PanelPresentation(PanelDetent.HALF, 4, 17), open.back().open(work).presentation)
        assertEquals(PanelDetent.HALF, open.open(work).presentation.detent)
        assertEquals(PanelDetent.HALF, open.openFromMap(place).openFromMap(work).presentation.detent)
        assertEquals(PanelDetent.HALF, open.open(DiscoveryPanel.Overview).presentation.detent)
        assertEquals(PanelDetent.HALF, open.openHomeOnTop().presentation.detent)
        assertEquals(PanelDetent.HALF, DiscoveryPanelState().remember(tucked).openHomeOnTop().presentation.detent)
        assertEquals("Going back finds it as it was left", tucked, open.back().presentation)
        assertEquals(tucked, open.openFromMap(place).back().presentation)
        val search = DiscoveryPanelState().open(DiscoveryPanel.Search).remember(tucked)
        assertEquals(PanelDetent.EXPANDED, search.back().open(DiscoveryPanel.Search).presentation.detent)
    }

    @Test fun onlyACardAtFullHeightMakesRoomForTheMap() {
        val full = DiscoveryPanelState().remember(PanelPresentation(PanelDetent.EXPANDED, 3, 9))
        assertEquals(PanelPresentation(PanelDetent.HALF, 3, 9), full.makingRoomForMap().presentation)
        listOf(PanelDetent.HALF, PanelDetent.COLLAPSED).forEach { detent ->
            val state = DiscoveryPanelState().remember(PanelPresentation(detent, 3, 9))
            assertSame(state, state.makingRoomForMap())
        }
    }

    @Test fun aForgottenCardOpensLikeNew() {
        val list = DiscoveryPanelState().open(DiscoveryPanel.Overlap).remember(PanelPresentation(PanelDetent.EXPANDED, 3, 9))
        assertEquals(PanelPresentation(PanelDetent.HALF), list.forget(DiscoveryPanel.Overlap).presentation)
        assertEquals(list, list.forget(DiscoveryPanel.Trip))
    }
}
