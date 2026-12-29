package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.SearchCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryCity
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyEntry
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyKey
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyResult
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoverySearchResults
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.search.BangumiSearch
import cn.anitabi.navigator.ui.search.BangumiStatus
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The search page inside the home screen, with invented names and a map that is only a colour. */
class SearchLayerUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theCrossEmptiesTheFieldAndLeavesItReadyToType() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        field().assertIsFocused()
        composeRule.onNodeWithContentDescription(SearchCopy.CLEAR).assertDoesNotExist()

        field().performTextInput(WORK)
        composeRule.runOnIdle { assertTrue("Typing leaves the keyboard open", home.keyboardOpen) }
        // Its own key takes the keyboard away, so the results have the whole page.
        field().performImeAction()
        composeRule.runOnIdle { assertFalse(home.keyboardOpen) }

        composeRule.onNodeWithContentDescription(SearchCopy.CLEAR).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(HomeCopy.SEARCH_HINT, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(SearchCopy.CLEAR).assertDoesNotExist()
        field().assertIsFocused()
        composeRule.runOnIdle {
            assertEquals("", home.typed.last())
            assertTrue("The next text can be typed at once", home.keyboardOpen)
        }
    }

    @Test
    fun comingBackFromAResultKeepsTheTextButANewOpeningStartsEmpty() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        field().performTextInput(WORK)
        composeRule.onNodeWithTag(TestTags.SHEET_LIST).assertIsDisplayed()
        home.showResults()
        composeRule.onNodeWithText(PLACE).performClick()
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertDoesNotExist()

        home.back()
        field().assertTextContains(WORK)
        field().assertIsNotFocused()

        composeRule.onNodeWithText(CommonCopy.CANCEL).performClick()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed().performClick()
        field().assertIsFocused()
        composeRule.onNodeWithText(HomeCopy.SEARCH_HINT, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun aCityLeadsToTheMapAndBackLeadsToTheSearchAgain() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        type("Synthetic")
        home.showResults(cities = listOf(DiscoveryCity(TOWN, piers.map { it.id }.toSet(), workCount = 1)), places = piers)
        composeRule.onNodeWithText(CommonCopy.works(1), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(TOWN).performClick()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertDoesNotExist()

        Espresso.pressBack()
        field().assertTextContains("Synthetic")
        field().assertIsNotFocused()
        composeRule.onNodeWithText(TOWN).assertIsDisplayed()

        Espresso.pressBack()
        composeRule.onNodeWithTag(TestTags.HOME_SEARCH).assertIsDisplayed()
        composeRule.runOnIdle { assertFalse(home.discovery.panel.canGoBack) }
    }

    @Test
    fun theFieldKeepsWhatIsTypedWhateverComesBackLate() {
        // The state behind the field never hears of the text here, as on a phone that lags behind.
        val home = SearchHome(answers = false)
        show(home)
        home.openSearch()
        field().performTextInput("Synthetic")
        field().performTextInput(" Work")
        field().assertTextContains("Synthetic Work")
        composeRule.runOnIdle { assertEquals("Synthetic Work", home.typed.last()) }
    }

    @Test
    fun aRebuiltScreenAndARestartedAppKeepTheText() {
        var home = SearchHome()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { Screen(home) }
        home.openSearch()
        field().performTextInput(WORK)

        restoration.emulateSavedInstanceStateRestore()
        field().assertTextContains(WORK)

        // After a restart the state behind the field knows neither the text nor which opening it was.
        home = SearchHome().apply { open(DiscoveryPanel.Search) }
        restoration.emulateSavedInstanceStateRestore()
        field().assertTextContains(WORK)
        composeRule.runOnIdle { assertEquals(WORK, home.selection.query) }
    }

    @Test
    fun nothingFoundIsSaidOnlyOfTheTextInTheField() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        type("Synth")
        composeRule.onNodeWithText(SearchCopy.empty("Synth")).assertDoesNotExist()
        home.showResults(works = emptyList(), places = emptyList())
        composeRule.onNodeWithText(SearchCopy.empty("Synth")).assertIsDisplayed()
        composeRule.onNode(isReadOut(SearchCopy.empty("Synth"))).assertExists()

        type("etic")
        composeRule.onNodeWithText(SearchCopy.empty("Synth")).assertDoesNotExist()
        composeRule.onNodeWithText(SearchCopy.empty("Synthetic")).assertDoesNotExist()
        composeRule.onNodeWithText(SearchCopy.searchBangumi("Synthetic")).assertIsDisplayed()

        home.showResults()
        composeRule.onNode(isReadOut(SearchCopy.found(works = 1, cities = 0, points = 1))).assertExists()
    }

    @Test
    fun oneVenueExpandsIntoIndividualShotsAndBackKeepsTheSelectedFrameInView() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        type(PIER)
        home.showResults(works = emptyList(), places = piers)
        composeRule.onNodeWithText("1 个地点 · 12 个镜头").assertIsDisplayed()
        composeRule.onNode(isReadOut("找到 1 个地点，12 个镜头")).assertExists()
        composeRule.onNodeWithText(shot(1)).assertDoesNotExist()
        composeRule.onNodeWithText("12 个镜头 · 展开查看").performClick()
        composeRule.onNodeWithText(shot(1)).assertIsDisplayed()
        list().performScrollToNode(hasText(shot(piers.size)))
        composeRule.onNodeWithText(shot(piers.size)).performClick()
        home.back()
        composeRule.onNodeWithText(shot(piers.size)).assertIsDisplayed()
    }

    @Test
    fun placesWithOneNameAreToldApartAndAllOfThemStayShown() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        type(PIER)
        home.showResults(works = emptyList(), places = distinctPiers)
        composeRule.onNodeWithText(shot(1)).assertIsDisplayed()

        list().performScrollToNode(hasText(SearchCopy.allPoints(piers.size)))
        composeRule.onNodeWithText(SearchCopy.allPoints(piers.size)).performClick()
        list().performScrollToNode(hasText(shot(piers.size)))
        composeRule.onNodeWithText(SearchCopy.allPoints(piers.size)).assertDoesNotExist()
        composeRule.onNodeWithText(shot(piers.size)).performClick()
        composeRule.onNodeWithTag(TestTags.SEARCH_FIELD).assertDoesNotExist()

        home.back()
        composeRule.onNodeWithText(shot(piers.size)).assertIsDisplayed()
    }

    @Test
    fun theOtherListsOfPlacesTellThemApartAsWell() {
        val home = SearchHome()
        val here = GeoPoint(0.0, 0.0)
        val two = piers.take(2).map { it.id }
        home.discovery = home.discovery.copy(
            location = here,
            nearby = true,
            nearbyResult = DiscoveryNearbyResult(DiscoveryNearbyKey(0, here, emptySet()), two.map { DiscoveryNearbyEntry(it, 120.0) }),
            overlapIds = two,
        )
        show(home)
        listOf(1, 2).forEach { episode ->
            val row = hasText("${CommonCopy.straightDistance(120.0)} · ${shot(episode)}")
            list().performScrollToNode(row)
            composeRule.onNode(row).assertIsDisplayed()
        }
        // On the map the two share one dot, and a tap on it lists them.
        home.open(DiscoveryPanel.Overlap)
        listOf(1, 2).forEach { composeRule.onNodeWithText(shot(it)).assertIsDisplayed() }
    }

    @Test
    fun theResultsOfAnotherTextStartAtTheirTop() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        type("Synthetic")
        home.showResults(places = distinctPiers)
        list().performScrollToNode(hasTestTag(TestTags.BANGUMI_SEARCH))
        // One letter more: the list stays where it is until there is something new to read.
        type(" P")
        composeRule.onNodeWithText(SearchCopy.searchBangumi("Synthetic P")).assertIsDisplayed()
        home.showResults(works = emptyList(), places = distinctPiers)
        composeRule.onNodeWithText(SearchCopy.points(piers.size)).assertIsDisplayed()
        composeRule.onNodeWithText(shot(1)).assertIsDisplayed()
    }

    @Test
    fun movingTheListPutsTheKeyboardAway() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        type(PIER)
        home.showResults(places = piers)
        composeRule.runOnIdle { assertTrue(home.keyboardOpen) }
        list().performTouchInput { swipeUp() }
        composeRule.runOnIdle { assertFalse(home.keyboardOpen) }
    }

    @Test
    fun bangumiIsAskedWithOneTapAndItsAnswerComesIntoView() {
        val home = SearchHome()
        show(home)
        home.openSearch()
        type(PIER)
        home.showResults(places = piers)
        list().performScrollToNode(hasTestTag(TestTags.BANGUMI_SEARCH))
        composeRule.onNodeWithTag(TestTags.BANGUMI_SEARCH).performClick()
        composeRule.runOnIdle {
            assertEquals(1, home.bangumiRequests)
            assertFalse(home.keyboardOpen)
        }
        composeRule.onNodeWithText(SearchCopy.BANGUMI_RESULTS).assertIsDisplayed()

        home.bangumiSays(BangumiStatus.FAILED)
        composeRule.onNodeWithText(SearchCopy.BANGUMI_FAILED).assertIsDisplayed()
        composeRule.onNode(isReadOut(SearchCopy.BANGUMI_FAILED)).assertExists()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(2, home.bangumiRequests) }

        val works = (1L..20L).map { Anime(1000 + it, "Synthetic Anime $it") }
        home.bangumiSays(BangumiStatus.ANSWERED, works)
        composeRule.onNodeWithText(SearchCopy.bangumiWorks(works.size)).assertIsDisplayed()
        composeRule.onNodeWithText(works[2].name).assertIsDisplayed()
        composeRule.onNode(isReadOut(SearchCopy.bangumiFound(works.size))).assertExists()
    }

    private fun field() = composeRule.onNodeWithTag(TestTags.SEARCH_FIELD)

    /** The state behind the field hears of the text only a moment later. */
    private fun type(text: String) {
        field().performTextInput(text)
        composeRule.waitForIdle()
    }

    private fun list() = composeRule.onNodeWithTag(TestTags.SHEET_LIST)

    /** What TalkBack reads out by itself as soon as it changes. */
    private fun isReadOut(text: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and hasContentDescription(text)

    private fun shot(episode: Int) = "${CommonCopy.episode(episode)} · $WORK"

    private fun show(home: SearchHome) = composeRule.setContent { Screen(home) }

    /**
     * The phone's own keyboard stays away. The card makes room for it, and next to a screen this
     * small it is so tall that nothing would be left of the list.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Screen(home: SearchHome) = InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
        CompositionLocalProvider(LocalDensity provides Density(1f, 1f), LocalSoftwareKeyboardController provides home.keyboard) {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                Box(Modifier.requiredSize(360.dp, 720.dp)) { home.Content() }
            }
        }
    }

    /** The state behind the screen, as the two view models hold it. */
    private class SearchHome(private val answers: Boolean = true) {
        var discovery by mutableStateOf(
            DiscoveryUiState(
                data = DiscoveryState(snapshot, initialized = true),
                pointsById = (snapshot.points + piers).associateBy { it.id },
            ),
        )
        var selection by mutableStateOf(SearchUiState())
        var results by mutableStateOf(DiscoverySearchResults())
        val typed = mutableListOf<String>()
        var bangumiRequests = 0
        var keyboardOpen = false
        val keyboard = object : SoftwareKeyboardController {
            override fun show() { keyboardOpen = true }
            override fun hide() { keyboardOpen = false }
        }
        private var openings = 0

        fun openSearch() {
            selection = selection.copy(query = "", bangumi = null, searchOpening = "opening-${++openings}")
            results = DiscoverySearchResults()
            open(DiscoveryPanel.Search)
        }

        fun showResults(
            works: List<DiscoverySubject> = snapshot.subjects,
            places: List<DiscoveryPoint> = snapshot.points,
            cities: List<DiscoveryCity> = emptyList(),
        ) {
            results = DiscoverySearchResults(works, places, cities, complete = true, query = selection.query)
        }

        fun bangumiSays(status: BangumiStatus, works: List<Anime> = emptyList()) {
            selection = selection.copy(bangumi = BangumiSearch(selection.query, status, works))
        }

        fun back() { discovery = discovery.copy(panel = discovery.panel.back()) }

        fun open(panel: DiscoveryPanel) { discovery = discovery.copy(panel = discovery.panel.open(panel)) }

        @Composable
        fun Content() = MapHomeScreen(
            ui = HomeUi(discovery = discovery, search = results, selection = selection),
            actions = HomeActions(
                onPanelPresentation = { key, presentation ->
                    discovery = discovery.copy(panel = discovery.panel.remember(key, presentation))
                },
                onBack = ::back,
                onOpenSearch = ::openSearch,
                onQuery = { text ->
                    typed += text
                    if (answers) selection = selection.copy(query = text)
                },
                onSearchBangumi = {
                    bangumiRequests++
                    bangumiSays(BangumiStatus.ASKING)
                },
                onPoint = { id, _ -> open(DiscoveryPanel.Point(id)) },
                onCity = { discovery = discovery.copy(panel = discovery.panel.openHomeOnTop()) },
            ),
            mapContent = { modifier -> Box(modifier.background(Color.LightGray)) },
        )
    }

    private companion object {
        const val WORK = "Synthetic Work"
        const val PLACE = "Synthetic Place"
        const val PIER = "Synthetic Pier"
        const val TOWN = "Synthetic Town"

        /** One place with many shots: every row has the same name and work. */
        val piers = (1..12).map {
            DiscoveryPoint(101, "pier-$it", GeoPoint(0.0, 0.0), name = PIER, episode = "$it", detailsVersion = "fixture")
        }
        val distinctPiers = piers.mapIndexed { i, p -> p.copy(coordinate = GeoPoint(0.0, i * .001)) }
        val snapshot = DiscoverySnapshot(
            "fixture", 1, 2,
            subjects = listOf(DiscoverySubject(Anime(101, WORK), city = "Test City", pointIds = listOf("101::a"))),
            points = listOf(DiscoveryPoint(101, "a", GeoPoint(0.0, 0.0), name = PLACE, detailsVersion = "fixture")),
            loadedPages = setOf(0), endVersionVerified = true,
        )
    }
}
