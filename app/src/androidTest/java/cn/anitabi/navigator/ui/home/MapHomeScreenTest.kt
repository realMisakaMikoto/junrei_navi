package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.series.SeriesGroup
import cn.anitabi.navigator.data.series.SeriesResult
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.SheetCopy
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.toastMillis
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyEntry
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyKey
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyResult
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.rescoped
import cn.anitabi.navigator.ui.home.HomeFixture.MISSING_DETAILS
import cn.anitabi.navigator.ui.home.HomeFixture.POINTS_PER_SUBJECT
import cn.anitabi.navigator.ui.home.HomeFixture.SOURCE_URL
import cn.anitabi.navigator.ui.home.HomeFixture.SUBJECT_101
import cn.anitabi.navigator.ui.home.HomeFixture.fixture
import cn.anitabi.navigator.ui.home.HomeFixture.id
import cn.anitabi.navigator.ui.home.HomeFixture.points
import cn.anitabi.navigator.ui.home.layers.GroupHeading
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.SheetStages
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Synthetic Compose checks for the v0.3 home; the map slot never builds a provider SDK map. */
class MapHomeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test fun searchOpensFromTheCardAndCancelGoesBack() {
        val harness = HomeHarness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Search, harness.state.panel.current) }
        composeRule.onNodeWithText(CommonCopy.CANCEL).performClick()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
    }

    @Test fun keyboardSearchStaysLocalAndBangumiNeedsATap() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Search)
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).performTextInput("Synthetic")
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).performImeAction()
        composeRule.runOnIdle { assertEquals(0, harness.bangumiRequests) }
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.BANGUMI_SEARCH))
        composeRule.onNodeWithTag(TestTags.BANGUMI_SEARCH).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.bangumiRequests) }
    }

    @Test fun areaChipOpensTheWorkAndAddAllAsksOnce() {
        val harness = HomeHarness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.workChip(101)).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(SUBJECT_101).assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.addAllRequests) }
    }

    @Test fun aWorkThatIsAllInTheTripIsTakenOutAgainByTheSameButton() {
        val all = points.filter { it.subjectId == 101L }.map { it.id }.toSet()
        val harness = HomeHarness(selected = all + id(102, 0))
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assert(hasText(WorkCopy.REMOVE_ALL)).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals("the other work stays", setOf(id(102, 0)), harness.selectedIds) }
        composeRule.onNodeWithText(WorkCopy.removedAll(all.size)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assert(hasText(WorkCopy.addAll(all.size))).assertIsEnabled()
    }

    @Test fun planNeedsSpotsOnOneMap() {
        val harness = HomeHarness(selected = setOf(id(101, 0)))
        show(harness)
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed()
        composeRule.onNodeWithText(TripCopy.pill(1)).performClick()
        composeRule.onNodeWithText(TripCopy.ONE_PLACE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsEnabled()

        harness.selectedIds = setOf(id(101, 0), id(101, 13))
        composeRule.onNodeWithText(TripCopy.MIXED_REGIONS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsNotEnabled()

        harness.selectedIds = setOf(id(101, 0), id(101, 1))
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.planRequests) }
    }

    @Test fun theOneMapIsBuiltOnceWithoutAConsentStep() {
        val harness = HomeHarness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, harness.totalFakeMaps) }
    }

    @Test fun noLocationAndNoIndexShowsProgressThenOffersTheRightRetry() {
        var discovery by mutableStateOf(fixture().copy(data = DiscoveryState(), pointsById = emptyMap()))
        val actions = HomeActions(onRefresh = { discovery = fixture() })
        val controls = MapControlAreas()
        composeRule.setContent {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                HomeMap(HomeUi(discovery), actions, SheetInsets(72.dp, 72.dp, 0.dp, false), {}, {},
                    mapContent = { Box(it) }, controls = controls, freeMapTop = 72.dp)
            }
        }
        composeRule.onNodeWithText(HomeCopy.PLACES_LOADING).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).assertDoesNotExist()
        composeRule.runOnIdle { discovery = discovery.copy(data = DiscoveryState(initialized = true)) }
        composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertIsDisplayed()
        composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertDoesNotExist()
    }

    @Test fun mapFailureOffersRetryInsteadOfAList() {
        val harness = HomeHarness(initial = fixture().copy(listMode = true, mapFailed = true))
        show(harness)
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.MAP_RETRY).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.retryRequests) }
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertIsDisplayed()
    }

    @Test fun whatOnlyMovesTheMapIsNotOfferedWhileThereIsNoMap() {
        val harness = HomeHarness(initial = fixture().copy(listMode = true, mapFailed = true))
        show(harness)
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST)
        list.performScrollToNode(hasTestTag(TestTags.HOME_TRIPS))
        composeRule.onNodeWithText(HomeCopy.CITIES).assertDoesNotExist()
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.WORK_ALL_POINTS).assertDoesNotExist()

        composeRule.onNodeWithTag(TestTags.MAP_RETRY).performClick()
        composeRule.onNodeWithTag(TestTags.WORK_ALL_POINTS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        list.performScrollToNode(hasText(HomeCopy.CITIES))
        composeRule.onNodeWithText(HomeCopy.CITIES).assertIsDisplayed()
    }

    @Test fun wideWindowShowsTheCardAsASidePanel() {
        val harness = HomeHarness()
        show(harness, width = 900.dp, height = 600.dp)
        val bounds = composeRule.onNodeWithTag(TestTags.SHEET).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(Size.sideSheetWidth.value, (bounds.right - bounds.left).value, 1f)
        composeRule.onNodeWithTag(TestTags.MAP_LOCATE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
    }

    @Test fun shortLandscapeKeepsSearchTripAndMapControlsReachable() {
        val harness = HomeHarness(selected = setOf(id(101, 0), id(101, 1)))
        show(harness, width = 640.dp, height = 360.dp)
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.MAP_LOCATE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.MAP_LAYERS).assertIsDisplayed()
    }

    @Test fun aBarAtTheEndOfALandscapeWindowCoversNoControl() {
        val harness = HomeHarness(selected = setOf(id(101, 0)))
        show(harness, width = 640.dp, height = 360.dp, bars = Insets.of(0, 0, SIDE_BAR, 0))
        val home = composeRule.onNodeWithTag(TestTags.HOME).getUnclippedBoundsInRoot()
        val sheet = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        assertEquals("the panel is not on that side", Size.sideSheetWidth.value, (sheet.right - sheet.left).value, 1f)
        listOf(TestTags.MAP_LOCATE, TestTags.MAP_LAYERS, TestTags.TRIP_PILL).forEach { tag ->
            val control = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$tag $control in $home", control.right <= home.right - SIDE_BAR.dp)
        }
    }

    @Test fun aBarAtTheStartOfALandscapeWindowCoversNothingOfThePanel() {
        val harness = HomeHarness(selected = setOf(id(101, 0)))
        show(harness, width = 640.dp, height = 360.dp, bars = Insets.of(SIDE_BAR, 0, 0, 0))
        val home = composeRule.onNodeWithTag(TestTags.HOME).getUnclippedBoundsInRoot()
        val sheet = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        assertEquals(Size.sideSheetWidth.value + SIDE_BAR, (sheet.right - sheet.left).value, 1f)
        val search = composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$search in $home", search.left >= home.left + SIDE_BAR.dp)
        val pill = composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$pill beside $sheet", pill.left >= sheet.right)
    }

    @Test fun locateControlSaysWhileItIsLocatingAndStaysTappable() {
        val harness = HomeHarness()
        show(harness)
        val locate = composeRule.onNodeWithTag(TestTags.MAP_LOCATE)
        locate.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        composeRule.runOnIdle { harness.state = harness.state.copy(locating = true) }
        locate.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, HomeCopy.LOCATING))
            .assertIsEnabled().performClick()
        composeRule.runOnIdle { harness.state = harness.state.copy(locating = false) }
        locate.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        composeRule.runOnIdle { assertEquals(1, harness.locateRequests) }
    }

    @Test fun largeFontAndDarkThemeKeepTheMainActionsReachable() {
        val harness = HomeHarness(selected = setOf(id(101, 0), id(101, 1)))
        show(harness, fontScale = 1.3f, dark = true)
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsDisplayed().assertIsEnabled()
    }

    @Test fun largeTextInALowWindowCutsNothingOfTheWorkCard() {
        val harness = HomeHarness()
        show(harness, width = 320.dp, height = 520.dp, fontScale = 2f, bars = Insets.NONE)
        harness.open(DiscoveryPanel.Subject(101))
        listOf(SUBJECT_101, WorkCopy.ALL_POINTS, ScopeCopy.PIN, WorkCopy.addAll(points.count { it.subjectId == 101L })).forEach(::assertNotCut)

        val card = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST).getUnclippedBoundsInRoot()
        val pin = composeRule.onNodeWithTag(TestTags.WORK_PIN).getUnclippedBoundsInRoot()
        val add = composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).getUnclippedBoundsInRoot()
        assertTrue("$pin above $add", pin.bottom < add.top)
        assertTrue("$add in $card", add.bottom <= card.bottom)
        assertTrue("a row of the list is left: $list", list.bottom - list.top >= Size.rowMin - 1.dp)
        composeRule.runOnIdle { assertEquals(PanelDetent.HALF, harness.state.panel.presentation.detent) }
    }

    @Test fun largeTextKeepsNamesWholeWhereSomethingStandsBesideThem() {
        val trip = "Synthetic trip to several places"
        val harness = HomeHarness(ongoing = OngoingTrip("trip", trip, 1, 3))
        show(harness, fontScale = 2f, bars = Insets.NONE)
        assertNotCut(trip)
        composeRule.onNodeWithText(HomeCopy.BACK_TO_NAV).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.resumeRequests) }

        harness.open(DiscoveryPanel.Point(id(101, 0)))
        assertNotCut(SUBJECT_101)
        assertNotCut("EP01")
    }

    @Test fun aGroupNameTakesASecondLineAndKeepsItsCount() {
        val name = "Synthetic group with a name that is longer than its row · 128"
        composeRule.setContent {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                Box(Modifier.requiredSize(240.dp, 480.dp)) { GroupHeading(name, onClick = {}) }
            }
        }
        assertNotCut(name)
    }

    @Test fun messageShowsWhileTheCardIsSmallAndThenGoesAway() {
        val message = "Synthetic draft could not be saved"
        val base = fixture()
        val small = base.copy(
            message = message,
            panel = base.panel.remember(base.panel.current.key, base.panel.presentation.copy(detent = PanelDetent.COLLAPSED)),
        )
        val harness = HomeHarness(initial = small)
        composeRule.mainClock.autoAdvance = false
        show(harness)
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithText(message).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).assertDoesNotExist()
        composeRule.mainClock.advanceTimeBy(toastMillis(message) - 500)
        composeRule.onNodeWithText(message).assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(1_500)
        composeRule.onNodeWithText(message).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, harness.messagesShown) }
    }

    @Test fun handleStepsTheCardAndBackClosesLayersInOrder() {
        val harness = HomeHarness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.runOnIdle { assertEquals(PanelDetent.EXPANDED, harness.state.panel.presentation.detent) }
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.runOnIdle { assertEquals(PanelDetent.HALF, harness.state.panel.presentation.detent) }

        composeRule.onNodeWithTag(TestTags.workChip(101)).performClick()
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.pointRow(id(101, 0))))
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).performClick()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Point(id(101, 0)), harness.state.panel.current) }
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Subject(101), harness.state.panel.current) }
        // The cross of the card below lies in the same place, and the second of two quick taps does not press it.
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Subject(101), harness.state.panel.current) }
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
    }

    @Test fun theHandleSaysWhatItIsAndHowFarTheCardIsOpen() {
        val harness = HomeHarness()
        show(harness)
        val handle = composeRule.onNodeWithTag(TestTags.SHEET_HANDLE)
        handle.assertContentDescriptionEquals(SheetCopy.CARD)
            .assert(hasStateDescription(SheetCopy.HALF_OPEN) and hasClickLabel(CommonCopy.EXPAND))
        handle.performClick()
        handle.assert(hasStateDescription(CommonCopy.UNFOLDED) and hasClickLabel(CommonCopy.COLLAPSE))
        val panel = harness.state.panel
        harness.state = harness.state.copy(panel = panel.remember(panel.presentation.copy(detent = PanelDetent.COLLAPSED)))
        handle.assert(hasStateDescription(CommonCopy.FOLDED) and hasClickLabel(CommonCopy.EXPAND))
    }

    @Test fun aSwipeUpInTheListOpensTheCardBeforeTheListScrolls() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.waitForIdle()
        val half = sheetHeight()
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST)
        list.performTouchInput {
            down(center)
            moveBy(Offset(0f, -viewConfiguration.touchSlop - 100f))
        }
        composeRule.runOnIdle { assertEquals("the list waits for the card", 0, harness.state.panel.presentation.firstVisibleItem) }
        assertEquals("the card follows the finger", half.value + 100f, sheetHeight().value, 2f)

        list.performTouchInput {
            moveBy(Offset(0f, -500f))
            up()
        }
        composeRule.runOnIdle {
            assertEquals(PanelDetent.EXPANDED, harness.state.panel.presentation.detent)
            assertTrue("what was left of the swipe scrolls the list", harness.state.panel.presentation.firstVisibleItem > 0)
        }
        assertEquals(720f - SheetStages.EXPANDED_TOP_GAP_DP, sheetHeight().value, 1f)
    }

    @Test fun pullingDownAListAtItsTopLowersTheCard() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST)
        val slowPull: TouchInjectionScope.() -> Unit = { swipeDown(startY = top + 10f, endY = top + 280f, durationMillis = 800) }

        // Away from its top the list takes the whole pull.
        list.performScrollToNode(hasTestTag(TestTags.pointRow(id(101, POINTS_PER_SUBJECT - 1))))
        list.performTouchInput(slowPull)
        composeRule.runOnIdle { assertEquals(PanelDetent.EXPANDED, harness.state.panel.presentation.detent) }

        list.performScrollToIndex(0)
        list.performTouchInput(slowPull)
        composeRule.runOnIdle { assertEquals(PanelDetent.HALF, harness.state.panel.presentation.detent) }
    }

    @Test fun scrollingToARowWithoutAFingerLeavesTheCardAlone() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.waitForIdle()
        val half = sheetHeight()
        val last = hasTestTag(TestTags.pointRow(id(101, POINTS_PER_SUBJECT - 1)))
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(last)
        composeRule.onNode(last).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(PanelDetent.HALF, harness.state.panel.presentation.detent) }
        assertEquals(half.value, sheetHeight().value, 1f)
    }

    @Test fun aSlightDragOnTheWayToANewLayerStillTellsTheMapWhereTheCardRests() {
        var layer by mutableStateOf("first")
        var detent by mutableStateOf(PanelDetent.HALF)
        var seen: SheetInsets? = null
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                AnitabiTheme(appearance = AppAppearance.LIGHT) {
                    Box(Modifier.requiredSize(360.dp, 720.dp)) {
                        SheetScaffold(
                            detent = detent,
                            onDetentChange = { detent = it },
                            mediumRatio = if (layer == "first") 0.4f else 0.6f,
                            wide = false,
                            background = { seen = it },
                            header = { Text(layer) },
                            body = {},
                            layerKey = layer,
                        )
                    }
                }
            }
        }
        composeRule.runOnIdle { assertEquals("first", seen?.settledKey) }
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { layer = "second" }
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performTouchInput {
            down(center)
            moveBy(Offset(0f, -viewConfiguration.touchSlop - 4f))
            up()
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.runOnIdle {
            assertEquals("second", seen?.settledKey)
            assertEquals(0.6f * 720f, requireNotNull(seen).settledBottom.value, 1f)
        }
    }

    @Test fun nearbyAsksForLocationFirst() {
        val harness = HomeHarness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasText(HomeCopy.NEARBY_OFF))
        composeRule.onNodeWithText(HomeCopy.NEARBY_ON).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.locateRequests) }
    }

    @Test fun nearbyKeepsItsPlaceInTheListFromTheQuestionToThePlaces() {
        // The message about the network stays above, so the list is scrolled and not at its top.
        val harness = HomeHarness(fixture().let { it.copy(viewportSnapshot = null, data = it.data.copy(error = DiscoveryError.NETWORK)) })
        show(harness)
        val title = composeRule.onNodeWithText(HomeCopy.NEARBY)
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToKey("nearby-title")
        val top = title.assertIsDisplayed().getUnclippedBoundsInRoot().top.value
        composeRule.onNodeWithText(HomeCopy.NEARBY_ON).performClick()

        val asked = harness.state.copy(locating = true)
        val here = GeoPoint(0.0, 0.0)
        val located = asked.copy(locating = false, location = here)
        val measured = DiscoveryNearbyKey(0, here, emptySet())
        val none = located.copy(nearby = true, nearbyResult = DiscoveryNearbyResult(measured, emptyList()))
        val found = none.copy(nearbyResult = DiscoveryNearbyResult(measured, listOf(DiscoveryNearbyEntry(id(101, 0), 120.0))))
        listOf(
            asked to HomeCopy.NEARBY_LOOKING,
            located to HomeCopy.NEARBY_LOOKING,
            none to HomeCopy.NEARBY_NONE,
            found to "Synthetic Point 101-0",
        ).forEach { (state, text) ->
            composeRule.runOnIdle { harness.state = state }
            composeRule.onNodeWithText(text).assertIsDisplayed()
            composeRule.onNodeWithText(HomeCopy.NEARBY_ON).assertDoesNotExist()
            assertEquals(text, top, title.assertIsDisplayed().getUnclippedBoundsInRoot().top.value, 1f)
        }
    }

    @Test fun theWayToTheSystemSettingsStaysOpenAndSaysWhenItLeadsNowhere() {
        var opened = 0
        var dismissed = 0
        composeRule.setContent {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                LocateHelpDialog(
                    LocateHelp.PERMISSION,
                    isSolved = { false },
                    onSolved = {},
                    onOpenSettings = { opened++ > 0 },
                    onDismiss = { dismissed++ },
                )
            }
        }
        composeRule.onNodeWithText(HomeCopy.LOCATION_REFUSED_HELP).assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).performClick()
        composeRule.onNodeWithText(SettingsCopy.OPEN_FAILED).assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).performClick()
        composeRule.onNodeWithText(HomeCopy.LOCATION_REFUSED_HELP).assertIsDisplayed()
        composeRule.onNodeWithText(PermissionCopy.NOT_NOW).performClick()
        composeRule.runOnIdle {
            assertEquals(2, opened)
            assertEquals(1, dismissed)
        }
    }

    @Test fun failedAndPartialDataSayWhatIsMissing() {
        val harness = HomeHarness(initial = fixture().copy(data = DiscoveryState(initialized = true)))
        show(harness)
        composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.refreshRequests) }

        harness.state = fixture().let { it.copy(data = it.data.copy(refreshing = true)) }
        composeRule.onNodeWithText(HomeCopy.PARTIAL).assertIsDisplayed()
        // Partial data still shows the spots it has.
        composeRule.onNodeWithTag(TestTags.workChip(101)).assertIsDisplayed()

        harness.state = fixture().let { it.copy(data = it.data.copy(error = DiscoveryError.NETWORK)) }
        composeRule.onNodeWithText(HomeCopy.OFFLINE).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(2, harness.refreshRequests) }

        // An answer that could not be used is no matter of the network.
        harness.state = fixture().let { it.copy(data = it.data.copy(error = DiscoveryError.INVALID_DATA)) }
        composeRule.onNodeWithText(HomeCopy.OFFLINE).assertDoesNotExist()
        composeRule.onNodeWithText(HomeCopy.STALE).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(3, harness.refreshRequests) }
    }

    @Test fun aRestoredCardWaitsForItsWorkBeforeItSaysThatItFailed() {
        val loaded = fixture()
        val harness = HomeHarness(initial = loaded.copy(data = DiscoveryState(), pointsById = emptyMap()))
        show(harness)
        // After a restart the card is open again before the places have been read.
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithText(CommonCopy.LOADING).assertIsDisplayed()
        composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertDoesNotExist()

        composeRule.runOnIdle { harness.state = harness.state.copy(data = DiscoveryState(initialized = true)) }
        composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()

        composeRule.runOnIdle {
            assertEquals(1, harness.refreshRequests)
            harness.state = harness.state.copy(data = loaded.data, pointsById = loaded.pointsById)
        }
        composeRule.onNodeWithText(SUBJECT_101).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsEnabled()
    }

    @Test fun spotWithoutDetailsCanStillBeAddedAndLinksOpenOnlyOnTap() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Point(MISSING_DETAILS))
        composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertIsDisplayed()
        // Nobody knows yet whether there is a picture.
        composeRule.onNodeWithText(PointCopy.NO_IMAGE).assertDoesNotExist()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.DISCOVERY_POINT_SELECT).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertTrue(MISSING_DETAILS in harness.selectedIds) }
        composeRule.onNodeWithText(PointCopy.ADDED).assertIsDisplayed()

        harness.open(DiscoveryPanel.Point(id(101, 0)))
        composeRule.runOnIdle { assertTrue(harness.openedUris.isEmpty()) }
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasText(PointCopy.OPEN_LINK))
        composeRule.onNodeWithText(PointCopy.OPEN_LINK).performClick()
        composeRule.runOnIdle { assertEquals(listOf(SOURCE_URL), harness.openedUris) }
        composeRule.onNodeWithText(PointCopy.LINK_FAILED).assertDoesNotExist()

        harness.opensUris = false
        composeRule.onNodeWithText(PointCopy.OPEN_LINK).performClick()
        composeRule.onNodeWithText(PointCopy.LINK_FAILED).assertIsDisplayed()
    }

    @Test fun imagesOffKeepsEverySpotAndItsRow() {
        val harness = HomeHarness(imagesEnabled = false)
        show(harness)
        harness.open(DiscoveryPanel.Subject(102))
        val last = id(102, POINTS_PER_SUBJECT - 1)
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.pointRow(last)))
        composeRule.onNodeWithTag(TestTags.pointRow(last)).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Point(last), harness.state.panel.current) }
    }

    @Test fun groupsFoldAndEpisodeModeKeepsTheTrip() {
        val harness = HomeHarness(selected = setOf(id(101, 0)))
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        // A tall system bar can leave only the heading composed in the medium card.
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST)
        list.performScrollToNode(hasTestTag(TestTags.pointRow(id(101, 0))))
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).assertIsDisplayed()
        list.performScrollToNode(hasText("Synthetic Group A · 8"))
        val group = composeRule.onNodeWithText("Synthetic Group A · 8")
        group.assert(isHeading() and hasStateDescription(CommonCopy.UNFOLDED) and hasClickLabel(CommonCopy.COLLAPSE)).performClick()
        group.assert(hasStateDescription(CommonCopy.FOLDED) and hasClickLabel(CommonCopy.EXPAND))
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).assertDoesNotExist()
        list.performScrollToNode(hasText(WorkCopy.BY_EPISODE))
        composeRule.onNodeWithText(WorkCopy.BY_EPISODE).performClick()
        composeRule.runOnIdle { assertTrue(harness.state.groupByEpisode) }
        list.performScrollToNode(hasText(CommonCopy.episode(1) + " · 8"))
        composeRule.onNodeWithText(CommonCopy.episode(1) + " · 8").assertIsDisplayed()
        composeRule.onNodeWithText(TripCopy.pill(1)).assertIsDisplayed()
    }

    @Test fun theGroupInViewIsNamedAtTheTopOfALongListAndFoldsThere() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        val list = composeRule.onNodeWithTag(TestTags.SHEET_LIST)
        list.performScrollToNode(hasTestTag(TestTags.pointRow(id(101, 7))))
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).assertDoesNotExist()
        val group = composeRule.onNodeWithText("Synthetic Group A · 8")
        val assertAtTop = {
            val top = group.assertIsDisplayed().getUnclippedBoundsInRoot().top - list.getUnclippedBoundsInRoot().top
            assertEquals(Space.s.value, top.value, 1f)
        }
        assertAtTop()

        // Folded, it stays where it is and the next group follows it.
        group.performClick()
        assertAtTop()
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 7))).assertDoesNotExist()
        composeRule.onNodeWithText("Synthetic Group B · 8").assertIsDisplayed()
        composeRule.letButtonsSettle()
        group.performClick()
        assertAtTop()
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).assertIsDisplayed()
    }

    @Test fun aCardThatCoversThePillSaysItselfHowManyPlacesAreInTheTrip() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        val handle = composeRule.onNodeWithTag(TestTags.SHEET_HANDLE)
        val row = composeRule.onNodeWithTag(TestTags.TRIP_ROW)
        handle.performClick()
        row.assertDoesNotExist()
        composeRule.onNode(hasParent(hasTestTag(TestTags.pointRow(id(101, 0)))) and hasContentDescription(PointCopy.ADD)).performClick()
        row.assertIsDisplayed().assert(hasText(TripCopy.TITLE) and hasText(CommonCopy.frames(1)))
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertDoesNotExist()

        handle.performClick()
        row.assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed()
        handle.performClick()
        // The button of the card this row opens lies where the row was.
        row.performTouchInput { doubleClick() }
        composeRule.runOnIdle {
            assertEquals(DiscoveryPanel.Trip, harness.state.panel.current)
            assertEquals(0, harness.planRequests)
        }
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.planRequests) }
    }

    @Test fun aLowCardLeavesItsRoomToTheList() {
        val harness = HomeHarness(selected = setOf(id(101, 0)))
        show(harness, height = 440.dp, bars = Insets.NONE)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_ROW).assertDoesNotExist()
    }

    @Test fun aWorkKeptOnTheMapStaysInThePillUntilEverythingIsShown() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.WORK_PIN).assert(hasText(ScopeCopy.PIN)).performClick()
        composeRule.onNodeWithTag(TestTags.WORK_PIN).assert(hasText(ScopeCopy.UNPIN))
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        composeRule.onNodeWithText(ScopeCopy.pill(1)).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(ScopeCopy.TITLE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SCOPE_PILL).assertDoesNotExist()

        // Choosing another work leaves every row where it was.
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.shownRow(102)))
        composeRule.letButtonsSettle()
        composeRule.onNode(hasParent(hasTestTag(TestTags.shownRow(102))) and hasContentDescription(ScopeCopy.PIN)).performClick()
        composeRule.runOnIdle { assertEquals(listOf(101L, 102L), harness.state.pinnedSubjectIds) }
        composeRule.onNodeWithText(HomeCopy.RECENT).assertExists()
        composeRule.onNodeWithTag(TestTags.SCOPE_CLEAR).performClick()
        composeRule.runOnIdle { assertTrue(harness.state.pinnedSubjectIds.isEmpty()) }
        composeRule.onNodeWithText(ScopeCopy.UNPINNED).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SCOPE_CLEAR).assertDoesNotExist()
    }

    @Test fun bothPillsStandAboveTheCardAtTheSameTime() {
        val harness = HomeHarness(initial = fixture().copy(pinnedSubjectIds = listOf(101)).rescoped(), selected = setOf(id(101, 0)))
        show(harness)
        val scope = composeRule.onNodeWithTag(TestTags.SCOPE_PILL).assertIsDisplayed().getUnclippedBoundsInRoot()
        val trip = composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed().getUnclippedBoundsInRoot()
        val sheet = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        assertTrue("$scope above $trip", scope.bottom <= trip.top)
        assertTrue("$trip above $sheet", trip.bottom <= sheet.top)
    }

    @Test fun theCardsHeightIsNotAddedTwiceWhileATripPillLeaves() {
        val harness = HomeHarness(initial = fixture().copy(pinnedSubjectIds = listOf(101)).rescoped(), selected = setOf(id(101, 0)))
        show(harness)
        val before = composeRule.onNodeWithTag(TestTags.SCOPE_PILL).getUnclippedBoundsInRoot().top
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { harness.selectedIds = emptySet() }
        repeat(3) {
            composeRule.mainClock.advanceTimeByFrame()
            val now = composeRule.onNodeWithTag(TestTags.SCOPE_PILL).getUnclippedBoundsInRoot().top
            assertTrue("$now never above $before", now >= before - 1.dp)
        }
        composeRule.mainClock.autoAdvance = true
    }

    @Test fun anOpenWorkStaysAfterThePinsAreLetGo() {
        val harness = HomeHarness(initial = fixture().copy(pinnedSubjectIds = listOf(102)).rescoped())
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        harness.open(DiscoveryPanel.Shown)
        // "Show everything" would be a lie here: the work under this layer still limits the map.
        composeRule.onNodeWithTag(TestTags.SCOPE_CLEAR).assert(hasText(ScopeCopy.UNPIN)).performClick()
        composeRule.runOnIdle { assertEquals(setOf(101L), harness.state.scope.shownIds) }
    }

    @Test fun theWorkCardListsItsSeriesAndPinsAllOfIt() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101), series = SeriesResult.Found(SeriesGroup(listOf(101, 102))))
        composeRule.onNodeWithText(ScopeCopy.series(1)).assertIsDisplayed()
        composeRule.onNodeWithText(ScopeCopy.RELATED).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.seriesChip(101)).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.SERIES_PIN_ALL).performClick()
        composeRule.runOnIdle { assertEquals(listOf(101L, 102L), harness.state.pinnedSubjectIds) }
        composeRule.onNodeWithTag(TestTags.seriesChip(102)).performClick()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Subject(102), harness.state.panel.current) }
    }

    @Test fun aRelatedWorkIsPinnedByItsChip() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101), series = SeriesResult.Found(SeriesGroup(listOf(101), related = listOf(102))))
        composeRule.onNodeWithText(ScopeCopy.RELATED).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.relatedChip(102)).assertIsOff().performClick()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.relatedChip(102)).assertIsOn().performClick()
        composeRule.onNodeWithTag(TestTags.relatedChip(102)).assertIsOff()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Subject(101), harness.state.panel.current) }
    }

    @Test fun aSeriesThatCouldNotBeLookedUpOffersARetry() {
        val harness = HomeHarness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101), series = SeriesResult.Failed)
        composeRule.onNodeWithText(ScopeCopy.SERIES_FAILED).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.seriesRetries) }
    }

    @Test fun theLayersMenuSwitchesSeriesAndLeadsToTheChoiceOfWorks() {
        val harness = HomeHarness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.MAP_LAYERS).performClick()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertIsOn().performClick()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertIsOff()
        composeRule.onNodeWithTag(TestTags.LAYERS_CHOOSE).performClick()
        composeRule.onNodeWithText(ScopeCopy.TITLE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.LAYERS_CHOOSE).assertDoesNotExist()

        // The card it leads to is open now.
        composeRule.onNodeWithTag(TestTags.MAP_LAYERS).performClick()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.LAYERS_CHOOSE).assertDoesNotExist()
    }

    /** The words are on screen from the first to the last. */
    private fun assertNotCut(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse("$text is cut at its end", layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized))
    }

    private fun hasClickLabel(label: String) = SemanticsMatcher("a tap is announced as $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    private fun sheetHeight(): Dp = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot().let { it.bottom - it.top }

    /** [bars] are the system bars the window is told it has; without them it has those of the device. */
    private fun show(
        harness: HomeHarness,
        width: Dp = 360.dp,
        height: Dp = 720.dp,
        fontScale: Float = 1f,
        dark: Boolean = false,
        bars: Insets? = null,
    ) {
        val content = @Composable {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale), LocalUriHandler provides harness.uriHandler) {
                AnitabiTheme(appearance = if (dark) AppAppearance.DARK else AppAppearance.LIGHT) {
                    Box(Modifier.requiredSize(width, height)) { harness.Content(dark) }
                }
            }
        }
        val insets = bars?.let { WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.navigationBars(), it).build() }
        composeRule.setContent {
            if (insets == null) content()
            else DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets), content)
        }
    }

    private companion object {
        /** As wide as the bar with three buttons, which stands at a side in landscape. */
        const val SIDE_BAR = 48
    }
}
