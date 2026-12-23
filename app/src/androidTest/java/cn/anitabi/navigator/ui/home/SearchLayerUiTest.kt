package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoverySearchResults
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.theme.AnitabiTheme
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

    private fun field() = composeRule.onNodeWithTag(TestTags.SEARCH_FIELD)

    private fun show(home: SearchHome) = composeRule.setContent { Screen(home) }

    @Composable
    private fun Screen(home: SearchHome) {
        CompositionLocalProvider(LocalDensity provides Density(1f, 1f), LocalSoftwareKeyboardController provides home.keyboard) {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                Box(Modifier.requiredSize(360.dp, 720.dp)) { home.Content() }
            }
        }
    }

    /** The state behind the screen, as the two view models hold it. */
    private class SearchHome(private val answers: Boolean = true) {
        var discovery by mutableStateOf(
            DiscoveryUiState(data = DiscoveryState(snapshot, initialized = true), pointsById = snapshot.points.associateBy { it.id }),
        )
        var selection by mutableStateOf(SearchUiState())
        var results by mutableStateOf(DiscoverySearchResults())
        val typed = mutableListOf<String>()
        var keyboardOpen = false
        val keyboard = object : SoftwareKeyboardController {
            override fun show() { keyboardOpen = true }
            override fun hide() { keyboardOpen = false }
        }
        private var openings = 0

        fun openSearch() {
            selection = selection.copy(query = "", searchOpening = "opening-${++openings}")
            results = DiscoverySearchResults()
            open(DiscoveryPanel.Search)
        }

        fun showResults() {
            results = DiscoverySearchResults(snapshot.subjects, snapshot.points, complete = true, query = selection.query)
        }

        fun back() { discovery = discovery.copy(panel = discovery.panel.back()) }

        fun open(panel: DiscoveryPanel) { discovery = discovery.copy(panel = discovery.panel.open(panel)) }

        @Composable
        fun Content() = MapHomeScreen(
            ui = HomeUi(discovery = discovery, search = results, selection = selection),
            actions = HomeActions(
                onPanelPresentation = { key, presentation -> discovery = discovery.copy(panel = discovery.panel.remember(key, presentation)) },
                onBack = ::back,
                onOpenSearch = ::openSearch,
                onQuery = { text ->
                    typed += text
                    if (answers) selection = selection.copy(query = text)
                },
                onPoint = { id, _ -> open(DiscoveryPanel.Point(id)) },
            ),
            mapContent = { modifier -> Box(modifier.background(Color.LightGray)) },
        )
    }

    private companion object {
        const val WORK = "Synthetic Work"
        const val PLACE = "Synthetic Place"
        val snapshot = DiscoverySnapshot(
            "fixture", 1, 2,
            subjects = listOf(DiscoverySubject(Anime(101, WORK), city = "Test City", pointIds = listOf("101::a"))),
            points = listOf(DiscoveryPoint(101, "a", GeoPoint(0.0, 0.0), name = PLACE, detailsVersion = "fixture")),
            loadedPages = setOf(0), endVersionVerified = true,
        )
    }
}
