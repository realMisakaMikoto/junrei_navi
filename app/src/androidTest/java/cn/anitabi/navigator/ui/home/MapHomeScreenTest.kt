package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.PilgrimageData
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
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyEntry
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyKey
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyResult
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoverySeries
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportSnapshot
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.rescoped
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.SheetStages
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Synthetic Compose checks for the v0.3 home; the map slot never builds a provider SDK map. */
class MapHomeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test fun searchOpensFromTheCardAndCancelGoesBack() {
        val harness = Harness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Search, harness.state.panel.current) }
        composeRule.onNodeWithText(CommonCopy.CANCEL).performClick()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
    }

    @Test fun keyboardSearchStaysLocalAndBangumiNeedsATap() {
        val harness = Harness()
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
        val harness = Harness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.workChip(101)).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(SUBJECT_101).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.addAllRequests) }
    }

    @Test fun aWorkThatIsAllInTheTripIsTakenOutAgainByTheSameButton() {
        val all = points.filter { it.subjectId == 101L }.map { it.id }.toSet()
        val harness = Harness(selected = all + id(102, 0))
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assert(hasText(WorkCopy.REMOVE_ALL)).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals("the other work stays", setOf(id(102, 0)), harness.selectedIds) }
        composeRule.onNodeWithText(WorkCopy.removedAll(all.size)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assert(hasText(WorkCopy.ADD_ALL)).assertIsEnabled()
    }

    @Test fun planNeedsSpotsOnOneMap() {
        val harness = Harness(selected = setOf(id(101, 0)))
        show(harness)
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed()
        composeRule.onNodeWithText(TripCopy.pill(1)).performClick()
        composeRule.onNodeWithText(TripCopy.ONE_PLACE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsEnabled()

        harness.selectedIds = setOf(id(101, 0), id(101, 13))
        composeRule.onNodeWithText(TripCopy.MIXED_REGIONS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsNotEnabled()

        harness.selectedIds = setOf(id(101, 0), id(101, 1))
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.planRequests) }
    }

    @Test fun theOneMapIsBuiltOnceWithoutAConsentStep() {
        val harness = Harness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, harness.totalFakeMaps) }
    }

    @Test fun mapFailureOffersRetryInsteadOfAList() {
        val harness = Harness(initial = fixture().copy(listMode = true, mapFailed = true))
        show(harness)
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.MAP_RETRY).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.retryRequests) }
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertIsDisplayed()
    }

    @Test fun wideWindowShowsTheCardAsASidePanel() {
        val harness = Harness()
        show(harness, width = 900.dp, height = 600.dp)
        val bounds = composeRule.onNodeWithTag(TestTags.SHEET).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(Size.sideSheetWidth.value, (bounds.right - bounds.left).value, 1f)
        composeRule.onNodeWithTag(TestTags.MAP_LOCATE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
    }

    @Test fun shortLandscapeKeepsSearchTripAndMapControlsReachable() {
        val harness = Harness(selected = setOf(id(101, 0), id(101, 1)))
        show(harness, width = 640.dp, height = 360.dp)
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.MAP_LOCATE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.MAP_LAYERS).assertIsDisplayed()
    }

    @Test fun aBarAtTheEndOfALandscapeWindowCoversNoControl() {
        val harness = Harness(selected = setOf(id(101, 0)))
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
        val harness = Harness(selected = setOf(id(101, 0)))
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
        val harness = Harness()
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
        val harness = Harness(selected = setOf(id(101, 0), id(101, 1)))
        show(harness, fontScale = 1.3f, dark = true)
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsDisplayed().assertIsEnabled()
    }

    @Test fun messageShowsWhileTheCardIsSmallAndThenGoesAway() {
        val message = "Synthetic draft could not be saved"
        val base = fixture()
        val small = base.copy(
            message = message,
            panel = base.panel.remember(base.panel.current.key, base.panel.presentation.copy(detent = PanelDetent.COLLAPSED)),
        )
        val harness = Harness(initial = small)
        composeRule.mainClock.autoAdvance = false
        show(harness)
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithText(message).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).assertDoesNotExist()
        composeRule.mainClock.advanceTimeBy(3_000)
        composeRule.onNodeWithText(message).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, harness.messagesShown) }
    }

    @Test fun handleStepsTheCardAndBackClosesLayersInOrder() {
        val harness = Harness()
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
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
    }

    @Test fun aSwipeUpInTheListOpensTheCardBeforeTheListScrolls() {
        val harness = Harness()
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
        val harness = Harness()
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
        val harness = Harness()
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
        val harness = Harness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasText(HomeCopy.NEARBY_OFF))
        composeRule.onNodeWithText(HomeCopy.NEARBY_ON).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.locateRequests) }
    }

    @Test fun nearbyKeepsItsPlaceInTheListFromTheQuestionToThePlaces() {
        // The message about the network stays above, so the list is scrolled and not at its top.
        val harness = Harness(fixture().let { it.copy(viewportSnapshot = null, data = it.data.copy(error = DiscoveryError.NETWORK)) })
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
        val harness = Harness(initial = fixture().copy(data = DiscoveryState(initialized = true)))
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
    }

    @Test fun aRestoredCardWaitsForItsWorkBeforeItSaysThatItFailed() {
        val loaded = fixture()
        val harness = Harness(initial = loaded.copy(data = DiscoveryState(), pointsById = emptyMap()))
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
        val harness = Harness()
        show(harness)
        harness.open(DiscoveryPanel.Point(MISSING_DETAILS))
        composeRule.onNodeWithText(WorkCopy.COULD_NOT_LOAD).assertIsDisplayed()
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
        val harness = Harness(imagesEnabled = false)
        show(harness)
        harness.open(DiscoveryPanel.Subject(102))
        val last = id(102, POINTS_PER_SUBJECT - 1)
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.pointRow(last)))
        composeRule.onNodeWithTag(TestTags.pointRow(last)).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Point(last), harness.state.panel.current) }
    }

    @Test fun groupsFoldAndEpisodeModeKeepsTheTrip() {
        val harness = Harness(selected = setOf(id(101, 0)))
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).assertExists()
        composeRule.onNodeWithText("Synthetic Group A · 8").performClick()
        composeRule.onNodeWithTag(TestTags.pointRow(id(101, 0))).assertDoesNotExist()
        composeRule.onNodeWithText(WorkCopy.BY_EPISODE).performClick()
        composeRule.runOnIdle { assertTrue(harness.state.groupByEpisode) }
        composeRule.onNodeWithText(CommonCopy.episode(1) + " · 8").assertIsDisplayed()
        composeRule.onNodeWithText(TripCopy.pill(1)).assertIsDisplayed()
    }

    @Test fun aWorkKeptOnTheMapStaysInThePillUntilEverythingIsShown() {
        val harness = Harness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        composeRule.onNodeWithTag(TestTags.WORK_PIN).assert(hasText(ScopeCopy.PIN)).performClick()
        composeRule.onNodeWithTag(TestTags.WORK_PIN).assert(hasText(ScopeCopy.UNPIN))
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        composeRule.onNodeWithText(ScopeCopy.pill(1)).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(ScopeCopy.TITLE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SCOPE_PILL).assertDoesNotExist()

        // Choosing another work leaves every row where it was.
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).performScrollToNode(hasTestTag(TestTags.shownRow(102)))
        composeRule.onNode(hasParent(hasTestTag(TestTags.shownRow(102))) and hasContentDescription(ScopeCopy.PIN)).performClick()
        composeRule.runOnIdle { assertEquals(listOf(101L, 102L), harness.state.pinnedSubjectIds) }
        composeRule.onNodeWithText(HomeCopy.RECENT).assertExists()
        composeRule.onNodeWithTag(TestTags.SCOPE_CLEAR).performClick()
        composeRule.runOnIdle { assertTrue(harness.state.pinnedSubjectIds.isEmpty()) }
        composeRule.onNodeWithText(ScopeCopy.UNPINNED).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SCOPE_CLEAR).assertDoesNotExist()
    }

    @Test fun bothPillsStandAboveTheCardAtTheSameTime() {
        val harness = Harness(initial = fixture().copy(pinnedSubjectIds = listOf(101)).rescoped(), selected = setOf(id(101, 0)))
        show(harness)
        val scope = composeRule.onNodeWithTag(TestTags.SCOPE_PILL).assertIsDisplayed().getUnclippedBoundsInRoot()
        val trip = composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed().getUnclippedBoundsInRoot()
        val sheet = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot()
        assertTrue("$scope above $trip", scope.bottom <= trip.top)
        assertTrue("$trip above $sheet", trip.bottom <= sheet.top)
    }

    @Test fun theCardsHeightIsNotAddedTwiceWhileATripPillLeaves() {
        val harness = Harness(initial = fixture().copy(pinnedSubjectIds = listOf(101)).rescoped(), selected = setOf(id(101, 0)))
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
        val harness = Harness(initial = fixture().copy(pinnedSubjectIds = listOf(102)).rescoped())
        show(harness)
        harness.open(DiscoveryPanel.Subject(101))
        harness.open(DiscoveryPanel.Shown)
        // "Show everything" would be a lie here: the work under this layer still limits the map.
        composeRule.onNodeWithTag(TestTags.SCOPE_CLEAR).assert(hasText(ScopeCopy.UNPIN)).performClick()
        composeRule.runOnIdle { assertEquals(setOf(101L), harness.state.scope.shownIds) }
    }

    @Test fun theWorkCardListsItsSeriesAndPinsAllOfIt() {
        val harness = Harness()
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
        val harness = Harness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101), series = SeriesResult.Found(SeriesGroup(listOf(101), related = listOf(102))))
        composeRule.onNodeWithText(ScopeCopy.RELATED).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.relatedChip(102)).assertIsOff().performClick()
        composeRule.onNodeWithTag(TestTags.relatedChip(102)).assertIsOn().performClick()
        composeRule.onNodeWithTag(TestTags.relatedChip(102)).assertIsOff()
        composeRule.runOnIdle { assertEquals(DiscoveryPanel.Subject(101), harness.state.panel.current) }
    }

    @Test fun aSeriesThatCouldNotBeLookedUpOffersARetry() {
        val harness = Harness()
        show(harness)
        harness.open(DiscoveryPanel.Subject(101), series = SeriesResult.Failed)
        composeRule.onNodeWithText(ScopeCopy.SERIES_FAILED).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(1, harness.seriesRetries) }
    }

    @Test fun theLayersMenuSwitchesSeriesAndLeadsToTheChoiceOfWorks() {
        val harness = Harness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.MAP_LAYERS).performClick()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertIsOn().performClick()
        composeRule.onNodeWithTag(TestTags.LAYERS_AUTO_SERIES).assertIsOff()
        composeRule.onNodeWithTag(TestTags.LAYERS_CHOOSE).performClick()
        composeRule.onNodeWithText(ScopeCopy.TITLE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.LAYERS_CHOOSE).assertDoesNotExist()
    }

    private fun sheetHeight(): Dp = composeRule.onNodeWithTag(TestTags.SHEET).getUnclippedBoundsInRoot().let { it.bottom - it.top }

    /** [bars] are the system bars the window is told it has; without them it has those of the device. */
    private fun show(
        harness: Harness,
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

    private class Harness(
        initial: DiscoveryUiState = fixture(),
        selected: Set<String> = emptySet(),
        imagesEnabled: Boolean = true,
    ) {
        var state by mutableStateOf(initial)
        var selectedIds by mutableStateOf(selected)
        var query by mutableStateOf("")
        var imagesEnabled by mutableStateOf(imagesEnabled)
        var addAllRequests = 0
        var planRequests = 0
        var retryRequests = 0
        var refreshRequests = 0
        var locateRequests = 0
        var bangumiRequests = 0
        var messagesShown = 0
        var seriesRetries = 0
        var totalFakeMaps = 0
        val openedUris = mutableListOf<String>()
        var opensUris = true
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                require(opensUris) { "No app takes the address" }
                openedUris += uri
            }
        }

        fun open(panel: DiscoveryPanel, series: SeriesResult? = null) {
            val found = (panel as? DiscoveryPanel.Subject)?.takeIf { series != null }?.let { DiscoverySeries(it.subjectId, series) }
            state = state.copy(panel = state.panel.open(panel), series = found).rescoped()
        }
        private fun pin(ids: List<Long>) { state = state.copy(pinnedSubjectIds = ids).rescoped() }
        private fun toggle(id: String) { selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id }

        @Composable
        fun Content(dark: Boolean) {
            MapHomeScreen(
                ui = HomeUi(
                    discovery = state,
                    selection = selectionOf(selectedIds).copy(query = query),
                    imagesEnabled = imagesEnabled,
                    darkTheme = dark,
                    // Synthetic split: low longitudes in Japan, high ones in mainland China.
                    classify = { if (it.longitude < 12) TerritoryRegion.JAPAN else TerritoryRegion.MAINLAND_CHINA },
                ),
                actions = HomeActions(
                    onDetent = { detent ->
                        state = state.copy(panel = state.panel.remember(state.panel.current.key, state.panel.presentation.copy(detent = detent)))
                    },
                    onPanelPresentation = { key, reported ->
                        state = state.copy(panel = state.panel.remember(key, state.panel.withListPosition(key, reported)))
                    },
                    onBack = { state = state.copy(panel = state.panel.back()).rescoped() },
                    onSetPinned = { ids, pinned -> pin(if (pinned) (state.pinnedSubjectIds + ids).distinct() else state.pinnedSubjectIds - ids.toSet()) },
                    onClearPins = { pin(emptyList()) },
                    onOpenShown = { open(DiscoveryPanel.Shown) },
                    onAutoSeries = { state = state.copy(autoSeries = it) },
                    onRetrySeries = { seriesRetries++ },
                    onOpenSearch = { open(DiscoveryPanel.Search) },
                    onQuery = { query = it },
                    onSearchBangumi = { bangumiRequests++ },
                    onSubject = { open(DiscoveryPanel.Subject(it)) },
                    onPoint = { id, _ -> open(DiscoveryPanel.Point(id)) },
                    onTogglePoint = { toggle(it.id) },
                    onRemoveSelected = { toggle(it) },
                    onOpenTrip = { open(DiscoveryPanel.Trip) },
                    onOpenTrips = { open(DiscoveryPanel.Trips) },
                    onGroupByEpisode = { state = state.copy(groupByEpisode = it) },
                    onAddAll = { addAllRequests++; 3 },
                    onRemoveAll = { id -> chosenPointIds(id, selectedIds).also { selectedIds = selectedIds - it }.size },
                    onPlan = { planRequests++ },
                    onImagesEnabled = { imagesEnabled = it },
                    onLocate = { locateRequests++ },
                    onRefresh = { refreshRequests++ },
                    onMessageShown = { messagesShown++; state = state.copy(message = null) },
                    onRetryMap = { retryRequests++; state = state.copy(listMode = false, mapFailed = false) },
                ),
                mapContent = { modifier ->
                    DisposableEffect(Unit) {
                        totalFakeMaps++
                        onDispose { }
                    }
                    Box(modifier.background(Color.LightGray))
                },
            )
        }
    }

    private companion object {
        const val POINTS_PER_SUBJECT = 16

        /** As wide as the bar with three buttons, which stands at a side in landscape. */
        const val SIDE_BAR = 48
        const val SUBJECT_101 = "Synthetic Subject 101"
        const val SOURCE_URL = "https://example.com/synthetic-source"
        const val MISSING_DETAILS = "102::point-missing"

        fun id(subject: Long, index: Int) = "$subject::point-$index"

        // No downloaded names, coordinates, images, or provider responses are used.
        val points = listOf(101L, 102L).flatMap { subject ->
            (0 until POINTS_PER_SUBJECT).map { index ->
                DiscoveryPoint(
                    subject, "point-$index", GeoPoint(0.0, index.toDouble()),
                    name = "Synthetic Point $subject-$index", detailsVersion = "fixture",
                    groupName = if (index < 8) "Synthetic Group A" else "Synthetic Group B",
                    episode = if (index < 8) "1" else "2",
                    source = "Synthetic source", sourceUrl = SOURCE_URL,
                )
            }
        } + DiscoveryPoint(102L, "point-missing", GeoPoint(0.0, 3.5))
        val subjects = listOf(101L, 102L).map { id ->
            DiscoverySubject(Anime(id, "Synthetic Subject $id"), city = "Test City", pointIds = points.filter { it.subjectId == id }.map { it.id })
        }

        fun fixture(): DiscoveryUiState {
            val snapshot = DiscoverySnapshot("fixture", 1, 2, subjects, points, loadedPages = setOf(0), endVersionVerified = true)
            return DiscoveryUiState(
                data = DiscoveryState(snapshot = snapshot, initialized = true),
                pointsById = points.associateBy { it.id },
                viewportSnapshot = DiscoveryViewportSnapshot(DiscoveryViewportToken(), points.map { it.id }.toSet()),
                recentSubjectIds = listOf(102),
            )
        }

        /** The shared selection as SearchViewModel holds it: per-work data plus scoped point ids. */
        fun selectionOf(scopedIds: Set<String>): SearchUiState {
            if (scopedIds.isEmpty()) return SearchUiState()
            val bySubject = subjects.filter { subject -> scopedIds.any { it.startsWith("${subject.id}::") } }
            return SearchUiState(
                selectedAnimeData = bySubject.associate { subject ->
                    subject.id to PilgrimageData(
                        subject.anime,
                        points.filter { it.subjectId == subject.id }.map { it.toPilgrimagePoint().copy(id = it.rawId) },
                        subject.pointIds.size,
                    )
                },
                selectedPointIds = scopedIds,
            )
        }
    }
}
