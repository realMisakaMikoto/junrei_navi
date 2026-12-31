package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.drawFor
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a route map looks from the moment it exists, while the card moves and the user moves the map. */
@OptIn(ExperimentalCoroutinesApi::class)
class RouteCameraTest {
    private val a = GeoPoint(1.0, 1.0)
    private val b = GeoPoint(2.0, 2.0)
    private val here = GeoPoint(1.5, 1.4)
    private val margins = MapInsetsPx(100, 100, 100, 100)
    private val whole = RouteAim.Frame(listOf(a, b), margins)
    private val follow = RouteAim.Follow(followFraming(TravelMode.WALK, isHeadingUp = true))
    private val camera = FakeRouteCamera()
    private var session = RouteMapSession(camera)

    /** Where another map was left. */
    private val left = RoutePose(GeoPoint(1.2, 1.3), 15.5)

    private var aim by mutableStateOf<RouteAim>(whole)
    private var cardHeight by mutableStateOf(0)
    private var bannerHeight by mutableStateOf(60)
    private val location = mutableStateOf<GeoPoint?>(here)
    private val heading = mutableStateOf<Float?>(null)

    private class FakeRouteCamera : RouteCamera {
        /** What the camera was asked for, in short, the oldest first. */
        val moves = mutableListOf<String>()
        val rooms = mutableListOf<MapInsetsPx>()
        var places: List<GeoPoint> = emptyList()
        var clear: MapInsetsPx? = null
        var isFollowing = false

        override fun prepare(room: RouteRoom, isFollowing: Boolean) {
            rooms += room.insets
        }

        override fun frame(places: List<GeoPoint>, clear: MapInsetsPx, isAnimated: Boolean) {
            this.places = places
            this.clear = clear
            moves += "${if (isAnimated) "glide" else "jump"} above ${clear.bottom}"
        }

        override fun goTo(position: RoutePose, clear: MapInsetsPx) {
            moves += "back at zoom ${position.zoom} above ${clear.bottom}"
        }

        override suspend fun follow(
            framing: FollowFraming,
            room: RouteRoom,
            location: State<GeoPoint?>,
            heading: State<Float?>,
            isJump: Boolean,
        ) {
            moves += "${if (isJump) "jump" else "glide"} to the user above ${room.insets.bottom}"
            isFollowing = true
            try { awaitCancellation() } finally { isFollowing = false }
        }
    }

    @Test fun bothEnginesReturnAlongTheShortArcWithTheSameScaleAndTilt() {
        val start = RoutePose(GeoPoint(10.0, 179.5), 13.0, 350.0, 45.0)
        val end = RoutePose(GeoPoint(12.0, -179.5), 17.0, 10.0, 0.0)
        val middle = start.toward(end, .5f)
        assertEquals(11.0, middle.center.latitude, 1e-9)
        assertEquals(180.0, kotlin.math.abs(middle.center.longitude), 1e-9)
        assertEquals(15.0, middle.zoom, 1e-9)
        assertEquals(0.0, middle.bearing, 1e-9)
        assertEquals(22.5, middle.tilt, 1e-9)
        assertEquals(end, start.toward(end, 1f))
    }

    private fun room() = RouteRoom(IntSize(1000, 2000), MapInsetsPx(left = 0, top = bannerHeight, right = 0, bottom = cardHeight), cardHeight > 0)

    private fun cameraTest(body: TestScope.(frame: () -> Unit) -> Unit) =
        effectsTest(content = { RouteCameraEffects(session, room(), aim, location, heading) }, body = body)

    /** The same with a map that is in use: the card stands still and the map is shown. */
    private fun shownMapTest(body: TestScope.(frame: () -> Unit) -> Unit) = cameraTest { frame ->
        cardHeight = 800
        frame()
        assertTrue(session.isPlaced)
        camera.moves.clear()
        body(frame)
    }

    @Test
    fun aNewMapIsPlacedBehindTheSceneAndShownOnceTheCardStandsStill() = cameraTest { frame ->
        assertFalse(session.isPlaced)
        assertEquals("It is where it belongs before anybody sees it", listOf("jump above 100"), camera.moves)
        cardHeight = 800
        frame()
        assertEquals("The card decides where the middle is", listOf("jump above 100", "jump above 900"), camera.moves)
        assertTrue(session.isPlaced)
    }

