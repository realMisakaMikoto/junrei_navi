package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.drawFor
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the map gets its room and when a camera command runs, as the card around the map moves and rests. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryMapEffectsTest {
    private val tokyo = GeoPoint(35.68, 139.77)
    private val osaka = GeoPoint(34.70, 135.50)
    private val saved = DiscoveryCameraPosition(tokyo, 15f)
    private val nothing = DiscoveryMapPadding()
    private val low = DiscoveryMapPadding(top = 60, bottom = 800)
    private val high = DiscoveryMapPadding(top = 60, bottom = 1_100)
    private val map = FakeDiscoveryMap()
    private val session = DiscoveryMapSession(map) { 0L }
    private val state = DiscoveryMapState().apply { width = 1000; height = 2000 }
    private val applied = mutableListOf<Long>()
    private var command by mutableStateOf<DiscoveryCameraCommand?>(null)
    private var card by mutableStateOf(Card(nothing, isSettled = false))
    private val events = DiscoveryMapEvents(
        onVisibleIdsChanged = {}, onPointClick = {}, onOverlapClick = {}, onSubjectClick = {}, onCameraChanged = {},
        onManualMove = {}, onUnavailable = { throw AssertionError("The map must not count as broken") },
        onCameraCommandApplied = { sequence, _ -> applied += sequence; command = null },
        onViewportInvalidated = {}, onViewportCalculated = { _, _ -> false },
    )

    /** The room the last card at rest took, and whether the one that is open now has come to rest. */
    private class Card(val padding: DiscoveryMapPadding, val isSettled: Boolean)

    /** Runs the effects of a map as the app does; `frame` draws what has changed since the last one. */
    private fun mapTest(body: TestScope.(frame: () -> Unit) -> Unit) = effectsTest(
        content = {
            val scene = DiscoveryMapScene("v1", emptyList(), emptySet(), null, false, false, card.padding, null, Density(1f),
                startCamera = saved, isCardSettled = card.isSettled)
            val newest = rememberUpdatedState(command)
            val listeners = rememberUpdatedState(events)
            DiscoveryLayoutEffect(state, session, scene, newest, listeners)
            DiscoveryCommandEffect(state, session, scene, command, { true }, listeners)
        },
        body = body,
    )

    /** The same, with a map that is already in use. */
    private fun shownMapTest(body: TestScope.(frame: () -> Unit) -> Unit) = mapTest { frame ->
        card = Card(low, isSettled = true)
        frame()
        assertTrue(session.isShown)
        assertEquals(low, map.layouts.last().padding)
        session.mapSettled = true
        body(frame)
    }

    @Test fun aNewMapIsHiddenUntilTheCardIsAtRest() = mapTest { frame ->
        assertFalse(session.isShown)
        assertEquals("It is already where it will be seen", listOf(saved), map.restored)
        card = Card(low, isSettled = true)
        frame()
        assertTrue(session.isShown)
        assertEquals("The view is set for the room it is seen in", listOf(saved, saved), map.restored)
        assertEquals(low, map.layouts.last().padding)
    }

    @Test fun aCardThatDoesNotComeToRestHidesTheMapOnlyForAMoment() = mapTest { frame ->
        drawFor(900, frame)
        assertFalse(session.isShown)
        drawFor(200, frame)
        assertTrue(session.isShown)
    }

    @Test fun aMapThatIsMadeWhileNothingIsDrawnStillWaitsForTheCard() = mapTest { frame ->
        command = DiscoveryCameraCommand.Restore(1, saved)
        frame()
        // The app is in the background, or busy with the map: the card moves with the frames, and there are none.
        advanceTimeBy(5_000)
        runCurrent()
        frame()
        assertFalse("The card had no frame to move in", session.isShown)
        card = Card(low, isSettled = true)
        frame()
        assertTrue(session.isShown)
        assertEquals("The view is set for the room above the card", low, map.roomsRestoredIn.last())
        assertEquals(listOf(1L), applied)
    }

    @Test fun aMapThatWasShownUnderAMovingCardIsPutRightWhenTheCardRests() = mapTest { frame ->
        command = DiscoveryCameraCommand.Restore(1, saved)
        frame()
        drawFor(1_100, frame)
        assertTrue(session.isShown)
        assertEquals("So far it is set for the whole screen", nothing, map.roomsRestoredIn.last())
        card = Card(low, isSettled = true)
        frame()
        assertEquals(low, map.roomsRestoredIn.last())
        assertEquals(saved, map.view)
        card = Card(high, isSettled = true)
        frame()
        assertEquals("From now on the card moves over what the map shows", low, map.roomsRestoredIn.last())
    }

    @Test fun aMapThatTheUserHasMovedUnderAMovingCardStaysWhereItIs() = mapTest { frame ->
        drawFor(1_100, frame)
        session.takenByHand(state, command)
        val restored = map.restored.size
        card = Card(low, isSettled = true)
        frame()
        assertEquals(low, map.layouts.last().padding)
        assertEquals("Nobody takes it away from them", restored, map.restored.size)
    }

    @Test fun aGestureEndsWhatTheMapWasAboutToShow() = mapTest { frame ->
        command = DiscoveryCameraCommand.Restore(1, saved)
        frame()
        session.takenByHand(state, command)
        assertTrue("Whoever moves the map wants to see it", session.isShown)
        card = Card(low, isSettled = true)
        frame()
        assertEquals(emptyList<Long>(), applied)
        assertEquals("Only the first view, before the gesture", 1, map.restored.size)
    }

    @Test fun aNewMapIsShownWithItsFirstMoveDone() = mapTest { frame ->
        command = DiscoveryCameraCommand.Restore(1, saved.copy(zoom = 9f))
        frame()
        assertEquals("The card still moves", emptyList<Long>(), applied)
        assertFalse(session.isShown)
        card = Card(low, isSettled = true)
        frame()
        assertEquals(listOf(1L), applied)
        assertEquals(9f, map.view.zoom)
        assertTrue(session.isShown)
    }

    @Test fun aMapThatWaitsForItsPlacesIsNotHiddenForLong() = mapTest { frame ->
        command = DiscoveryCameraCommand.FitAll(1, setOf("1::a"))
        card = Card(low, isSettled = true)
        frame()
        assertFalse("The places may be there in a moment", session.isShown)
        drawFor(1_100, frame)
        assertTrue(session.isShown)
        assertEquals(emptyList<Long>(), applied)
        state.displayPoints = mapOf("1::a" to osaka)
        state.index = DiscoverySpatialIndex(DiscoveryIndexKey("v1"), listOf(IndexedDiscoveryPoint("1::a", osaka)))
        frame()
        assertEquals("They are framed as soon as they are", listOf(osaka), map.frames.single().places)
        assertEquals(listOf(1L), applied)
    }

    @Test fun aMoveWaitsForTheCardItIsMeantFor() = shownMapTest { frame ->
        card = Card(low, isSettled = false)
        command = DiscoveryCameraCommand.FitCoordinates(1, listOf(tokyo, osaka))
        frame()
        assertEquals("The card has not reached its height", 0, map.frames.size)
        card = Card(high, isSettled = true)
        frame()
        assertEquals(high.content(1000, 2000), map.frames.single().content)
        assertEquals(listOf(1L), applied)
    }

    @Test fun aFlightGoesOnUnderACardThatOpens() = shownMapTest { frame ->
        command = DiscoveryCameraCommand.Locate(1, osaka, zoom = 16f, animate = true)
        frame()
        val leg = map.legs.single()
        card = Card(low, isSettled = false)
        frame()
        assertEquals("A card that moves does not touch it", 0, map.stops)
        assertEquals(1, map.legs.size)

        map.view = map.view.copy(zoom = 7f)
        card = Card(high, isSettled = true)
        frame()
        // The SDK reports the stop that the new room brought about.
        leg.cancel()
        assertEquals(emptyList<Long>(), applied)
        assertTrue("It flies on from where it is", map.legs.size > 1)
        map.landUntil { applied.isNotEmpty() }
        assertEquals(osaka, map.view.center)
        assertEquals(16f, map.view.zoom)
        assertEquals(listOf(1L), applied)
    }

    @Test fun aFlightThatIsNoLongerWantedStops() = shownMapTest { frame ->
        command = DiscoveryCameraCommand.Locate(1, osaka, animate = true)
        frame()
        command = null
        frame()
        assertEquals(1, map.stops)
        assertEquals(emptyList<Long>(), applied)
    }

    @Test fun aDragIsNotCutShortByTheCardThatTucksItselfAway() = shownMapTest { frame ->
        state.cameraMoving = true
        val layouts = map.layouts.size
        card = Card(high, isSettled = true)
        frame()
        assertEquals(layouts, map.layouts.size)
        state.cameraMoving = false
        frame()
        assertEquals(high, map.layouts.last().padding)
        assertEquals("What it shows stays", saved, map.view)
    }
}
