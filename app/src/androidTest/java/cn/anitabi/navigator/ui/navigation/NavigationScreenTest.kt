package cn.anitabi.navigator.ui.navigation

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.region.localZone
import cn.anitabi.navigator.navigation.LiveBusArrivalUi
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.TripNeed
import cn.anitabi.navigator.navigation.liveBusKey
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.NoWebApp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.assertIsWhole
import cn.anitabi.navigator.ui.captureFrontendReview
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.SheetCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The navigation screen with a plain area in place of the map: no route service, service or GPS. */
class NavigationScreenTest {
    @get:Rule val composeRule = createComposeRule()

    private val done = mutableListOf<String>()
    private var state by mutableStateOf(onTheWay())
    private var liveBusArrival by mutableStateOf<LiveBusArrivalUi?>(null)

    /** The size of the window, where it is not that of the test device. */
    private var window by mutableStateOf<DpSize?>(null)
    private lateinit var map: GuidanceMapState

    @Test
    fun onTheWayTheNextTurnIsOnTopAndTheSmallCardHasTheRest() {
        show()

        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertIsDisplayed()
            .assertContentDescriptionContains(TURN_IN_WORDS)
        composeRule.onNodeWithTag(TestTags.NAVIGATION_HEADER).assertIsDisplayed()
        composeRule.onNodeWithText("下一站 合成站一").assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.SOURCE_GOOGLE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL).assertDoesNotExist()
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertDoesNotExist()
        composeRule.onRoot().captureFrontendReview("navigation-road-light")

