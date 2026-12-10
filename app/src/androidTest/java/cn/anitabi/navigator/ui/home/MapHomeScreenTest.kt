package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportSnapshot
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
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

    @Test fun areaChipOpensTheWorkAndAddAllAsksOnce() {
        val harness = Harness()
        show(harness)
        composeRule.onNodeWithTag(TestTags.workChip(101)).assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Synthetic Subject 101").assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.WORK_ADD_ALL).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.addAllRequests) }
    }

    @Test fun planNeedsTwoSpotsOnOneMap() {
        val harness = Harness(selected = listOf("point-0"))
        show(harness)
        composeRule.onNodeWithTag(TestTags.TRIP_PILL).assertIsDisplayed()
        composeRule.onNodeWithText(TripCopy.pill(1)).performClick()
        composeRule.onNodeWithText(TripCopy.MIN_TWO).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsNotEnabled()

        harness.select("point-0", "point-13")
        composeRule.onNodeWithText(TripCopy.MIXED_REGIONS).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsNotEnabled()

        harness.select("point-0", "point-1")
        composeRule.onNodeWithTag(TestTags.TRIP_PLAN).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, harness.planRequests) }
    }

    @Test fun amapAsksForConsentBeforeAnyMapIsBuilt() {
        val harness = Harness(initial = fixture().copy(provider = MapProvider.AMAP), privacyReady = false)
        show(harness)
        composeRule.onNodeWithTag(TestTags.AMAP_CONSENT).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(0, harness.totalFakeMaps) }
        composeRule.onNodeWithTag(TestTags.AMAP_CONSENT).performClick()
        composeRule.onNodeWithTag(TestTags.DISCOVERY_MAP).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, harness.totalFakeMaps) }
    }

    @Test fun mapFailureOffersRetryInsteadOfAList() {
        val harness = Harness(initial = fixture().copy(listMode = true, mapFailed = true))
        show(harness)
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
    }

    private fun show(harness: Harness, width: Dp = 360.dp, height: Dp = 720.dp) {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                AnitabiTheme(appearance = AppAppearance.LIGHT) {
                    Box(Modifier.requiredSize(width, height)) { harness.Content() }
                }
            }
        }
    }

    private class Harness(
        initial: DiscoveryUiState = fixture(),
        selected: List<String> = emptyList(),
        privacyReady: Boolean = true,
    ) {
        var state by mutableStateOf(initial)
        var selection by mutableStateOf(selectionOf(selected))
        var privacyReady by mutableStateOf(privacyReady)
        var addAllRequests = 0
        var planRequests = 0
        var retryRequests = 0
        var totalFakeMaps = 0

        fun select(vararg rawIds: String) { selection = selectionOf(rawIds.toList()) }

        private fun open(panel: DiscoveryPanel) { state = state.copy(panel = state.panel.open(panel)) }

        @Composable
        fun Content() {
            MapHomeScreen(
                ui = HomeUi(
                    discovery = state,
                    selection = selection,
                    privacyReady = privacyReady,
                    // Synthetic split: low longitudes on one map, high ones on the other.
                    classify = { if (it.longitude < 12) TerritoryRegion.JAPAN else TerritoryRegion.MAINLAND_CHINA },
                ),
                actions = HomeActions(
                    onDetent = { detent ->
                        state = state.copy(panel = state.panel.remember(state.panel.current.key, state.panel.presentation.copy(detent = detent)))
                    },
                    onPanelPresentation = { key, presentation -> state = state.copy(panel = state.panel.remember(key, presentation)) },
                    onBack = { state = state.copy(panel = state.panel.back()) },
                    onOpenSearch = { open(DiscoveryPanel.Search) },
                    onSubject = { open(DiscoveryPanel.Subject(it)) },
                    onPoint = { id, _ -> open(DiscoveryPanel.Point(id)) },
                    onOpenTrip = { open(DiscoveryPanel.Trip) },
                    onOpenTrips = { open(DiscoveryPanel.Trips) },
                    onAddAll = { addAllRequests++; 3 },
                    onPlan = { planRequests++ },
                    onAmapConsent = { privacyReady = true },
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
        // No downloaded names, coordinates, images, or provider responses are used.
        val points = listOf(101L, 102L).flatMap { subject ->
            (0 until 16).map { index ->
                DiscoveryPoint(
                    subject, "point-$index", GeoPoint(0.0, index.toDouble()),
                    name = "Synthetic Point $subject-$index", detailsVersion = "fixture",
                    groupName = if (index < 8) "Synthetic Group A" else "Synthetic Group B",
                    episode = if (index < 8) "1" else "2",
                )
            }
        }
        val subjects = listOf(101L, 102L).map { id ->
            DiscoverySubject(Anime(id, "Synthetic Subject $id"), city = "Test City", pointIds = points.filter { it.subjectId == id }.map { it.id })
        }

        fun fixture(): DiscoveryUiState {
            val snapshot = DiscoverySnapshot("fixture", 1, 2, subjects, points, loadedPages = setOf(0), endVersionVerified = true)
            return DiscoveryUiState(
                data = DiscoveryState(snapshot = snapshot, initialized = true),
                pointsById = points.associateBy { it.id },
                viewportSnapshot = DiscoveryViewportSnapshot(DiscoveryViewportToken(), points.map { it.id }.toSet()),
                providerChoices = setOf(MapProvider.GOOGLE, MapProvider.AMAP),
            )
        }

        fun selectionOf(rawIds: List<String>): SearchUiState {
            if (rawIds.isEmpty()) return SearchUiState()
            val subject = subjects.first()
            val data = PilgrimageData(
                subject.anime,
                points.filter { it.subjectId == subject.id }.map { it.toPilgrimagePoint().copy(id = it.rawId) },
                subject.pointIds.size,
            )
            return SearchUiState(
                selectedAnimeData = mapOf(subject.id to data),
                selectedPointIds = rawIds.map { "${subject.id}::$it" }.toSet(),
            )
        }
    }
}
