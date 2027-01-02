package cn.anitabi.navigator.ui.home

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.data.series.SeriesGroup
import cn.anitabi.navigator.data.series.SeriesResult
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportSnapshot
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPoint
import cn.anitabi.navigator.ui.discovery.rescoped
import cn.anitabi.navigator.ui.home.HomeFixture.POINTS_PER_SUBJECT
import cn.anitabi.navigator.ui.home.HomeFixture.fixture
import cn.anitabi.navigator.ui.home.HomeFixture.id
import cn.anitabi.navigator.ui.home.HomeFixture.subjects
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.search.RemoteWork
import cn.anitabi.navigator.ui.sheet.SheetStages
import cn.anitabi.navigator.ui.tapOnScreen
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** The card of the home screen together with what comes from the phone: its bars, its keyboard and messages. */
class HomeCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** What the window is told about the bars and the keyboard. */
    private var insets by mutableStateOf(windowInsets())

    /** How high the window is, which a split screen can change at any time. */
    private var windowHeight by mutableStateOf(WINDOW)

    /** How often the keyboard was asked to go away. */
    private var hidden = 0
    private val keyboard = object : SoftwareKeyboardController {
        override fun show() = Unit
        override fun hide() { hidden++ }
    }

    @Test
    fun aMessageLiesOnTopOfAFullyOpenCard() {
        val message = "Synthetic message"
        insets = windowInsets(statusBar = STATUS_BAR)
        composeRule.mainClock.autoAdvance = false
        show(HomeHarness(initial = fixture().copy(message = message).withCard(PanelDetent.EXPANDED)))
        composeRule.mainClock.advanceTimeBy(1_000)

        val capsule = composeRule.onNode(IS_READ_OUT and hasAnyChild(hasText(message))).assertIsDisplayed()
        val card = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        val bounds = capsule.getUnclippedBoundsInRoot()
        assertTrue("$card has to reach under $bounds", card.top < bounds.bottom - 10.dp)
        // Beside the words the capsule is ink from its top to its bottom, and the card is white paper.
        val pixels = capsule.captureToImage().toPixelMap()
        val beside = (4 until pixels.height - 4).map { row -> pixels[BESIDE_THE_WORDS, row].luminance() }
        assertTrue("$beside", beside.all { it < 0.2f })
    }

    @Test
    fun theSearchOpensFullyWhenTheKeyboardWouldCoverIt() {
        val harness = HomeHarness()
        show(harness)
        listOf(PanelDetent.COLLAPSED, PanelDetent.HALF).forEach { detent ->
            harness.open(DiscoveryPanel.Search)
            composeRule.runOnIdle { harness.state = harness.state.withCard(detent) }
            keyboardComesUp()
            composeRule.waitUntil("open from $detent", 5_000) { harness.state.panel.presentation.detent == PanelDetent.EXPANDED }
            composeRule.waitForIdle()
            val free = composeRule.onNodeWithTag(TestTags.HOME).getUnclippedBoundsInRoot().bottom - KEYBOARD.dp
            val field = composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertIsDisplayed().getUnclippedBoundsInRoot()
            val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$field above $free", field.bottom < free)
            assertTrue("$list above $free", list.bottom <= free + 1.dp && list.bottom - list.top > 150.dp)

            // The keyboard goes again and the card stays open.
            insets = windowInsets()
            composeRule.runOnIdle { assertEquals(PanelDetent.EXPANDED, harness.state.panel.presentation.detent) }
        }
    }

    @Test
    fun aKeyboardWithoutASearchMovesNoCard() {
        val harness = HomeHarness()
        show(harness)
        keyboardComesUp()
        composeRule.runOnIdle { assertEquals(PanelDetent.HALF, harness.state.panel.presentation.detent) }
    }

    @Test
    fun backUncoversTheMapBeforeItLeavesTheApp() {
        val harness = HomeHarness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.runOnIdle { assertEquals(PanelDetent.EXPANDED, harness.state.panel.presentation.detent) }
        Espresso.pressBack()
        composeRule.onNodeWithTag(TestTags.HOME).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(PanelDetent.HALF, harness.state.panel.presentation.detent) }
    }

    @Test
    fun aTapOnTheHandlePutsTheKeyboardAway() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Search)
        composeRule.runOnIdle { hidden = 0 }
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.runOnIdle { assertEquals(1, hidden) }
    }

    @Test
    fun aPausedTripIsNotCalledUnderWay() {
        val trip = OngoingTrip("trip", "Synthetic trip", done = 1, total = 3, isPaused = true)
        show(HomeHarness(ongoing = trip))
        composeRule.onNodeWithText(ongoingStatus(trip)).assertIsDisplayed()
        composeRule.onNodeWithText(HomeCopy.ONGOING, substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(HomeCopy.BACK_TO_NAV).assertIsDisplayed()
    }

    @Test
    fun aDoubleTapFillsTheTripAndDoesNotEmptyItAgain() {
        val all = subjects.first { it.id == 101L }.pointIds.toSet()
        val harness = HomeHarness(selected = setOf(id(101, 4)))
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.letButtonsSettle()
        val button = composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL)
        button.performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(all, harness.selectedIds) }
        button.assert(hasText(WorkCopy.REMOVE_ALL))

        composeRule.mainClock.advanceTimeBy(1_000)
        button.performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(emptySet<String>(), harness.selectedIds) }
        button.assert(hasText(WorkCopy.addAll(all.size)))
    }

    @Test
    fun aDoubleTapKeepsAPlaceInTheTripAndAWorkOnTheMap() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101), series = SeriesResult.Found(SeriesGroup(listOf(101, 102))))
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.WORK_PIN).performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(listOf(101L), harness.state.pinnedSubjectIds) }
        composeRule.onNodeWithTag(TestTags.SERIES_PIN_ALL).performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(listOf(101L, 102L), harness.state.pinnedSubjectIds) }

        harness.open(DiscoveryPanel.Point(id(101, 0)))
        val add = composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT)
        add.performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(setOf(id(101, 0)), harness.selectedIds) }
        // Whoever has read the new words and taps means them.
        composeRule.mainClock.advanceTimeBy(1_000)
        add.performClick()
        composeRule.runOnIdle { assertEquals(emptySet<String>(), harness.selectedIds) }

        // The plus of a row is the same button.
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNode(hasContentDescription(PointCopy.ADD) and hasAnyAncestor(hasTestTag(TestTags.pointRow(id(101, 0)))))
            .performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(setOf(id(101, 0)), harness.selectedIds) }
    }

    @Test
    fun aDoubleTapOnARelatedWorkKeepsItOnTheMap() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101), series = SeriesResult.Found(SeriesGroup(listOf(101), related = listOf(102))))
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.relatedChip(102)))
        composeRule.onNodeWithTag(TestTags.relatedChip(102)).performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(listOf(102L), harness.state.pinnedSubjectIds) }
    }

    /** Its places are not on the map, so a row opens nothing: it does the same as its plus. */
    @Test
    fun aDoubleTapOnAPlaceOfAWorkFromBangumiKeepsItInTheTrip() {
        val work = Anime(7, "Synthetic work")
        val place = PilgrimagePoint("a", "Synthetic place", GeoPoint(0.0, 0.0))
        val harness = HomeHarness()
        harness.remoteWorks = mapOf(work.subjectId to RemoteWork(work, data = PilgrimageData(work, listOf(place), 1)))
        show(harness)
        harness.open(DiscoveryPanel.RemoteWork(work.subjectId))
        val row = composeRule.onNodeWithTag(TestTags.pointRow("7::a"))
        row.performTouchInput { doubleClick() }
        composeRule.runOnIdle { assertEquals(setOf("7::a"), harness.selectedIds) }

        composeRule.letButtonsSettle()
        row.performClick()
        composeRule.runOnIdle { assertEquals(emptySet<String>(), harness.selectedIds) }
    }

    @Test
    fun aDoubleTapFoldsAGroupAndDoesNotOpenItAgain() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        val group = composeRule.onNodeWithText("Synthetic Group A · 8")
        group.assert(hasStateDescription(CommonCopy.UNFOLDED)).performTouchInput { doubleClick() }
        group.assert(hasStateDescription(CommonCopy.FOLDED))
    }

    /** The second tap lands beside the menu, which is a window of its own. */
    @Test
    fun aDoubleTapOnAButtonLeavesItsMenuOpen() {
        show(HomeHarness())
        val button = composeRule.onNodeWithTag(TestTags.MAP_LAYERS)
        button.tapOnScreen()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertIsDisplayed()
        button.tapOnScreen()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertIsDisplayed()

        composeRule.letButtonsSettle()
        button.tapOnScreen()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertDoesNotExist()
    }

    /** In half a split screen there is room for the menu only over its button, where the second tap goes. */
    @Test
    fun aMenuTakesNoTapInItsFirstMoment() {
        show(HomeHarness())
        composeRule.onNodeWithTag(TestTags.MAP_LAYERS).performClick()
        val series = composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES)
        series.assertIsOn().performClick()
        series.assertIsOn()

        composeRule.letButtonsSettle()
        series.performClick().assertIsOff()
    }

    /** The next place comes to lie where the first one was, and nothing says which one a second tap took out. */
    @Test
    fun aDoubleTapOnACrossTakesOutThatPlaceOnly() {
        val places = List(4) { id(101, it) }
        val harness = HomeHarness(selected = places.toSet())
        show(harness)
        harness.open(DiscoveryPanel.Trip)
        val firstRow = hasAnyAncestor(hasTestTag(TestTags.pointRow(places[0])))
        val cross = composeRule.onNode(hasContentDescription(CommonCopy.REMOVE) and firstRow).getUnclippedBoundsInRoot()
        // The rows close up, the list around them stays where it is.
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST)
        val corner = list.getUnclippedBoundsInRoot()
        val spot = DpOffset((cross.left + cross.right) / 2 - corner.left, (cross.top + cross.bottom) / 2 - corner.top)
        val tapThere = { list.performTouchInput { click(Offset(spot.x.toPx(), spot.y.toPx())) } }

        tapThere()
        composeRule.runOnIdle { assertEquals(places.drop(1).toSet(), harness.selectedIds) }
        tapThere()
        composeRule.runOnIdle {
            assertEquals("the second tap was for the same place", places.drop(1).toSet(), harness.selectedIds)
            assertEquals("and opened none", DiscoveryPanel.Trip, harness.state.panel.current)
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        tapThere()
        composeRule.runOnIdle { assertEquals(places.drop(2).toSet(), harness.selectedIds) }
    }

    @Test
    fun theListOfAnotherSpotStartsAtItsTop() {
        val (first, second) = listOf(101L, 102L).map { work -> List(POINTS_PER_SUBJECT) { id(work, it) } }
        val harness = HomeHarness()
        // Beside the map, where the next spot can be tapped while the list of this one is scrolled.
        show(harness, width = 900, height = 420)
        harness.openSpot(first)
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.pointRow(first.last())))
        composeRule.onNodeWithTag(TestTags.pointRow(first.last())).assertIsDisplayed()
        harness.openSpot(second)
        composeRule.onNodeWithTag(TestTags.pointRow(second.first())).assertIsDisplayed()
    }

    @Test
    fun theWorksOfAnotherAreaAreShownFromTheFirstOne() {
        val harness = HomeHarness()
        // The map shows most places of the one work and a single place of the other.
        fun move(most: Long, other: Long) = composeRule.runOnIdle {
            val inView = List(POINTS_PER_SUBJECT) { id(most, it) } + id(other, 0)
            harness.state = harness.state.copy(viewportSnapshot = DiscoveryViewportSnapshot(DiscoveryViewportToken(), inView.toSet()))
        }
        show(harness)
        move(most = 102, other = 101)
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST).getUnclippedBoundsInRoot()
        val left = { work: Long -> composeRule.onNodeWithTag(TestTags.workChip(work)).getUnclippedBoundsInRoot().left }
        composeRule.onNodeWithTag(TestTags.workChip(101)).performScrollTo()
        assertTrue("the row is moved: ${left(102)}", left(102) < list.left)

        move(most = 101, other = 102)
        assertEquals(list.left.value, left(101).value, 1f)
    }

    @Test
    fun aWorkWithoutPlacesIsNotSaidToListThem() {
        val work = Anime(7, "Synthetic work")
        val place = PilgrimagePoint("a", "Synthetic place", GeoPoint(0.0, 0.0))
        val harness = HomeHarness()
        val answer = { points: List<PilgrimagePoint> ->
            composeRule.runOnIdle {
                harness.remoteWorks = mapOf(work.subjectId to RemoteWork(work, data = PilgrimageData(work, points, points.size)))
            }
        }
        show(harness)
        answer(emptyList())
        harness.open(DiscoveryPanel.RemoteWork(work.subjectId))
        composeRule.onNodeWithText(WorkCopy.NO_POINTS).assertIsDisplayed()
        composeRule.onNodeWithText(WorkCopy.LIST_ONLY).assertDoesNotExist()

        answer(listOf(place))
        composeRule.onNodeWithText(place.name).assertIsDisplayed()
        composeRule.onNodeWithText(WorkCopy.LIST_ONLY).assertIsDisplayed()
    }

    @Test
    fun theTripSaysWhichSceneEachPlaceIs() {
        val (first, last) = listOf(id(101, 0), id(101, POINTS_PER_SUBJECT - 1))
        val harness = HomeHarness(selected = setOf(first, last))
        show(harness)
        harness.open(DiscoveryPanel.Trip)
        composeRule.onNodeWithTag(TestTags.pointRow(first)).assert(hasText(CommonCopy.episode(1)))
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.pointRow(last)))
        composeRule.onNodeWithTag(TestTags.pointRow(last)).assert(hasText(CommonCopy.episode(2)))
    }

    @Test
    fun withoutThePlacesACardSaysThatInsteadOfThatThereAreNone() {
        val failed = DiscoveryUiState(data = DiscoveryState(initialized = true, error = DiscoveryError.NETWORK))
        val harness = HomeHarness(failed)
        show(harness)
        listOf({ harness.open(DiscoveryPanel.Shown) }, { harness.openSpot(listOf(id(101, 0), id(101, 1))) }).forEach { open ->
            composeRule.runOnIdle { harness.refreshRequests = 0; open() }
            composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertIsDisplayed()
            composeRule.onNodeWithText(ScopeCopy.EMPTY).assertDoesNotExist()
            composeRule.letButtonsSettle()
            composeRule.onNodeWithText(CommonCopy.RETRY).assertIsDisplayed().performClick()
            composeRule.runOnIdle { assertEquals(1, harness.refreshRequests) }
        }
    }

    @Test
    fun theWorksOfTheAreaAreListedOnceTheMapStandsSomewhere() {
        val places = HomeFixture.points.map { DiscoveryMapPoint(it.id, it.subjectId, it.coordinate, it.name.orEmpty(), colorArgb = 0) }
        val harness = HomeHarness(fixture().copy(mapPoints = places, recentSubjectIds = emptyList()))
        show(harness)
        harness.open(DiscoveryPanel.Shown)
        composeRule.onNodeWithText(CommonCopy.LOADING).assertIsDisplayed()
        composeRule.onNodeWithText(ScopeCopy.EMPTY).assertDoesNotExist()

        composeRule.runOnIdle {
            harness.state = harness.state.copy(camera = DiscoveryCameraPosition(HomeFixture.points.first().coordinate, zoom = 8f))
        }
        composeRule.onNodeWithText(CommonCopy.LOADING).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.shownRow(101)).assertIsDisplayed()

        composeRule.runOnIdle {
            val farAway = DiscoveryCameraPosition(GeoPoint(60.0, 60.0), zoom = 8f)
            harness.state = harness.state.copy(camera = farAway, panel = harness.state.panel.back())
        }
        composeRule.onNodeWithText(ScopeCopy.TITLE).assertDoesNotExist()
        harness.open(DiscoveryPanel.Shown)
        composeRule.onNodeWithText(ScopeCopy.EMPTY).assertIsDisplayed()
    }

    /** There the card stays open while the map is moved, as it tells the user to do. */
    @Test
    fun besideTheMapTheWorksOfTheAreaFollowTheMap() {
        val places = HomeFixture.points.map { DiscoveryMapPoint(it.id, it.subjectId, it.coordinate, it.name.orEmpty(), colorArgb = 0) }
        val farAway = DiscoveryCameraPosition(GeoPoint(60.0, 60.0), zoom = 8f)
        val harness = HomeHarness(fixture().copy(mapPoints = places, recentSubjectIds = emptyList(), camera = farAway))
        show(harness, width = 900, height = 420)
        harness.open(DiscoveryPanel.Shown)
        composeRule.onNodeWithText(ScopeCopy.EMPTY).assertIsDisplayed()

        composeRule.runOnIdle { harness.state = harness.state.copy(camera = overTheFirstWork) }

        composeRule.onNodeWithText(ScopeCopy.EMPTY).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.shownRow(101)).assertIsDisplayed()
    }

    /** The button that goes to where the user is leaves a half-open card as it is. */
    @Test
    fun theWorksOfTheAreaFollowTheMapToWhereTheUserIs() {
        val places = HomeFixture.points.map { DiscoveryMapPoint(it.id, it.subjectId, it.coordinate, it.name.orEmpty(), colorArgb = 0) }
        val farAway = DiscoveryCameraPosition(GeoPoint(60.0, 60.0), zoom = 8f)
        val harness = HomeHarness(fixture().copy(mapPoints = places, recentSubjectIds = emptyList(), camera = farAway))
        show(harness)
        harness.open(DiscoveryPanel.Shown)
        composeRule.onNodeWithText(ScopeCopy.EMPTY).assertIsDisplayed()

        val there = DiscoveryCameraCommand.Restore(1, overTheFirstWork)
        composeRule.runOnIdle { harness.state = harness.state.copy(cameraCommand = there) }
        composeRule.onNodeWithText(ScopeCopy.EMPTY).assertIsDisplayed()
        composeRule.runOnIdle { harness.state = harness.state.copy(camera = overTheFirstWork, cameraCommand = null) }

        composeRule.onNodeWithText(ScopeCopy.EMPTY).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.shownRow(101)).assertIsDisplayed()
    }

    private val overTheFirstWork = DiscoveryCameraPosition(HomeFixture.points.first().coordinate, zoom = 8f)

    @Test
    fun aHalfOpenCardShowsItsButtonsAndSomeOfItsListInALowWindowToo() {
        val harness = HomeHarness()
        insets = windowInsets(navigationBar = NAVIGATION_BAR)
        show(harness, height = LOW_WINDOW)
        harness.open(DiscoveryPanel.Subject(101))
        val home = composeRule.onNodeWithTag(TestTags.HOME).getUnclippedBoundsInRoot()
        val card = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST).assertIsDisplayed().getUnclippedBoundsInRoot()
        val add = composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$list above the bar of $home", list.bottom <= home.bottom - NAVIGATION_BAR.dp + 1.dp)
        assertTrue("$add at the top of $list", add.top - list.top < 1.dp && list.bottom - add.bottom >= Size.rowMin / 2)
        assertTrue("some map above $card in $home", card.top - home.top >= SheetStages.LEAST_TOP_GAP_DP.dp - 1.dp)
        composeRule.runOnIdle { assertEquals(PanelDetent.HALF, harness.state.panel.presentation.detent) }
    }

    @Test
    fun onlyInALowWindowTheButtonsLeaveWithTheList() {
        val harness = HomeHarness()
        show(harness, height = LOW_WINDOW)
        harness.open(DiscoveryPanel.Subject(101))
        val last = TestTags.pointRow(id(101, POINTS_PER_SUBJECT - 1))
        val add = composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(last))
        composeRule.onNodeWithTag(last).assertIsDisplayed()
        add.assertDoesNotExist()

        // The window gets its room back, and the buttons are at hand again wherever the list is.
        windowHeight = WINDOW
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(last))
        composeRule.onNodeWithTag(last).assertIsDisplayed()
        add.assertIsDisplayed()
    }

    @Test
    fun aTapOnTheHandleMovesACardThatAlreadyTakesAllTheRoom() {
        val harness = HomeHarness()
        insets = windowInsets(navigationBar = NAVIGATION_BAR)
        show(harness, height = LOW_WINDOW)
        harness.open(DiscoveryPanel.Subject(101))
        listOf(PanelDetent.COLLAPSED, PanelDetent.HALF).forEach { detent ->
            composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
            composeRule.runOnIdle { assertEquals(detent, harness.state.panel.presentation.detent) }
        }
    }

    @Test
    fun whatFloatsOnALowMapIsWholeOrNotThere() {
        val initial = fixture().copy(pinnedSubjectIds = listOf(101)).rescoped()
        val harness = HomeHarness(initial, selected = setOf(id(101, 0)))
        insets = windowInsets(navigationBar = NAVIGATION_BAR)
        show(harness, height = LOW_WINDOW)
        val floating = listOf(TestTags.MAP_LOCATE, TestTags.MAP_LAYERS, TestTags.TRIP_PILL)
        assertFloatFreely(floating)
        // There is room for one row, and the trip comes before what is shown.
        composeRule.onNodeWithTag(TestTags.SCOPE_PILL).assertDoesNotExist()

        // The half-open card of a work takes all the room, and a closed one gives it back.
        harness.open(DiscoveryPanel.Subject(101))
        floating.forEach { composeRule.onNodeWithTag(it).assertDoesNotExist() }
        composeRule.runOnIdle { harness.state = harness.state.withCard(PanelDetent.COLLAPSED) }
        assertFloatFreely(floating)
    }

    /** Each of them is whole and lies between the top of the window and the card, on none of the others. */
    private fun assertFloatFreely(tags: List<String>) {
        val home = composeRule.onNodeWithTag(TestTags.HOME).getUnclippedBoundsInRoot()
        val card = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        val floating = tags.map { composeRule.onNodeWithTag(it).assertIsDisplayed().getUnclippedBoundsInRoot() }
        floating.forEachIndexed { index, one ->
            assertTrue("$one is whole", one.width >= Size.pill - 1.dp && one.height >= Size.pill - 1.dp)
            assertTrue("$one in $home above $card", one.top >= home.top && one.bottom <= card.top)
            floating.drop(index + 1).forEach { other ->
                assertTrue("$one beside $other", one.right <= other.left || other.right <= one.left)
            }
        }
    }

    private fun keyboardComesUp() {
        assumeTrue("Before Android 11 the window can not be told of a keyboard", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        insets = windowInsets(keyboard = KEYBOARD)
    }

    /** The phone's own keyboard stays away: the tests say themselves when there is one. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun show(harness: HomeHarness, width: Int = 360, height: Int = WINDOW) {
        windowHeight = height
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                    CompositionLocalProvider(LocalDensity provides Density(1f), LocalSoftwareKeyboardController provides keyboard) {
                        AnitabiTheme(appearance = AppAppearance.LIGHT) {
                            Box(Modifier.requiredSize(width.dp, windowHeight.dp)) { harness.Content(dark = false) }
                        }
                    }
                }
            }
        }
    }

    private fun DiscoveryUiState.withCard(detent: PanelDetent) =
        copy(panel = panel.remember(panel.current.key, panel.presentation.copy(detent = detent)))

    private companion object {
        /** As high as the status bar around a camera hole. */
        const val STATUS_BAR = 40
        const val KEYBOARD = 300

        /** The bar with three buttons. */
        const val NAVIGATION_BAR = 48

        const val WINDOW = 720

        /** As low as the smaller part of a split screen. */
        const val LOW_WINDOW = 280

        /** A column of the capsule that is past its round corner and before its first letter. */
        const val BESIDE_THE_WORDS = 14

        val IS_READ_OUT = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

        fun windowInsets(statusBar: Int = 0, navigationBar: Int = 0, keyboard: Int = 0): WindowInsetsCompat = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBar, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigationBar))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
            .build()
    }
}
