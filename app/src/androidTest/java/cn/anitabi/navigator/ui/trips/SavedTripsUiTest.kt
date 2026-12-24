package cn.anitabi.navigator.ui.trips

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.SyntheticDiscoveryFixture
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TripRecord
import cn.anitabi.navigator.ui.InWindow
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.home.MapHomeScreen
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 我的行程 and the page of one trip, with synthetic trips and no map. */
class SavedTripsUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val restoration = StateRestorationTester(composeRule)
    private val repository = memoryTourRepository()
    private var deleted = 0
    private var backs = 0
    private var again: SavedTour? = null
    private var replanned: SavedTour? = null
    private var settingsOpened = 0
    private var refusal by mutableStateOf<String?>(null)

    /** The whole window of another phone, in the largest text. Null shows the page as the test device does. */
    private var window by mutableStateOf<DpSize?>(null)

    @Test
    fun aTripIsDeletedOnlyAfterTheQuestionIsAnswered() {
        val answer = CompletableDeferred<Boolean>()
        show(syntheticTripRecord(), onDelete = { deleted++; answer.await() })

        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performClick()
        composeRule.onNodeWithText(SavedTripCopy.DELETE_TITLE).assertIsDisplayed()
        confirm(CommonCopy.CANCEL)
        composeRule.runOnIdle { assertEquals(0, deleted) }

        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performClick()
        confirm(CommonCopy.DELETE)
        composeRule.runOnIdle { assertEquals(1, deleted); assertEquals("The page stays until the trip is gone", 0, backs) }
        answer.complete(true)
        composeRule.waitUntil(5_000) { backs > 0 }
        composeRule.runOnIdle { assertEquals(1, backs) }
    }

    /** "删除" of the question comes up right under the "删除" that asks. */
    @Test
    fun theSecondOfTwoQuickTapsDoesNotAnswerTheQuestion() {
        show(syntheticTripRecord(), onDelete = { deleted++; true })

        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performClick()
        answer(CommonCopy.DELETE).performClick()
        composeRule.onNodeWithText(SavedTripCopy.DELETE_TITLE).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, deleted) }

        confirm(CommonCopy.DELETE)
        composeRule.onNodeWithText(SavedTripCopy.DELETE_TITLE).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, deleted) }
    }

    @Test
    fun aTripThatCouldNotBeDeletedStaysOnScreenWithTheReason() {
        show(syntheticTripRecord(), onDelete = { error("Synthetic storage failure") })

        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performClick()
        confirm(CommonCopy.DELETE)
        composeRule.onNodeWithText(SavedTripCopy.DELETE_FAILED).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).assertIsEnabled()
        composeRule.runOnIdle { assertEquals(0, backs) }
    }

    @Test
    fun theTripUnderWayOffersNoDeletion() {
        show(syntheticTripRecord(NavigationState.DWELLING), runningTourId = TRIP)

        composeRule.onNodeWithText(SavedTripCopy.CONTINUE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).assertDoesNotExist()
    }

    @Test
    fun thePageFollowsTheTripWhileItIsOpen() {
        val underWay = syntheticTripRecord(NavigationState.DWELLING)
        show(underWay)
        composeRule.onNodeWithText(SavedTripCopy.CONTINUE).assertIsDisplayed()

        runBlocking { repository.save(underWay.plan, underWay.progress?.copy(state = NavigationState.COMPLETED)) }
        composeRule.onNodeWithText(SavedTripCopy.AGAIN).assertIsDisplayed()
        composeRule.onNodeWithText(SavedTripCopy.CONTINUE).assertDoesNotExist()
    }

    @Test
    fun placesChosenAtHomeAreNotReplacedWithoutAsking() {
        show(syntheticTripRecord(), placesAtStake = 3)

        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SavedTripCopy.REPLAN).performClick()
        composeRule.onNodeWithText(SavedTripCopy.replaceBody(3)).assertIsDisplayed()
        confirm(CommonCopy.CANCEL)
        composeRule.runOnIdle { assertEquals(null, replanned) }

        composeRule.onNodeWithText(SavedTripCopy.REPLAN).performClick()
        confirm(SavedTripCopy.REPLACE)
        composeRule.runOnIdle { assertEquals(TRIP, replanned?.storedTour?.id) }
    }

    @Test
    fun theQuestionAboutPlacesChosenAtHomeStaysWhenThePhoneIsTurned() {
        show(syntheticTripRecord(), placesAtStake = 3)
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SavedTripCopy.REPLAN).performClick()

        restoration.emulateSavedInstanceStateRestore()
        confirm(SavedTripCopy.REPLACE)
        composeRule.runOnIdle { assertEquals(TRIP, replanned?.storedTour?.id) }
    }

    @Test
    fun aFinishedTripIsWalkedAgainAndNotPlannedOver() {
        show(syntheticTripRecord(NavigationState.COMPLETED))

        composeRule.onNodeWithText(TripsCopy.FINISHED, substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(SavedTripCopy.REPLAN).assertDoesNotExist()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SavedTripCopy.AGAIN).performClick()
        composeRule.runOnIdle { assertEquals(TRIP, again?.storedTour?.id); assertEquals(null, replanned) }
    }

    @Test
    fun aRefusedPermissionIsExplainedNextToTheButton() {
        show(syntheticTripRecord(NavigationState.DWELLING), refusal = "Synthetic refusal")

        composeRule.onNodeWithText("Synthetic refusal").assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).performClick()
        composeRule.runOnIdle { assertEquals(1, settingsOpened) }
        composeRule.onNodeWithText(SavedTripCopy.CONTINUE).assertIsEnabled()
    }

    @Test
    fun aTripThatCouldNotBePlannedSaysSoNextToTheButton() {
        show(syntheticTripRecord(), planFailure = SavedTripCopy.CANNOT_PLAN)

        composeRule.onNodeWithText(SavedTripCopy.CANNOT_PLAN).assertIsDisplayed()
        composeRule.onNodeWithText(SavedTripCopy.REPLAN).assertIsEnabled()
    }

    /** The map of the page draws the way for as long as the app has it, and nothing else on the page says whose it is. */
    @Test
    fun aWayOnTheMapSaysWhereItComesFrom() {
        val trip = stoppedTrip()
        show(trip.copy(plan = trip.plan.withAWay()))

        composeRule.onNodeWithText(NavigationCopy.SOURCE_GOOGLE).performScrollTo().assertAllInSight()
    }

    @Test
    fun aTripWithoutAWayNamesNobodyForIt() {
        show(stoppedTrip())

        composeRule.onNodeWithText(LAST_PLACE).assertExists()
        composeRule.onNodeWithText(NavigationCopy.SOURCE_GOOGLE).assertDoesNotExist()
    }

    @Test
    fun onItsSideInTheLargestTextThePageShowsItsPlacesAndItsButtons() {
        show(stoppedTrip(), window = ON_ITS_SIDE)

        listOf(FIRST_PLACE, SavedTripCopy.CONTINUE, LAST_PLACE, SavedTripCopy.REPLAN).forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertAllInSight()
        }
        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performScrollTo().assertAllInSight()
    }

    @Test
    fun inHalfAScreenInTheLargestTextThePageShowsItsPlacesAndItsButtons() {
        show(stoppedTrip(), window = DpSize(360.dp, 370.dp))

        listOf(SavedTripCopy.REPLAN, SavedTripCopy.CONTINUE).forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertAllInSight()
        }
        listOf(FIRST_PLACE, LAST_PLACE).forEach { text -> composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed() }
        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun onASmallPhoneInTheLargestTextAReasonPushesNoButtonOffTheCard() {
        show(stoppedTrip(), refusal = "Synthetic refusal", window = DpSize(360.dp, 640.dp))

        listOf("Synthetic refusal", SettingsCopy.OPEN_SYSTEM_SETTINGS, SavedTripCopy.REPLAN, SavedTripCopy.CONTINUE, LAST_PLACE).forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertAllInSight()
        }
    }

    /** Nobody finds the reason at the end of a list. */
    @Test
    fun inALowWindowTheReasonStandsAboveTheButtonItIsAbout() {
        show(stoppedTrip(), runningTourId = "another-trip", window = ON_ITS_SIDE)

        val reason = composeRule.onNodeWithText(SavedTripCopy.ANOTHER_RUNNING).performScrollTo().assertAllInSight()
        val button = composeRule.onNodeWithText(SavedTripCopy.CONTINUE)
        assertTrue(reason.fetchSemanticsNode().positionInRoot.y < button.fetchSemanticsNode().positionInRoot.y)
    }

    @Test
    fun inALowWindowAReasonThatComesUpIsScrolledTo() {
        show(stoppedTrip(), window = ON_ITS_SIDE)
        composeRule.onNodeWithText(LAST_PLACE).performScrollTo()

        composeRule.runOnIdle { refusal = "Synthetic refusal" }
        composeRule.onNodeWithText("Synthetic refusal").assertAllInSight()
    }

    /** Upright there is room for the buttons at the foot of the card, and on its side they are part of the list. */
    @Test
    fun theQuestionsStayWhenAPhoneInTheLargestTextIsTurned() {
        show(stoppedTrip(), placesAtStake = 3, window = UPRIGHT, onDelete = { deleted++; false })
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SavedTripCopy.REPLAN).performClick()

        turnTo(ON_ITS_SIDE)
        confirm(SavedTripCopy.REPLACE)
        composeRule.runOnIdle { assertEquals(TRIP, replanned?.storedTour?.id) }

        composeRule.onNodeWithTag(TestTags.TRIP_DELETE).performScrollTo().performClick()
        turnTo(UPRIGHT)
        confirm(CommonCopy.DELETE)
        composeRule.runOnIdle { assertEquals(1, deleted) }
    }

    @Test
    fun theListSaysWhatItCouldNotShowAndTriesAgainOnRequest() {
        var retries = 0
        var saved by mutableStateOf(
            SavedTripsState(trips = listOf(TripRecord(syntheticTripRecord(), 0L)), unreadable = 2, loaded = true),
        )
        composeRule.setContent {
            AnitabiTheme {
                MapHomeScreen(
                    ui = HomeUi(
                        discovery = DiscoveryUiState().let { it.copy(panel = it.panel.open(DiscoveryPanel.Trips)) },
                        saved = saved,
                    ),
                    actions = HomeActions(onRetrySavedTrips = { retries++ }),
                    mapContent = { Box(it) },
                )
            }
        }
        composeRule.onNodeWithText(TripsCopy.READY, substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(TripsCopy.unreadable(2)).assertIsDisplayed()

        composeRule.runOnIdle { saved = SavedTripsState(failed = true, loaded = true) }
        composeRule.onNodeWithText(TripsCopy.FAILED).assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(CommonCopy.RETRY).performClick()
        composeRule.runOnIdle { assertEquals(1, retries) }
    }

    /** The list comes up where the entry of the menu was, and the second of two quick taps on that falls on a trip. */
    @Test
    fun theListOpensNoTripInItsFirstMoment() {
        val trip = syntheticTripRecord()
        val opened = mutableListOf<String>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AnitabiTheme {
                MapHomeScreen(
                    ui = HomeUi(
                        discovery = DiscoveryUiState().let { it.copy(panel = it.panel.open(DiscoveryPanel.Trips)) },
                        saved = SavedTripsState(trips = listOf(TripRecord(trip, 0L)), loaded = true),
                    ),
                    actions = HomeActions(onSavedTrip = { opened += it }),
                    mapContent = { Box(it) },
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText(TripsCopy.READY, substring = true).performClick()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.runOnIdle { assertEquals(emptyList<String>(), opened) }

        composeRule.onNodeWithText(TripsCopy.READY, substring = true).performClick()
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.runOnIdle { assertEquals(listOf(trip.storedTour.id), opened) }
    }

    private fun show(
        trip: SavedTour,
        runningTourId: String? = null,
        placesAtStake: Int = 0,
        refusal: String? = null,
        planFailure: String? = null,
        window: DpSize? = null,
        onDelete: suspend (SavedTour) -> Boolean = { error("Unexpected deletion") },
    ) {
        this.refusal = refusal
        this.window = window
        runBlocking { repository.save(trip.plan, trip.progress) }
        restoration.setContent {
            Page {
                SavedTripRoute(
                    repository, trip.storedTour.id,
                    SavedTripActions(
                        onBack = { backs++ }, onReplan = { replanned = it }, onAgain = { again = it },
                        onDelete = onDelete, onOpenSettings = { settingsOpened++ },
                    ),
                    runningTourId = runningTourId, placesAtStake = { placesAtStake }, refusal = this.refusal,
                    planFailure = planFailure,
                    map = { _, _ -> },
                )
            }
        }
    }

    @Composable
    private fun Page(content: @Composable () -> Unit) {
        val size = window
        if (size == null) AnitabiTheme(content = content) else InWindow(size.width, size.height, LARGEST_TEXT, content)
    }

    /** Turning the phone makes the page anew. */
    private fun turnTo(size: DpSize) {
        composeRule.runOnIdle { window = size }
        restoration.emulateSavedInstanceStateRestore()
    }

    /** No edge of the card or of the window cuts anything off it. */
    private fun SemanticsNodeInteraction.assertAllInSight(): SemanticsNodeInteraction = apply {
        val node = fetchSemanticsNode()
        assertEquals("Cut off", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    private fun answer(words: String) = composeRule.onNode(hasText(words) and hasAnyAncestor(isDialog()))

    /** Gives an answer once the question has been there long enough to be read. */
    private fun confirm(words: String) {
        composeRule.letButtonsSettle()
        answer(words).performClick()
    }

    private fun TourPlan.withAWay() = copy(
        legs = orderedPoints.zipWithNext { from, to ->
            TourLeg(
                from = from.coordinate, to = to.coordinate, mode = mode, geometry = listOf(from.coordinate, to.coordinate),
                steps = emptyList(), distanceMeters = 100.0, durationSeconds = 90.0, source = "synthetic",
                destinationPointId = to.id,
            )
        },
    )

    /** It can go on where it was, and be planned anew: two buttons. */
    private fun stoppedTrip() = syntheticTripRecord(hasSetOut = true)

    private fun syntheticTripRecord(
        state: NavigationState = NavigationState.PLANNED,
        hasSetOut: Boolean = state != NavigationState.PLANNED,
    ): SavedTour = runBlocking {
        val plan = syntheticTrip(TRIP)
        val reached = if (hasSetOut) setOf(plan.orderedPoints.first().id) else emptySet()
        val repository = memoryTourRepository()
        repository.save(plan, NavigationProgress(TRIP, completedPointIds = reached, state = state))
        requireNotNull(repository.get(TRIP))
    }

    private companion object {
        const val TRIP = "synthetic-trip"
        const val LARGEST_TEXT = 2f
        val UPRIGHT = DpSize(360.dp, 780.dp)
        val ON_ITS_SIDE = DpSize(760.dp, 360.dp)

        /** In the order of [syntheticTrip]. */
        const val FIRST_PLACE = SyntheticDiscoveryFixture.SECOND_POINT_NAME
        const val LAST_PLACE = SyntheticDiscoveryFixture.FIRST_POINT_NAME
    }
}
