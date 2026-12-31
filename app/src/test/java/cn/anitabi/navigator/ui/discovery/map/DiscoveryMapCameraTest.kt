package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.Density
import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which view a map opens on, and what becomes of a move while the card around it changes. */
class DiscoveryMapCameraTest {
    private val tokyo = GeoPoint(35.68, 139.77)
    private val osaka = GeoPoint(34.70, 135.50)
    private val low = DiscoveryMapPadding(top = 60, bottom = 800)
    private val high = DiscoveryMapPadding(top = 60, bottom = 1_100)
    private val saved = DiscoveryCameraPosition(tokyo, 15f, bearing = 40f)
    private val map = FakeDiscoveryMap()
    private val session = DiscoveryMapSession(map)
    private val state = DiscoveryMapState().apply { width = 1000; height = 2000 }
    private val newest = mutableStateOf<DiscoveryCameraCommand?>(null)
    private val applied = mutableListOf<Pair<Long, DiscoveryCameraPosition>>()
    private val events = mutableStateOf(DiscoveryMapEvents(
        onVisibleIdsChanged = {}, onPointClick = {}, onOverlapClick = {}, onSubjectClick = {}, onCameraChanged = {},
        onManualMove = {}, onUnavailable = { throw AssertionError("The map must not count as broken") },
        onCameraCommandApplied = { sequence, camera -> applied += sequence to camera },
        onViewportInvalidated = {}, onViewportCalculated = { _, _ -> false },
    ))

    private fun scene(padding: DiscoveryMapPadding = low, last: DiscoveryCameraPosition? = null, version: String = "v1") =
        DiscoveryMapScene(version, emptyList(), emptySet(), null, false, false, padding, null, Density(1f), startCamera = last)

    private fun follow(command: DiscoveryCameraCommand, padding: DiscoveryMapPadding = low, version: String = "v1") {
        newest.value = command
        session.follow(command, state, scene(padding, version = version), { true }, newest, events)
    }

    /** A map that shows [at], as after its first command. */
    private fun showing(at: DiscoveryCameraPosition) {
        session.layOut(state, scene(last = at), null)
        session.isPlaced = true
        session.mapSettled = true
    }

    @Test fun recreatedViewDoesNotReapplyACompletedRestoreOverALaterDrag() {
        val requested = DiscoveryCameraCommand.Restore(5L, saved)
        state.consumedCommand = requested.sequence
        state.lastCamera = DiscoveryCameraPosition(osaka, 17f, 23f)
        session.layOut(state, scene(last = saved), requested)
        follow(requested)
        assertEquals(listOf(state.lastCamera), map.restored)
        assertTrue(applied.isEmpty())
    }

    @Test fun anInterruptedFlightArrivesOnTheReplacementWithoutFlyingTwice() {
        val requested = DiscoveryCameraCommand.Locate(8L, osaka, zoom = 17f, animate = true)
        state.consumedCommand = requested.sequence
        state.interruptedCommand = requested.sequence
        showing(saved)
        follow(requested)
        follow(requested)
        assertEquals(emptyList<FakeDiscoveryMap.Leg>(), map.legs)
        assertEquals(listOf(8L), applied.map { it.first })
        assertEquals(osaka, applied.single().second.center)
        assertNull(state.interruptedCommand)
    }