    @Test
    fun aCardThatNeverStandsStillHidesTheMapOnlyForAMoment() = cameraTest { frame ->
        drawFor(900, frame)
        assertFalse(session.isPlaced)
        drawFor(200, frame)
        assertTrue(session.isPlaced)
        cardHeight = 800
        frame()
        assertEquals("It makes room for the card once that stands still", listOf("jump above 100", "glide above 900"), camera.moves)
    }

    @Test
    fun aMapIsNotShownBeforeTheCardHadFramesToMoveIn() = cameraTest { frame ->
        // The app is in the background, or busy with the map, for longer than a card ever takes.
        advanceTimeBy(5_000)
        runCurrent()
        frame()
        assertFalse(session.isPlaced)
        cardHeight = 800
        frame()
        assertEquals("Nobody sees it move there", listOf("jump above 100", "jump above 900"), camera.moves)
        assertTrue(session.isPlaced)
    }

    @Test
    fun aNewMapIsAtTheUserAtOnceWhenItFollowsThem() {
        aim = follow
        cameraTest { frame ->
            cardHeight = 800
            frame()
            assertEquals(listOf("jump to the user above 0", "jump to the user above 800"), camera.moves)
            assertTrue(session.isPlaced)
            assertTrue(camera.isFollowing)
        }
    }

    @Test
    fun aMapInUseGlidesToWhatItShowsNext() = shownMapTest { frame ->
        aim = RouteAim.Frame(listOf(a, here, b), margins)
        frame()
        aim = follow
        frame()
        assertEquals(listOf("glide above 900", "glide to the user above 800"), camera.moves)
        aim = whole
        frame()
        assertFalse("Two of them would pull at the camera", camera.isFollowing)
    }

    @Test
    fun theWholeWayStaysInViewAsTheCardChanges() = shownMapTest { frame ->
        cardHeight = 500
        frame()
        assertEquals(listOf("glide above 600"), camera.moves)
    }

    @Test
    fun aMapTheUserHasMovedStaysWhereItIs() = shownMapTest { frame ->
        aim = RouteAim.Leave(whole)
        frame()
        cardHeight = 500
        frame()
        cardHeight = 1_100
        frame()
        assertEquals(emptyList<String>(), camera.moves)
        assertEquals("The map's credit still makes room for the card", 1_100, camera.rooms.last().bottom)
    }

    @Test
    fun aMapThatHasToBeMadeAgainStillOpensOnTheWay() {
        aim = RouteAim.Leave(whole)
        cameraTest { frame ->
            cardHeight = 800
            frame()
            assertEquals("The world is nothing the user has moved it to", listOf("jump above 100", "jump above 900"), camera.moves)
            cardHeight = 500
            frame()
            assertEquals(2, camera.moves.size)
        }
    }

    @Test
    fun aMapInPlaceOfAnotherGoesOnWhereTheUserHadMovedThat() {
        session = RouteMapSession(camera, left)
        aim = RouteAim.Leave(whole)
        cameraTest { frame ->
            cardHeight = 800
            frame()
            val moves = listOf("back at zoom 15.5 above 0", "back at zoom 15.5 above 800")
            assertEquals("The card decides where the middle is", moves, camera.moves)
            assertTrue(session.isPlaced)
            cardHeight = 500
            frame()
            assertEquals("From then on it stays", 2, camera.moves.size)
            aim = whole
            frame()
            assertEquals("glide above 600", camera.moves.last())
        }
    }

    @Test
    fun aMapInPlaceOfAnotherThatShowedTheRouteShowsItToo() {
        session = RouteMapSession(camera, left)
        cameraTest { frame ->
            cardHeight = 800
            frame()
            assertEquals(listOf("jump above 100", "jump above 900"), camera.moves)
        }
    }

    @Test
    fun aCardAtFullHeightDoesNotSqueezeTheRouteIntoTheStripAboveIt() = shownMapTest { frame ->
        cardHeight = 1_850
        frame()
        assertEquals("As above a card at half", listOf("glide above 1140"), camera.moves)
    }

    @Test
    fun aNewMapBehindABannerOverAllThatTheCardLeavesDoesNotShowTheWorld() {
        bannerHeight = 1_160
        cameraTest { frame ->
            cardHeight = 800
            frame()
            assertEquals(listOf("jump above 100", "jump above 900"), camera.moves)
            assertEquals("Behind the banner", 100, camera.clear?.top)
        }
    }

