package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.SheetCopy
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The planner's settings card with synthetic places; nothing is requested. */
class PlannerSettingsUiTest {
    @get:Rule val composeRule = createComposeRule()

    /** Setting the stay, the time and the preferences one after another needs no scrolling back each time. */
    @Test
    fun comingBackFromAnOptionShowsTheRowThatWasTapped() {
        val places = List(3) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) }
        composeRule.setContent {
            AnitabiTheme {
                // Low enough that the last row is below the fold.
                Box(Modifier.height(480.dp)) {
                    PlannerScreen(
                        state = PlannerUiState(
                            anime = Anime(7, "Synthetic work"),
                            selectedPoints = places,
                            mode = TravelMode.TRANSIT,
                            transitDate = LocalDate.of(2026, 12, 24),
                            transitTime = LocalTime.NOON,
                        ),
                        actions = PlannerActions(),
                    )
                }
            }
        }

        composeRule.onNodeWithText(PlannerCopy.PREFS).performScrollTo().assertIsDisplayed()
        val before = topOfPreferences()
        composeRule.onNodeWithText(PlannerCopy.PREFS).performClick()
        composeRule.onNodeWithText(CommonCopy.DONE).performClick()
        composeRule.onNodeWithText(PlannerCopy.PREFS).assertIsDisplayed()
        assertEquals(before, topOfPreferences(), 1f)
    }

    /** The guidance goes on by itself after the stay in every mode, so it can be seen and changed in every mode. */
    @Test
    fun theStayCanBeChosenHoweverTheUserTravels() {
        var mode by mutableStateOf(TravelMode.WALK)
        var chosen: String? = null
        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = Anime(7, "Synthetic work"),
                        selectedPoints = List(2) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) },
                        mode = mode,
                        dwellMinutesInput = "30",
                    ),
                    actions = PlannerActions(onDwellChange = { chosen = it }),
                )
            }
        }

        TravelMode.entries.forEach {
            mode = it
            composeRule.onNodeWithText(PlannerCopy.stay(30)).performScrollTo().assertIsDisplayed()
        }
        mode = TravelMode.WALK
        composeRule.onNodeWithText(PlannerCopy.STAY).performScrollTo().performClick()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(PlannerCopy.stay(45)).performClick()
        assertEquals("45", chosen)
    }

    /** The time and the vehicles were chosen while the places were in Japan. */
    @Test
    fun placesInMainlandChinaShowTheTimeAndTheVehiclesThatAreAskedFor() {
        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = Anime(7, "Synthetic work"),
                        selectedPoints = List(2) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) },
                        mode = TravelMode.TRANSIT,
                        transitProvider = MapProvider.BAIDU,
                        transitTimeMode = TransitTimeMode.ARRIVE_BY,
                        transitDate = LocalDate.of(2026, 12, 24),
                        transitTime = LocalTime.NOON,
                        transitTravelModes = setOf(TransitTravelMode.BUS),
                    ),
                    actions = PlannerActions(),
                )
            }
        }

        composeRule.onNodeWithText(PlannerCopy.NOW).assertExists()
        composeRule.onNodeWithText(transitOptionsSummaryLabel(TransitRoutingPreference.RECOMMENDED, emptySet())).assertExists()
        composeRule.onNodeWithText(PlannerCopy.TIME).performScrollTo().performClick()
        composeRule.onNodeWithText(PlannerCopy.NOW).assertIsSelected()
        composeRule.onNodeWithText(PlannerCopy.DEPART_ESTIMATE).assertExists()
    }

    @Test
    fun aDoubleTapLeavesAVehicleOutAndDoesNotTakeItBack() {
        var vehicles by mutableStateOf(emptySet<TransitTravelMode>())
        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = Anime(7, "Synthetic work"),
                        selectedPoints = List(2) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) },
                        mode = TravelMode.TRANSIT,
                        transitProvider = MapProvider.GOOGLE,
                        transitTravelModes = vehicles,
                    ),
                    actions = PlannerActions(onTransitTravelModeToggle = { vehicles = toggledTransitTravelModes(vehicles, it) }),
                )
            }
        }

        composeRule.onNodeWithText(PlannerCopy.PREFS).performScrollTo().performClick()
        val bus = composeRule.onNodeWithText(PlannerCopy.BUS)
        bus.assertIsOn().performScrollTo().performTouchInput { doubleClick() }
        bus.assertIsOff()

        composeRule.letButtonsSettle()
        bus.performClick().assertIsOn()
    }

    @Test
    fun aPlaceIsChosenAsTheEndInOneStep() {
        val changes = mutableListOf<String>()
        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = Anime(7, "Synthetic work"),
                        selectedPoints = List(3) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) },
                        startPointId = "p0",
                    ),
                    actions = PlannerActions(onEndPolicyChange = { changes += it.name }, onFixedEndChange = { changes += it }),
                )
            }
        }

        composeRule.onNodeWithText(PlannerCopy.END).performScrollTo().assertIsDisplayed().performClick()
        choose("Place 1")

        composeRule.runOnIdle { assertEquals(listOf("p1"), changes) }
        composeRule.onNodeWithText(PlannerCopy.GENERATE).assertIsDisplayed()
    }

    /** Every row loads a picture, and all the places of a work can be chosen at once. */
    @Test
    fun onlyThePlacesInViewAreBuiltAndEveryoneCanBeChosen() {
        val changes = mutableListOf<String>()
        composeRule.setContent {
            AnitabiTheme {
                PlannerScreen(
                    state = PlannerUiState(
                        anime = Anime(7, "Synthetic work"),
                        selectedPoints = List(300) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it / 10.0)) },
                        startPointId = "p0",
                    ),
                    actions = PlannerActions(onStartChange = { changes += it }, onFixedEndChange = { changes += it }),
                )
            }
        }

        listOf(PlannerCopy.START, PlannerCopy.END).forEach { option ->
            // The row of the end may lie where the place for the start has just been tapped.
            composeRule.letButtonsSettle()
            composeRule.onNodeWithText(option).performScrollTo().assertIsDisplayed().performClick()
            composeRule.onNodeWithText("Place 299").assertDoesNotExist()
            choose("Place 299")
        }
        composeRule.runOnIdle { assertEquals(listOf("p299", "p299"), changes) }
    }

    /** Turning the phone makes the page anew. */
    @Test
    fun theCardIsAsFarOpenAsItWasOnceThePhoneIsTurned() {
        val page = StateRestorationTester(composeRule)
        page.setContent {
            AnitabiTheme {
                Box(Modifier.requiredSize(360.dp, 640.dp)) {
                    PlannerScreen(
                        state = PlannerUiState(
                            anime = Anime(7, "Synthetic work"),
                            selectedPoints = List(2) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) },
                        ),
                        actions = PlannerActions(),
                    )
                }
            }
        }
        val handle = composeRule.onNodeWithTag(TestTags.SHEET_HANDLE)
        handle.assert(hasStateDescription(SheetCopy.HALF_OPEN)).performClick()

        page.emulateSavedInstanceStateRestore()
        handle.assert(hasStateDescription(CommonCopy.UNFOLDED))
        // Every page of the card has its own place.
        composeRule.onNodeWithText(PlannerCopy.STAY).performClick()
        handle.assert(hasStateDescription(SheetCopy.HALF_OPEN))
    }

    /** Looking a route up takes a while, and the options can be read meanwhile. */
    @Test
    fun closingARouteShowsTheSettingsWhateverPageWasOpenWhenItCame() {
        val places = List(2) { PilgrimagePoint("p$it", "Place $it", GeoPoint(1.0, it.toDouble())) }
        val settings = PlannerUiState(anime = Anime(7, "Synthetic work"), selectedPoints = places)
        var state by mutableStateOf(settings.copy(isLoading = true))
        composeRule.setContent {
            AnitabiTheme { PlannerScreen(state, PlannerActions(onCloseRoute = { state = settings })) }
        }
        composeRule.onNodeWithText(PlannerCopy.STAY).performScrollTo().performClick()
        composeRule.onNodeWithText(PlannerCopy.STAY_QUESTION).assertIsDisplayed()

        state = settings.copy(plan = routeThrough(places), draftOrder = places)
        composeRule.onNodeWithTag(TestTags.SHEET_CLOSE).performClick()
        composeRule.onNodeWithText(PlannerCopy.GENERATE).assertIsDisplayed()
    }

    private fun routeThrough(places: List<PilgrimagePoint>) = TourPlan(
        id = "route",
        anime = Anime(7, "Synthetic work"),
        selectedPoints = places,
        orderedPoints = places,
        legs = emptyList(),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 2_520.0,
        attribution = emptyList(),
    )

    /** The list has just come up where the row that opens it was tapped, and may have this place on that very spot. */
    private fun choose(place: String) {
        composeRule.letButtonsSettle()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(place))
        composeRule.onNodeWithText(place).performClick()
    }

    private fun topOfPreferences(): Float = composeRule.onNodeWithText(PlannerCopy.PREFS).fetchSemanticsNode().positionInRoot.y
}