    @Test fun duplicateFinishAndLateCallbacksAfterResizeCannotApplyTheCommandAgain() {
        val completions = mutableListOf<() -> Unit>()
        val delayed = object : DiscoveryMapAdapter by map {
            override fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit) {
                map.restore(position)
                completions += onSettled
            }
        }
        val active = DiscoveryMapSession(delayed) { 0L }.apply { isPlaced = true }
        val command = DiscoveryCameraCommand.Restore(14L, saved)
        newest.value = command
        fun request(padding: DiscoveryMapPadding) =
            active.follow(command, state, scene(padding), { true }, newest, events)
        request(low)
        active.layOut(state, scene(high), command)
        completions.first()()
        assertTrue(applied.isEmpty())
        request(high)
        assertEquals(2, completions.size)
        completions[1]()
        completions[1]()
        completions[0]()
        assertEquals(listOf(14L), applied.map { it.first })
    }

    @Test fun aNewMapOpensOnTheViewItIsAboutToBringBack() {
        session.layOut(state, scene(last = DiscoveryCameraPosition(osaka, 9f)), DiscoveryCameraCommand.Restore(1, saved))
        assertEquals(listOf(saved), map.restored)
    }

    @Test fun aNewMapWithNothingToBringBackOpensWhereTheLastOneWas() {
        session.layOut(state, scene(last = saved), DiscoveryCameraCommand.FitAll(1, setOf("a")))
        assertEquals(listOf(saved), map.restored)
    }

    @Test fun onlyAMapNobodyHasLookedAtOpensOnTheCountry() {
        session.layOut(state, scene(), null)
        assertEquals(listOf(INITIAL_OVERVIEW), map.restored)
    }

    @Test fun theFirstViewIsSetAgainForEveryRoomUntilTheMapIsPlaced() {
        session.layOut(state, scene(low, saved), null)
        session.layOut(state, scene(high, saved), null)
        assertEquals(listOf(saved, saved), map.restored)
        session.isPlaced = true
        session.layOut(state, scene(low, saved), null)
        assertEquals("A map in its place keeps what it shows", 2, map.restored.size)
        assertEquals(low, map.layouts.last().padding)
    }

    @Test fun theSameRoomIsNotGivenTwice() {
        session.layOut(state, scene(low, saved), null)
        session.layOut(state, scene(low, saved), null)
        assertEquals(1, map.layouts.size)
    }

    @Test fun aCommandGetsTheNewRoomFirst() {
        showing(saved)
        follow(DiscoveryCameraCommand.FitCoordinates(1, listOf(tokyo, osaka)), padding = high)
        assertEquals(high, map.layouts.last().padding)
        assertEquals(high.content(1000, 2000), map.frames.single().content)
        assertEquals(listOf(1L), applied.map { it.first })
        assertNull(session.pendingCommand)
    }

    @Test fun aFlightGoesOnWhenTheCardChanges() {
        showing(saved)
        val locate = DiscoveryCameraCommand.Locate(1, osaka, zoom = 16f, animate = true)
        follow(locate)
        assertEquals("Osaka is out of sight, so the flight begins by zooming out", 1, map.legs.size)
        val firstLeg = map.legs.single()
        map.view = map.view.copy(zoom = 7f)

        session.layOut(state, scene(high), locate)
        // The SDK reports the stop that the new room brought about.
        firstLeg.cancel()
        assertEquals("A stop on the way is no arrival", emptyList<Pair<Long, DiscoveryCameraPosition>>(), applied)
        assertEquals(1L, session.pendingCommand)

        follow(locate, padding = high)
        map.landUntil { applied.isNotEmpty() }
        assertEquals(osaka, applied.single().second.center)
        assertEquals(16f, applied.single().second.zoom)
        assertNull(session.pendingCommand)
    }

    @Test fun aFlightThatStartsAgainEndsAsCloseAsItWasGoingTo() {
        showing(saved.copy(zoom = 18f))
        val locate = DiscoveryCameraCommand.Locate(1, osaka, zoom = 14f, animate = true)
        follow(locate)
        map.view = map.view.copy(zoom = 7f)
        session.layOut(state, scene(high), locate)
        follow(locate, padding = high)
        assertEquals("A locate never zooms out of a closer view", 18f, map.legs.last().zoom)
    }

    @Test fun aBetterPositionOnTheWayDoesNotZoomOut() {
        showing(saved.copy(zoom = 18f))
        follow(DiscoveryCameraCommand.Locate(1, osaka, zoom = 14f, animate = true))
        map.view = map.view.copy(zoom = 7f)
        follow(DiscoveryCameraCommand.Locate(2, GeoPoint(34.71, 135.51), zoom = 15f, animate = true))
        assertEquals(18f, map.legs.last().zoom)
    }

    @Test fun theNextLocateIsMeasuredFromWhatIsOnTheScreen() {
        showing(saved.copy(zoom = 18f))
        follow(DiscoveryCameraCommand.Locate(1, tokyo, zoom = 14f, animate = true))
        map.landUntil { applied.isNotEmpty() }
        map.view = map.view.copy(zoom = 12f)
        follow(DiscoveryCameraCommand.Locate(2, tokyo, zoom = 14f, animate = true))
        assertEquals(14f, map.legs.last().zoom)
    }

    @Test fun newPlacesDoNotStartAFlightAgain() {
        showing(saved)
        val locate = DiscoveryCameraCommand.Locate(1, osaka, animate = true)
        follow(locate)
        follow(locate, version = "v2")
        assertEquals(1, map.legs.size)
        map.landUntil { applied.isNotEmpty() }
        val legs = map.legs.size
        follow(locate, version = "v3")
        assertEquals("A finished command is not run again", legs, map.legs.size)
    }

    @Test fun aClearedCommandStopsItsFlight() {
        showing(saved)
        follow(DiscoveryCameraCommand.Locate(1, osaka, animate = true))
        session.dropPendingCommand()
        assertEquals(1, map.stops)
        map.legs.last().cancel()
        assertEquals(1, map.legs.size)
        assertEquals(emptyList<Pair<Long, DiscoveryCameraPosition>>(), applied)
        session.dropPendingCommand()
        assertEquals("With nothing under way there is nothing to stop", 1, map.stops)
    }

    @Test fun aViewBetweenTwoLegsOfAFlightIsNotWorthRemembering() {
        showing(saved)
        assertTrue(session.restsForGood(state, null))
        val locate = DiscoveryCameraCommand.Locate(1, osaka, animate = true)
        assertFalse("The next view is already asked for", session.restsForGood(state, locate))
        follow(locate)
        assertFalse(session.restsForGood(state, locate))
        map.landUntil { applied.isNotEmpty() }
        assertTrue("Until the caller clears it, a finished command is still there", session.restsForGood(state, locate))
        assertTrue(session.restsForGood(state, null))
    }

    @Test fun aPlaceIsShownOnceItIsOnTheMap() {
        showing(saved)
        val focus = DiscoveryCameraCommand.Focus(1, "1::a")
        follow(focus)
        assertEquals(emptyList<GeoPoint>(), map.focused)
        state.index = DiscoverySpatialIndex(DiscoveryIndexKey("v1"), listOf(IndexedDiscoveryPoint("1::a", osaka)))
        state.displayPoints = mapOf("1::a" to osaka)
        follow(focus)
        assertEquals(listOf(osaka), map.focused)
        assertEquals(listOf(1L), applied.map { it.first })
    }

    @Test fun placesAreFramedInTheRoomOfAHalfHeightCardUnderAFullHeightOne() {
        val full = DiscoveryMapPadding(top = 60, bottom = 1_850)
        val content = full.content(1000, 2000)
        assertTrue("A strip of a few pixels is no map to frame places on", content.bottom - content.top > 800)
        assertEquals("The mark of the map's makers stays above the card", 150f, full.free(1000, 2000).bottom)
        assertEquals("What a card at half leaves free is used as it is", 900f, high.content(1000, 2000).bottom)
    }

    @Test fun aSideCardKeepsItsSideFree() {
        val side = DiscoveryMapPadding(left = 400, top = 0, bottom = 0)
        assertEquals(ScreenRect(400f, 0f, 1000f, 500f), side.content(1000, 500))
    }
}