    @Test
    fun aFrameKeepsClearOfTheCardAndOfWhatFloatsOnEachSide() = shownMapTest { frame ->
        aim = whole.copy(margins = MapInsetsPx(left = 40, top = 50, right = 80, bottom = 90))
        frame()
        assertEquals(MapInsetsPx(left = 40, top = 60 + 50, right = 80, bottom = 800 + 90), camera.clear)
    }

    @Test
    fun theUserIsInViewWithTheWayAheadOfThem() = shownMapTest { frame ->
        assertEquals(listOf(a, b), camera.places)
        aim = whole.copy(withUser = true)
        frame()
        assertEquals(listOf(a, b, here), camera.places)
        // Without a position there is only the way.
        location.value = null
        aim = whole.copy(withUser = true, margins = MapInsetsPx(90, 90, 90, 90))
        frame()
        assertEquals(listOf(a, b), camera.places)
    }

    @Test
    fun aMapWithoutGuidanceKeepsWhatTheUserLooksAtUntilThereIsAnotherRoute() {
        var route by mutableStateOf(whole)
        lateinit var look: FreeLook
        effectsTest(content = {
            look = rememberFreeLook(route)
            RouteCameraEffects(session, room(), look.aim)
        }) { frame ->
            cardHeight = 800
            frame()
            camera.moves.clear()

            look.moved()
            frame()
            cardHeight = 500
            frame()
            route = whole.copy()
            frame()
            assertEquals("Neither the card nor the same route once more takes it away", emptyList<String>(), camera.moves)
            assertTrue(look.isMoved)

            look.showAll()
            frame()
            assertEquals(listOf("glide above 600"), camera.moves)

            look.moved()
            route = whole.copy(places = listOf(b, here))
            frame()
            assertFalse(look.isMoved)
            assertEquals(listOf("glide above 600", "glide above 600"), camera.moves)
            assertEquals(listOf(b, here), camera.places)
        }
    }

    @Test
    fun aTallHalfOpenDayKeepsItsMarkersAboveTheActualSheet() {
        val day = RouteRoom(IntSize(1080, 2000), MapInsetsPx(0, 120, 0, 1520), keepAboveCard = true)
        assertEquals(day.insets, day.frameInsets)
        val clear = requireNotNull(day.clearAround(MapInsetsPx(144, 144, 144, 144)))
        assertTrue((day.viewport.height + clear.top - clear.bottom) / 2 < 480)
        assertTrue(day.isOpen)
        val expanded = day.copy(keepAboveCard = false, insets = day.insets.copy(bottom = 1850))
        assertFalse(expanded.isOpen)
        assertEquals(1040, expanded.frameInsets.bottom)
    }

    @Test
    fun aCardAtFullHeightLeavesNoRoomForAButton() {
        fun isOpen(card: Int) = RouteRoom(IntSize(1000, 2000), MapInsetsPx(0, 60, 0, card)).isOpen
        assertTrue(isOpen(300))
        assertTrue(isOpen(1_000))
        assertFalse(isOpen(1_850))
    }

    @Test
    fun askingForTheWholeWayOnceMoreBringsItBack() = shownMapTest { frame ->
        val guidance = MapGuidance(here, follow.framing, view = GuidanceView.OVERVIEW, overviewRequest = 1)
        aim = guidance.aim(whole)
        frame()
        aim = guidance.copy(location = b).aim(whole)
        frame()
        assertEquals("Only a new position", listOf("glide above 900"), camera.moves)
        aim = guidance.copy(overviewRequest = 2).aim(whole)
        frame()
        assertEquals(listOf("glide above 900", "glide above 900"), camera.moves)
    }

    @Test
    fun whatTheMapShowsUnderGuidance() {
        fun shown(view: GuidanceView, at: GeoPoint? = here) = MapGuidance(at, follow.framing, view = view).aim(whole)

        assertEquals(follow, shown(GuidanceView.FOLLOW))
        assertEquals("Nobody to follow yet", whole, shown(GuidanceView.FOLLOW, at = null))
        assertEquals(whole, shown(GuidanceView.OVERVIEW))
        assertEquals(RouteAim.Leave(whole), shown(GuidanceView.FREE))
    }
}