        composeRule.onNodeWithText(NavigationCopy.END_NOW).performClick()
        composeRule.runOnIdle { assertEquals(listOf("stop"), done) }
    }

    @Test
    fun aCardThatLiesOnTheTurnTellsItItself() {
        show(size = DpSize(360.dp, 760.dp))
        val handle = composeRule.onNodeWithTag(TestTags.SHEET_HANDLE)
        handle.performClick()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL).assertIsDisplayed()
        composeRule.onNodeWithText(TURN_IN_WORDS).assertDoesNotExist()

        handle.performClick()
        composeRule.onNodeWithText(TURN_IN_WORDS).assertIsDisplayed()
        composeRule.runOnIdle { state = state.copy(currentLocation = null) }
        composeRule.onNodeWithText(NavigationCopy.WAITING_FOR_LOCATION).assertIsDisplayed()

        handle.performClick()
        composeRule.onNodeWithText(TURN_IN_WORDS).assertDoesNotExist()
    }

    @Test
    fun turningThePhoneLeavesTheCardAsFarOpenAsItWas() {
        val page = StateRestorationTester(composeRule)
        show(size = DpSize(360.dp, 760.dp), page = page)
        composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        assertCardIs(SheetCopy.HALF_OPEN)

        page.emulateSavedInstanceStateRestore()
        assertCardIs(SheetCopy.HALF_OPEN)
        composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL).assertIsDisplayed()
    }

    @Test
    fun aHeightForTheWholeScreenIsNotMeantForHalfOfIt() {
        state = atStop(legIndex = 0)
        show(size = DpSize(360.dp, 760.dp))
        repeat(2) { composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick() }
        assertCardIs(SheetCopy.HALF_OPEN)

        // There the buttons stand among the rest of the card, so it opens fully to show them.
        composeRule.runOnIdle { window = DpSize(360.dp, 350.dp) }
        assertCardIs(CommonCopy.UNFOLDED)
        composeRule.runOnIdle { window = DpSize(360.dp, 760.dp) }
        assertCardIs(SheetCopy.HALF_OPEN)
    }

    private fun assertCardIs(height: String) = composeRule.onNodeWithTag(TestTags.SHEET_HANDLE)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, height))

    @Test
    fun nearThePlaceTheSmallCardOffersToArrive() {
        state = onTheWay().copy(remainingDistanceMeters = 90.0 + NEXT_LEG_METERS)
        show(AppAppearance.DARK)

        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-road-near-dark")
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).performClick()
        composeRule.runOnIdle { assertEquals(listOf("arrived"), done) }
    }

    @Test
    fun theOneTimeHintAboutTheLockScreenShowsWithoutOpeningTheCard() {
        show(hintsAboutBackground = true)
        composeRule.onNodeWithText(PermissionCopy.BACKGROUND_TIP).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL).assertDoesNotExist()
        composeRule.onRoot().captureFrontendReview("navigation-road-hint-light")
        composeRule.onNodeWithText(PermissionCopy.NOT_NOW).performClick()
        composeRule.runOnIdle { assertEquals(listOf("hint dismissed"), done) }
    }

    @Test
    fun inLargeTextTheHintWaitsInTheOpenCardAndLeavesTheTurnAndTheMapTheirRoom() {
        show(fontScale = 1.3f, size = DpSize(411.dp, 730.dp), hintsAboutBackground = true)
        composeRule.onNodeWithText(PermissionCopy.BACKGROUND_TIP).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.onNodeWithText(PermissionCopy.BACKGROUND_TIP).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(PermissionCopy.NOT_NOW).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf("hint dismissed"), done) }
    }

    @Test
    fun inHalfASplitScreenTheHintLeavesTheNextTurnItsRoom() {
        state = onTheWay().copy(remainingDistanceMeters = 90.0 + NEXT_LEG_METERS)
        show(size = DpSize(411.dp, 440.dp), hintsAboutBackground = true)
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertIsDisplayed()
        composeRule.onNodeWithText(PermissionCopy.BACKGROUND_TIP).assertDoesNotExist()
        val card = composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).getUnclippedBoundsInRoot().top
        val turn = composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).getUnclippedBoundsInRoot()
        assertTrue("The card at $card covers the turn at $turn", card >= turn.bottom)

        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.onNodeWithText(PermissionCopy.BACKGROUND_TIP).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theHintIsNotToldAgainAtAPlace() {
        state = atStop(legIndex = 0)
        show(hintsAboutBackground = true)
        composeRule.onNodeWithText(NavigationCopy.GO_ON).assertIsDisplayed()
        composeRule.onNodeWithText(PermissionCopy.BACKGROUND_TIP).assertDoesNotExist()
    }

    @Test
    fun aPageThatStillLooksForItsTripDoesNotSayThatThereIsNone() {
        var error by mutableStateOf<String?>(null)
        composeRule.setContent { AnitabiTheme { MissingNavigationState(error) { done += "back" } } }
        composeRule.onNodeWithText(NavigationCopy.NONE).assertDoesNotExist()
        composeRule.onNodeWithText(CommonCopy.BACK).assertDoesNotExist()

        composeRule.mainClock.advanceTimeBy(2 * A_MOMENT_MILLIS)
        composeRule.onNodeWithText(NavigationCopy.NONE).assertIsDisplayed()
        composeRule.runOnIdle { error = PROBLEM }
        composeRule.onNodeWithText(NavigationCopy.NONE).assertDoesNotExist()
        composeRule.onNodeWithText(PROBLEM).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.BACK).performClick()
        composeRule.runOnIdle { assertEquals(listOf("back"), done) }
    }

    @Test
    fun aTripThatWaitsForItsRouteSaysSoAndCanStillBeEnded() {
        state = waiting().copy(isPreparing = true, instruction = NavigationMessageCopy.LOCATING)
        show()

        composeRule.onNodeWithText(NavigationMessageCopy.LOCATING).assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.RESUME).assertIsDisplayed().assertIsNotEnabled()
        composeRule.onRoot().captureFrontendReview("navigation-waiting-light")
        composeRule.onNodeWithText(NavigationCopy.END).performClick()
        composeRule.runOnIdle { assertEquals(listOf("stop"), done) }
    }

    @Test
    fun aTripThatCouldNotGoOnSaysWhyOnceAndTriesAgain() {
        state = waiting().copy(errorMessage = PROBLEM)
        show(AppAppearance.DARK)

        composeRule.onAllNodesWithText(PROBLEM).assertCountEquals(1)
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertDoesNotExist()
        composeRule.onRoot().captureFrontendReview("navigation-failed-dark")
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(listOf("resume"), done) }
    }

    @Test
    fun withoutThePermissionTheSettingsStandBesideTheMessage() {
        state = waiting().copy(errorMessage = PermissionCopy.NAV_LOCATION, needs = TripNeed.LOCATION)
        show()

        composeRule.onAllNodesWithText(PermissionCopy.NAV_LOCATION).assertCountEquals(1)
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-permission-light")
        composeRule.onNodeWithText(NavigationCopy.RESUME).performClick()
        composeRule.runOnIdle { assertEquals(listOf("resume"), done) }
    }

    @Test
    fun withTheLocationSwitchedOffTheSettingsStandBesideTheMessageToo() {
        state = waiting().copy(errorMessage = MessageCopy.LOCATION_OFF, needs = TripNeed.LOCATION_SWITCH)
        show()

        composeRule.onAllNodesWithText(MessageCopy.LOCATION_OFF).assertCountEquals(1)
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).assertIsDisplayed()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(listOf("resume"), done) }
    }

    @Test
    fun withARoughPositionTheUserSaysThatTheyAreThereAndTheCardLeadsToTheSettings() {
        state = onTheWay().copy(currentLocation = null, isExactLocationMissing = true)
        show()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER)
            .assertContentDescriptionContains(NavigationCopy.ARRIVE_WITHOUT_PERMISSION, substring = true)
        // The button that the banner names stands in the card before it is opened.
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(listOf("arrived"), done) }

        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(ExternalMapCopy.NEED_PRECISE_LOCATION).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.I_ARRIVED).assertDoesNotExist()
        composeRule.onRoot().captureFrontendReview("navigation-rough-position-light")

        composeRule.runOnIdle { state = onTheWay() }
        composeRule.onNodeWithText(ExternalMapCopy.NEED_PRECISE_LOCATION).assertDoesNotExist()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).assertDoesNotExist()
    }

    @Test
    fun aRideGoesOnByItsTimetableWithARoughPosition() {
        state = riding().copy(isExactLocationMissing = true)
        show()

        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER)
            .assertContentDescriptionContains(NavigationCopy.TIMETABLE_WITHOUT_PERMISSION, substring = true)
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertIsDisplayed()
        composeRule.onNodeWithText(ExternalMapCopy.NEED_PRECISE_LOCATION).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun atAPlaceOneTapLeadsOnToTheNext() {
        state = atStop(legIndex = 0)
        show(AppAppearance.DARK)

        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertDoesNotExist()
        composeRule.onNodeWithText("已到 合成站一").assertIsDisplayed()
        composeRule.onNodeWithText("下一站 合成站二").assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-stop-dark")
        composeRule.onNodeWithText(NavigationCopy.GO_ON).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(NavigationCopy.END_NOW).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(listOf("leave"), done) }
    }

    @Test
    fun aTapForTheButtonBeforeDoesNotEndTheTrip() {
        state = beforeRide().let { it.copy(progress = it.progress?.copy(state = NavigationState.NAVIGATING)) }
        show(size = DpSize(360.dp, 760.dp))
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertIsDisplayed()

        // The app has noticed the arrival by itself, and the card of the place comes with other buttons.
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle { state = beforeRide() }
        // By now the card before has left, so there is one such button.
        composeRule.mainClock.advanceTimeBy(A_MOMENT_MILLIS / 3)
        composeRule.onNodeWithText(NavigationCopy.END_NOW).performClick()
        composeRule.mainClock.advanceTimeBy(A_MOMENT_MILLIS)
        composeRule.runOnIdle { assertEquals(emptyList<String>(), done) }

        composeRule.onNodeWithText(NavigationCopy.END_NOW).performClick()
        composeRule.mainClock.advanceTimeBy(A_MOMENT_MILLIS)
        composeRule.runOnIdle { assertEquals(listOf("stop"), done) }
    }

    @Test
    fun aTripTakenUpAtAPlaceShowsThePlaceWhileItGetsReady() {
        state = atStop(legIndex = 0).copy(isRunning = false, isPreparing = true, instruction = NavigationMessageCopy.PREPARING)
        show()

        composeRule.onNodeWithText("已到 合成站一").assertIsDisplayed()
        composeRule.onNodeWithText(NavigationMessageCopy.PREPARING).assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.RESUME).assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithText(NavigationCopy.GO_ON).assertDoesNotExist()

        composeRule.runOnIdle { state = atStop(legIndex = 0) }
        composeRule.onNodeWithText(NavigationMessageCopy.PREPARING).assertDoesNotExist()
        composeRule.onNodeWithText(NavigationCopy.GO_ON).assertIsDisplayed()
    }

    @Test
    fun atTheLastPlaceTheSameTapFinishesTheTrip() {
        state = atStop(legIndex = 1)
        show()

        composeRule.onNodeWithText(NavigationCopy.LAST_STOP).assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.GO_ON).assertDoesNotExist()
        composeRule.onRoot().captureFrontendReview("navigation-last-stop-light")
        composeRule.onNodeWithText(NavigationCopy.FINISH).performClick()
        composeRule.runOnIdle { assertEquals(listOf("leave"), done) }
    }

    @Test
    fun aFinishedTripSaysSoOnce() {
        val last = atStop(legIndex = 1)
        state = last.copy(
            progress = last.progress?.copy(state = NavigationState.COMPLETED),
            instruction = NavigationCopy.FINISHED, isRunning = false,
        )
        show()

        composeRule.onAllNodesWithText(NavigationCopy.FINISHED).assertCountEquals(1)
        composeRule.onNodeWithText(NavigationCopy.BACK_HOME).assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-finished-light")
    }

    @Test
    fun placesReachedBeforeTheWayWasPlannedAgainKeepTheirRowAndNumber() {
        val atTheEnd = atStop(legIndex = 1)
        val plannedAgain = plan().let { it.copy(orderedPoints = listOf(second), legs = it.legs.drop(1)) }
        state = atTheEnd.copy(plan = plannedAgain, progress = atTheEnd.progress?.copy(legIndex = 0))
        show()

        composeRule.onNodeWithText("合成站一").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1").assertIsDisplayed()
        composeRule.onNodeWithText("2").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText(NavigationCopy.STOP_DONE).assertCountEquals(2)
    }

    @Test
    fun aMovedMapOffersTheWayBackToTheUser() {
        show()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertDoesNotExist()

        composeRule.runOnIdle { map.movedByUser() }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertIsDisplayed()
        composeRule.onNodeWithText(GuidanceCopy.RECENTER).assertIsDisplayed()
        // It is drawn lower than that; what counts is where a finger may land.
        val touch = composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).fetchSemanticsNode().touchBoundsInRoot
        assertTrue("$touch", touch.height >= with(composeRule.density) { 48.dp.toPx() } - 1f)
        composeRule.onRoot().captureFrontendReview("navigation-road-moved-light")
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).performClick()
        composeRule.runOnIdle { assertEquals(GuidanceView.FOLLOW, map.view) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertDoesNotExist()

        composeRule.onNodeWithTag(TestTags.NAVIGATION_OVERVIEW).performClick()
        composeRule.runOnIdle { assertEquals(GuidanceView.OVERVIEW, map.view) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertIsDisplayed()
    }

    @Test
    fun aMovedMapComesBackToTheUserByItself() {
        show()
        composeRule.runOnIdle { map.movedByUser() }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(RETURN_AFTER_MILLIS + 500)
        composeRule.runOnIdle { assertEquals(GuidanceView.FOLLOW, map.view) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertDoesNotExist()
    }

    @Test
    fun theMapButtonsSwitchVoiceAndOrientationAndSayWhatATapDoes() {
        show()
        listOf(TestTags.NAVIGATION_ORIENTATION, TestTags.NAVIGATION_VOICE, TestTags.NAVIGATION_OVERVIEW).forEach { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }

        composeRule.onNodeWithContentDescription(GuidanceCopy.VOICE_OFF).performClick()
        composeRule.onNodeWithContentDescription(GuidanceCopy.VOICE_ON).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(GuidanceCopy.NORTH_UP).performClick()
        composeRule.onNodeWithContentDescription(GuidanceCopy.HEADING_UP).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(listOf("voice false", "heading false"), done) }
    }

    @Test
    fun aDoubleTapOnAMapButtonCountsOnce() {
        show()
        listOf(TestTags.NAVIGATION_VOICE, TestTags.NAVIGATION_ORIENTATION).forEach { tag ->
            composeRule.onNodeWithTag(tag).performTouchInput { doubleClick() }
        }
        composeRule.runOnIdle { assertEquals(listOf("voice false", "heading false"), done) }
    }

    @Test
    fun aProblemShowsOnTheMapAndLeavesAgain() {
        composeRule.mainClock.autoAdvance = false
        show()
        composeRule.mainClock.advanceTimeBy(1_000)
        state = onTheWay().copy(errorMessage = PROBLEM)
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertContentDescriptionContains(PROBLEM, substring = true)
        composeRule.mainClock.advanceTimeBy(9_000)
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertContentDescriptionContains(TURN_IN_WORDS)
    }

    @Test
    fun aRideKeepsItsTimetableOpenUnderItsBanner() {
        state = riding()
        show()

        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER)
            .assertContentDescriptionContains("合成线", substring = true)
            .assertContentDescriptionContains("开往 合成终点", substring = true)
        composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL).assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.ARRIVED).assertIsDisplayed()
        // Who still looks for the platform goes on foot; in the vehicle north stays up, and there is nothing to choose.
        composeRule.onNodeWithTag(TestTags.NAVIGATION_ORIENTATION).assertIsDisplayed()
        composeRule.runOnIdle { state = riding().copy(boarding = Boarding.ABOARD) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_ORIENTATION).assertDoesNotExist()
        composeRule.onRoot().captureFrontendReview("navigation-ride-light")
    }

    @Test
    fun theNextBusSitsBetweenTheTimetableAndTheRideLength() {
        val waiting = waitingForBus(MapProvider.AMAP, MapProvider.AMAP)
        val plan = requireNotNull(waiting.plan)
        val ride = requireNotNull(plan.legs.first().transit).copy(
            line = "805路/805路旅游观光环线", direction = "新北门", departureStop = "河南中路延安东路",
            arrivalStop = "中山东二路新开河路", stopCount = 2, intermediateStops = listOf(RideStop("新北门")),
            firstDeparture = "07:30", lastDeparture = "19:00",
        )
        val bus = plan.legs.first().copy(transit = ride, durationSeconds = 420.0)
        state = waiting.copy(plan = plan.copy(legs = listOf(bus, plan.legs[1])), instruction = "805路 · 开往 新北门")
        liveBusArrival = arrivalFor(state, etaSeconds = 1850).copy(stopsAway = 10)
        show(regionOfThePlaces = TerritoryRegion.MAINLAND_CHINA)
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        val forecast = composeRule.onNodeWithText("约 31 分钟到 · 10 站").performScrollTo().assertIsDisplayed()
        val link = composeRule.onNodeWithText("发车时刻表").getUnclippedBoundsInRoot()
        val stops = composeRule.onNodeWithText("坐 2 站 · 7 分").getUnclippedBoundsInRoot()
        val row = forecast.getUnclippedBoundsInRoot()
        assertTrue("Timetable $link, forecast $row, ride length $stops", link.bottom <= row.top && row.bottom <= stops.top)
        composeRule.onRoot().captureFrontendReview("navigation-inline-arrival")
    }

    @Test
    fun liveArrivalsStayVisibleInsideTheUntimedDepartureBoard() {
        state = waitingForBus(MapProvider.AMAP, MapProvider.BAIDU)
        liveBusArrival = arrivalFor(state, etaSeconds = 170)
        show(regionOfThePlaces = TerritoryRegion.MAINLAND_CHINA)
        composeRule.onNodeWithText("发车时刻表").performScrollTo().performClick()
        composeRule.onNodeWithText("暂未查到本站的具体发车时间").assertIsDisplayed()
        val inTimetable = hasAnyAncestor(isDialog())
        composeRule.onNode(hasText("约 3 分钟到") and inTimetable).assertIsDisplayed()
        composeRule.runOnIdle { liveBusArrival = null }
        composeRule.onNode(hasText(NavigationCopy.NO_BUS_FORECAST) and inTimetable).assertIsDisplayed()
        composeRule.onNode(hasText(NavigationCopy.BUS_ARRIVALS) and inTimetable).assertIsDisplayed()
    }

    @Test
    fun aBusInChinaOffersToSeeInAMapWhenItComes() {
        val onFoot = waitingForBus(MapProvider.AMAP, MapProvider.AMAP)
        state = onFoot
        show()
        composeRule.onNodeWithText(NavigationCopy.BUS_ARRIVALS).performScrollTo().assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-bus-arrivals-light")

        composeRule.runOnIdle { state = onFoot.copy(boarding = Boarding.ABOARD) }
        composeRule.onNodeWithText(NavigationCopy.BUS_ARRIVALS).assertDoesNotExist()
    }

    @Test
    fun theMinutesUntilABusStandAboveTheButtonWhoeverPlannedIt() {
        val planned = listOf(
            MapProvider.AMAP to MapProvider.AMAP,
            MapProvider.AMAP to MapProvider.BAIDU,
            MapProvider.BAIDU to MapProvider.BAIDU,
        )
        state = waitingForBus(MapProvider.AMAP, MapProvider.AMAP)
        show(regionOfThePlaces = TerritoryRegion.MAINLAND_CHINA)
        planned.forEach { (plan, bus) ->
            composeRule.runOnIdle {
                state = waitingForBus(plan, bus)
                liveBusArrival = arrivalFor(state, etaSeconds = 170)
            }
            composeRule.onNodeWithText("约 3 分钟到").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("更新于 09:04").assertIsDisplayed()
            composeRule.onNodeWithText(NavigationCopy.BUS_ARRIVALS).performScrollTo().assertIsDisplayed()
        }
        composeRule.onRoot().captureFrontendReview("navigation-bus-arrival-live-light")

        composeRule.runOnIdle { liveBusArrival = arrivalFor(state, etaSeconds = 20).copy(observedAt = "invalid") }
        composeRule.onNodeWithText("即将到站").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("更新于", substring = true).assertDoesNotExist()
    }

    @Test
    fun withoutMinutesForThisVeryBusTheForecastIsUnavailable() {
        state = waitingForBus(MapProvider.AMAP, MapProvider.BAIDU)
        show()
        composeRule.onNodeWithText(NavigationCopy.BUS_ARRIVALS).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BUS_ARRIVAL_LIVE).assertDoesNotExist()
        composeRule.onNodeWithText(NavigationCopy.NO_BUS_FORECAST).performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle { liveBusArrival = arrivalFor(waitingForBus(MapProvider.AMAP, MapProvider.AMAP), etaSeconds = 170) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BUS_ARRIVAL_LIVE).assertDoesNotExist()

        composeRule.runOnIdle { liveBusArrival = arrivalFor(state, etaSeconds = 170) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BUS_ARRIVAL_LIVE).performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { state = state.copy(boarding = Boarding.ABOARD) }
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BUS_ARRIVAL_LIVE).assertDoesNotExist()
    }

    @Test
    fun largeTextStillLetsTheMinutesAndTheButtonBeReached() {
        state = waitingForBus(MapProvider.BAIDU, MapProvider.BAIDU)
        liveBusArrival = arrivalFor(state, etaSeconds = 170)
        show(AppAppearance.DARK, fontScale = 2f, size = DpSize(360.dp, 760.dp))
        composeRule.onNodeWithTag(TestTags.SHEET_HANDLE).performClick()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BUS_ARRIVAL_LIVE).performScrollTo().assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-bus-arrival-live-large-text")
        composeRule.onNodeWithText(NavigationCopy.BUS_ARRIVALS).performScrollTo().assertIsDisplayed()
    }

    private fun waitingForBus(planProvider: MapProvider, busProvider: MapProvider): NavigationRuntimeState = riding().let { riding ->
        val plan = requireNotNull(riding.plan)
        val bus = plan.legs[0].let {
            it.copy(provider = busProvider, transit = it.transit?.copy(vehicleMode = "BUS", departureTime = null, arrivalTime = null))
        }
        riding.copy(plan = plan.copy(mapProvider = planProvider, legs = listOf(bus, plan.legs[1])))
    }

    private fun arrivalFor(state: NavigationRuntimeState, etaSeconds: Long) = LiveBusArrivalUi(
        legKey = requireNotNull(requireNotNull(state.plan).legs[0].liveBusKey()),
        etaSeconds = etaSeconds,
        receivedAtElapsedRealtime = SystemClock.elapsedRealtime(),
        observedAt = "2026-12-28T01:04:00.000Z",
    )

    @Test
    fun onlyATripUnderWayCanLookUpNewTimes() {
        state = riding()
        show()
        composeRule.onNodeWithText(NavigationCopy.REFRESH_TRANSIT).performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle { state = riding().copy(isRunning = false) }
        composeRule.onNodeWithText(NavigationCopy.STOPS).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.REFRESH_TRANSIT).assertDoesNotExist()
    }

    @Test
    fun timesAreThoseOfThePlacesAndSaySoOnce() {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        state = riding(leaves = now.minusMinutes(5).toString(), arrives = now.plusMinutes(20).toString())
        // Whichever time the device keeps, that of one of the two is another.
        fun offset(zone: ZoneId?) = zone?.rules?.getOffset(Instant.now())
        val elsewhere = listOf(TerritoryRegion.JAPAN, TerritoryRegion.MAINLAND_CHINA)
            .first { offset(it.localZone()) != offset(ZoneId.systemDefault()) }
        show(regionOfThePlaces = elsewhere)

        val whoseTime = NavigationCopy.localTime("").trim()
        composeRule.onAllNodesWithText(whoseTime, substring = true).assertCountEquals(1)
        composeRule.onRoot().captureFrontendReview("navigation-ride-elsewhere-light")
    }

    @Test
    fun theNextPartOpensAtTheTopOfItsCard() {
        state = riding()
        show()
        fun position() = composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        composeRule.onNodeWithTag(TestTags.NAVIGATION_CONTROL_PANEL)
            .performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, 200f) }
        composeRule.waitForIdle()
        val leftAt = position()
        assertTrue("the list must be long enough to scroll", leftAt > 0f)

        composeRule.runOnIdle { state = state.copy(remainingDistanceMeters = 500.0) }
        composeRule.waitForIdle()
        assertEquals("the ride goes on and the list stays", leftAt, position(), 0f)

        composeRule.runOnIdle { state = state.copy(progress = state.progress?.copy(legIndex = 1), remainingDistanceMeters = 200.0) }
        composeRule.waitForIdle()
        assertEquals(0f, position(), 0f)
    }

    @Test
    fun atAPlaceTheCardSaysWhichRideComesNext() {
        state = beforeRide()
        show()
        composeRule.onNodeWithText("下一站 合成站二").assertIsDisplayed()
        composeRule.onNodeWithText("步行 4 分 · 地铁 合成线 · 从 合成南站 上车").assertIsDisplayed()
        // New times would come with a route that leaves this place.
        composeRule.onNodeWithText(NavigationCopy.REFRESH_TRANSIT).assertDoesNotExist()
        composeRule.onRoot().captureFrontendReview("navigation-stop-before-ride-light")
    }

    @Test
    fun withoutABrowserACreditSaysSoWhereItWasTapped() {
        val ride = riding()
        val byTransitous = requireNotNull(ride.plan).let { plan ->
            plan.copy(mapProvider = MapProvider.TRANSITOUS, legs = plan.legs.map { it.copy(provider = MapProvider.TRANSITOUS) })
        }
        state = ride.copy(plan = byTransitous)
        show(uriHandler = NoWebApp)

        composeRule.onNodeWithText(NavigationCopy.SOURCE_TRANSITOUS).performScrollTo().performClick()
        composeRule.onNode(hasText(NavigationCopy.SOURCE_TRANSITOUS) and hasText(SettingsCopy.NO_WEB_APP)).assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.SOURCE_GOOGLE).assertDoesNotExist()
    }

    @Test
    fun largeTextKeepsTheTurnAndTheWayOnInSight() {
        show(AppAppearance.DARK, fontScale = 1.5f)
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.END_NOW).assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-road-large-text")

        composeRule.runOnIdle { state = atStop(legIndex = 0) }
        composeRule.onNodeWithText(NavigationCopy.GO_ON).assertIsDisplayed()
        composeRule.onNodeWithText(NavigationCopy.END_NOW).assertIsDisplayed()
        composeRule.onRoot().captureFrontendReview("navigation-stop-large-text")
    }

    @Test
    fun onItsSideThePhoneShowsTheTurnNextToTheCard() {
        // As large as a phone on its side; the screen of the device may be upright.
        show(size = DpSize(720.dp, 340.dp))
        val card = composeRule.onNodeWithTag(TestTags.NAVIGATION_HEADER).fetchSemanticsNode().boundsInRoot
        val banner = composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).fetchSemanticsNode().boundsInRoot
        assertTrue("the turn must not lie on the card", banner.left >= card.right)
        composeRule.onNodeWithText(TURN_IN_WORDS).assertDoesNotExist()
    }

    @Test
    fun onItsSideLargeTextLeavesEveryButtonWithinReach() = reachEveryButtonIn(DpSize(720.dp, 340.dp))

    @Test
    fun inHalfAScreenLargeTextLeavesEveryButtonWithinReach() = reachEveryButtonIn(DpSize(360.dp, 370.dp))

    @Test
    fun aTripInAMapAppConfirmsTheArrivalAndGoesOnAfterAPause() {
        val inMapApp = plan().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        state = onTheWay().copy(plan = inMapApp, progress = NavigationProgress(inMapApp.id, state = NavigationState.ARRIVING))
        show(size = DpSize(360.dp, 760.dp))
        val openMapApp = composeRule.onNodeWithText(ExternalMapCopy.openIn(ExternalMapApp.GOOGLE_MAPS)).assertIsDisplayed()
        val mapAppFirst = openMapApp.getUnclippedBoundsInRoot()
        composeRule.onNodeWithText(ExternalMapCopy.CONFIRM_ARRIVAL).assertIsDisplayed().performClick()

        composeRule.runOnIdle { state = state.copy(progress = state.progress?.copy(state = NavigationState.NAVIGATING)) }
        assertEquals("the buttons keep their places", mapAppFirst.left, openMapApp.getUnclippedBoundsInRoot().left)
        openMapApp.performClick()

        composeRule.runOnIdle { state = state.copy(isRunning = false, progress = state.progress?.copy(isPaused = true)) }
        composeRule.mainClock.advanceTimeBy(A_MOMENT_MILLIS)
        openMapApp.assertDoesNotExist()
        composeRule.onNodeWithText(ExternalMapCopy.RESUME).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(listOf("ARRIVE", "OPEN", "go on"), done) }
    }

    @Test
    fun aTripInAMapAppEndsLikeAnyOther() {
        val inMapApp = plan().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        state = onTheWay().copy(plan = inMapApp, progress = NavigationProgress(inMapApp.id, legIndex = 1, state = NavigationState.DWELLING))
        show(size = DpSize(360.dp, 760.dp))
        composeRule.onNodeWithText(NavigationCopy.FINISH).performClick()
        composeRule.runOnIdle {
            assertEquals(1, done.size)
            done.clear()
            state = state.copy(isRunning = false, progress = state.progress?.copy(state = NavigationState.COMPLETED))
        }

        composeRule.onNodeWithText(NavigationCopy.FINISHED).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(CommonCopy.BACK).assertDoesNotExist()
        // The second of two quick taps on "完成" does not take that page away again.
        composeRule.onNodeWithText(NavigationCopy.BACK_HOME).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(emptyList<String>(), done) }
        composeRule.mainClock.advanceTimeBy(A_MOMENT_MILLIS)
        composeRule.onNodeWithText(NavigationCopy.BACK_HOME).performClick()
        composeRule.runOnIdle { assertEquals(listOf("stop"), done) }
    }

    @Test
    fun inHalfAScreenLargeTextOnTheRoadLeavesTheTurnItsRoom() {
        val window = DpSize(360.dp, 440.dp)
        state = onTheWay().copy(
            plan = plan().with(first.copy(name = LONG_NAME), second), remainingDistanceMeters = 90.0 + NEXT_LEG_METERS,
        )
        show(fontScale = 2f, size = window)

        val header = composeRule.onNodeWithTag(TestTags.NAVIGATION_HEADER).fetchSemanticsNode().boundsInRoot
        assertTrue("the card lies on the turn", header.height <= window.height.value / 2)
        listOf(NavigationCopy.END_NOW, NavigationCopy.ARRIVED, NavigationCopy.SOURCE_GOOGLE).forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun inALowWindowTheButtonsOfAMapAppTripLeaveRoomForItsPlaces() {
        val inMapApp = plan().with(first.copy(name = LONG_NAME), second).forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        state = onTheWay().copy(plan = inMapApp, progress = NavigationProgress(inMapApp.id, state = NavigationState.NAVIGATING))
        show(fontScale = 2f, size = DpSize(360.dp, 600.dp))

        // Nobody has to move the card to see how the trip goes on.
        composeRule.onNodeWithText(ExternalMapCopy.openIn(ExternalMapApp.GOOGLE_MAPS)).assertAllInSight()
        listOf(NavigationCopy.ARRIVED, NavigationCopy.END_TRIP, ExternalMapCopy.PAUSE, "合成站二").forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertAllInSight()
        }
    }

    private fun reachEveryButtonIn(window: DpSize) {
        state = atStop(legIndex = 0).copy(plan = plan().with(first.copy(name = LONG_NAME), second))
        show(fontScale = 2f, size = window)
        listOf(NavigationCopy.GO_ON, NavigationCopy.END_NOW, "合成站二").forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithText(NavigationCopy.GO_ON).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf("leave"), done) }
    }

    @Test
    fun largeTextKeepsTheNamesInTheListWhole() {
        val work = "很长的合成作品名字第二季"
        val name = "合成神社前的长长的石头台阶与旧灯笼旁边的第二个路口"
        state = atStop(legIndex = 0).copy(plan = plan().with(first, second.copy(name = "《$work》· $name")))
        show(fontScale = 2f, size = DpSize(360.dp, 760.dp))
        listOf(name, work).forEach { composeRule.onNodeWithText(it, useUnmergedTree = true).performScrollTo().assertIsWhole() }
    }

    /** [size] stands for a whole window of another phone, without its bars and wholly on the screen of the test device. */
    private fun show(
        appearance: AppAppearance = AppAppearance.LIGHT,
        fontScale: Float? = null,
        size: DpSize? = null,
        hintsAboutBackground: Boolean = false,
        regionOfThePlaces: TerritoryRegion? = null,
        uriHandler: UriHandler? = null,
        page: StateRestorationTester? = null,
    ) {
        window = size
        val content: @Composable () -> Unit = {
            var isVoiceOn by remember { mutableStateOf(true) }
            var isHeadingUp by remember { mutableStateOf(true) }
            val density = LocalDensity.current
            val bars = WindowInsets.safeDrawing
            val room = window?.let { Modifier.requiredSize(it).consumeWindowInsets(bars) } ?: Modifier.fillMaxSize()
            AnitabiTheme(appearance = appearance) {
                CompositionLocalProvider(
                    LocalDensity provides Density(if (window == null) density.density else 1f, fontScale ?: density.fontScale),
                    LocalUriHandler provides (uriHandler ?: LocalUriHandler.current),
                ) {
                    Box(room) {
                        NavigationScreen(
                            requireNotNull(state.plan),
                            state,
                            NavigationActions(
                                onBack = { done += "back" },
                                onStop = { done += "stop" },
                                onArrived = { done += "arrived" },
                                onLeaveStop = { done += "leave" },
                                onOpenBackgroundSettings = { done += "settings"; Unit }.takeIf { hintsAboutBackground },
                                onDismissBackgroundTip = { done += "hint dismissed" },
                                onResume = { done += "resume" },
                                externalTrip = ExternalTripActions(onStep = { done += it.name }, onResume = { done += "go on" }),
                            ),
                            settings = GuidanceSettings(
                                isVoiceOn, isHeadingUp,
                                onVoiceChange = { isVoiceOn = it; done += "voice $it" },
                                onHeadingUpChange = { isHeadingUp = it; done += "heading $it" },
                            ),
                            classify = { regionOfThePlaces },
                            liveBusArrival = liveBusArrival,
                        ) { _, _, guided ->
                            map = guided
                            Box(Modifier.fillMaxSize().background(LocalAppColors.current.surfaceMuted))
                        }
                    }
                }
            }
        }
        if (page == null) composeRule.setContent(content) else page.setContent(content)
        composeRule.letButtonsSettle()
    }

    /** No edge of the card or of the window cuts anything off it. */
    private fun SemanticsNodeInteraction.assertAllInSight() {
        val node = fetchSemanticsNode()
        assertEquals("Cut off", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    private companion object {
        const val PROBLEM = "合成的网络问题"

        /** What is ahead in [onTheWay]. */
        const val TURN_IN_WORDS = "120 米后左转，进入合成路，然后右转"

        /** With large text it takes three lines. */
        const val LONG_NAME = "《合成作品》· 合成神社前的长台阶旁边的路口"
        const val NEXT_LEG_METERS = 280.0

        /** Longer than the card holds taps back after its buttons have changed. */
        const val A_MOMENT_MILLIS = 1_000L

        /** A ride that is over by now. */
        const val LEFT_AT = "2026-12-20T09:00:00+09:00"
        const val ARRIVED_AT = "2026-12-20T09:20:00+09:00"
        val start = GeoPoint(35.0, 139.0)
        val first = PilgrimagePoint("a", "《合成作品》· 合成站一", GeoPoint(35.006, 139.0))
        val second = PilgrimagePoint("b", "《合成作品》· 合成站二", GeoPoint(35.0085, 139.0))

        fun onTheWay() = NavigationRuntimeState(
            plan = plan(),
            progress = NavigationProgress("synthetic-navigation", state = NavigationState.NAVIGATING),
            currentLocation = start,
            remainingDistanceMeters = 650.0 + NEXT_LEG_METERS,
            instruction = "左转，进入合成路",
            isRunning = true,
            guidance = Guidance(TurnKind.LEFT, "左转，进入合成路", 120.0, then = TurnKind.RIGHT, isInstructionAhead = true),
        )

        /** The same way to places that have other names. */
        fun TourPlan.with(vararg places: PilgrimagePoint) = copy(selectedPoints = places.toList(), orderedPoints = places.toList())

        /** After the app was closed on the way: routes are never stored, so this trip has none. */
        fun waiting() = NavigationRuntimeState(
            plan = plan().copy(legs = emptyList()),
            progress = NavigationProgress("synthetic-navigation", state = NavigationState.NAVIGATING),
        )

        fun atStop(legIndex: Int) = onTheWay().copy(
            progress = NavigationProgress(
                "synthetic-navigation", legIndex = legIndex, state = NavigationState.DWELLING,
                completedPointIds = listOf("a", "b").take(legIndex + 1).toSet(),
            ),
            guidance = null,
            remainingDistanceMeters = NEXT_LEG_METERS * (1 - legIndex),
        )

        fun riding(leaves: String = LEFT_AT, arrives: String = ARRIVED_AT): NavigationRuntimeState {
            val plan = plan().let { plan ->
                val ride = plan.legs[0].copy(mode = TravelMode.TRANSIT, transit = ride(leaves, arrives))
                plan.copy(mode = TravelMode.TRANSIT, legs = listOf(ride, plan.legs[1]))
            }
            return onTheWay().copy(plan = plan, guidance = null, instruction = "合成线 · 开往 合成终点")
        }

        /** At the first place; a walk to a station, a ride that has left by now and another walk lead to the second. */
        fun beforeRide(): NavigationRuntimeState {
            val plan = plan().let { plan ->
                val toStation = plan.legs[1].copy(destinationPointId = null)
                val ride = toStation.copy(mode = TravelMode.TRANSIT, transit = ride(LEFT_AT, ARRIVED_AT))
                plan.copy(mode = TravelMode.TRANSIT, legs = listOf(plan.legs[0], toStation, ride, plan.legs[1]))
            }
            return atStop(legIndex = 0).copy(plan = plan)
        }

        private fun ride(leaves: String, arrives: String) = TransitLegDetails(
            vehicleMode = "SUBWAY", line = "合成线", direction = "合成终点", departureStop = "合成南站", arrivalStop = "合成北站",
            stopCount = 4, departureTime = leaves, arrivalTime = arrives,
        )

        fun plan(): TourPlan {
            val toFirst = TourLeg(
                from = start, to = first.coordinate, mode = TravelMode.WALK, geometry = listOf(start, first.coordinate), steps = emptyList(),
                distanceMeters = 650.0, durationSeconds = 540.0, source = "Synthetic presentation fixture", destinationPointId = first.id,
            )
            val toSecond = toFirst.copy(
                from = first.coordinate, to = second.coordinate, geometry = listOf(first.coordinate, second.coordinate),
                distanceMeters = NEXT_LEG_METERS, durationSeconds = 230.0, destinationPointId = second.id,
            )
            return TourPlan(
                id = "synthetic-navigation", anime = Anime(1L, "Synthetic"), selectedPoints = listOf(first, second),
                orderedPoints = listOf(first, second), legs = listOf(toFirst, toSecond), mode = TravelMode.WALK,
                objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 770.0, attribution = emptyList(),
            )
        }
    }
}
