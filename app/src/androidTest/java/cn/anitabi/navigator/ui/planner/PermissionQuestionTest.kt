package cn.anitabi.navigator.ui.planner

import android.content.Context
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.ui.Allowing
import cn.anitabi.navigator.ui.LOCATION
import cn.anitabi.navigator.ui.NOTIFICATIONS
import cn.anitabi.navigator.ui.OwnFiles
import cn.anitabi.navigator.ui.Questions
import cn.anitabi.navigator.ui.ROUGH_LOCATION
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.permissionAnswer
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.trips.SavedTripStart
import cn.anitabi.navigator.ui.trips.memoryTourRepository
import cn.anitabi.navigator.ui.trips.rememberSavedTripStart
import cn.anitabi.navigator.ui.trips.syntheticTrip
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * What the user wanted when Android put its question is done once it is answered, also on a page
 * that was made anew in between, as when the phone is turned. Nothing here is asked of the device.
 */
class PermissionQuestionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val restoration = StateRestorationTester(composeRule)
    private val android = Questions()
    private val happened = mutableListOf<String>()
    private var allowed = emptySet<String>()

    @After
    fun forget() = OwnFiles.forget(appContext)

    @Test
    fun theAnswerIsForWhatWasAskedAlsoAfterATurn() {
        lateinit var generate: () -> Unit
        show {
            rememberLocationRequest { isAllowed -> happened += "start here: $isAllowed" }
            generate = rememberLocationRequest { isAllowed -> happened += "generate: $isAllowed" }
        }

        composeRule.runOnIdle { generate() }
        turnThePhone()
        answer(LOCATION)
        assertHappened("generate: true")
    }

    @Test
    fun aSecondTapUnderTheOpenQuestionSaysNothingAndTakesNoAnswerAway() {
        lateinit var generate: () -> Unit
        show { generate = rememberLocationRequest { isAllowed -> happened += "generate: $isAllowed" } }

        composeRule.runOnIdle {
            generate()
            generate()
        }
        assertHappened()
        answer(LOCATION)
        assertHappened("generate: true")
    }

    @Test
    fun guidanceStartsOrSaysWhatItNeedsAfterATurn() {
        lateinit var start: () -> Unit
        show { start = rememberGuidanceStarter("t", onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
        turnThePhone()
        answer(emptySet())
        assertHappened(PermissionCopy.NAV_LOCATION)

        composeRule.runOnIdle { start() }
        turnThePhone()
        answer(LOCATION)
        assertHappened(PermissionCopy.NAV_LOCATION, "started")
    }

    /** Since Android 12 the user may allow a rough position only. */
    @Test
    fun guidanceAsksForTheExactPositionAndStartsWithoutItToo() {
        allowed = ROUGH_LOCATION
        lateinit var start: () -> Unit
        show { start = rememberGuidanceStarter("t", onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
        assertHappened()
        answer(ROUGH_LOCATION)
        assertHappened("started")

        composeRule.runOnIdle { start() }
        assertHappened("started")
        answer(LOCATION)
        assertHappened("started", "started")

        composeRule.runOnIdle { start() }
        assertHappened("started", "started", "started")
    }

    @Test
    fun onlyARouteFromHereAsksForTheExactPositionAndItIsPlannedWithoutItToo() {
        allowed = ROUGH_LOCATION
        lateinit var startHere: () -> Unit
        lateinit var generate: () -> Unit
        show {
            startHere = rememberLocationRequest { isAllowed -> happened += "start here: $isAllowed" }
            generate = rememberLocationRequest(wantsExact = true) { isAllowed -> happened += "generate: $isAllowed" }
        }

        composeRule.runOnIdle { startHere() }
        assertHappened("start here: true")
        composeRule.runOnIdle { generate() }
        assertHappened("start here: true")
        answer(ROUGH_LOCATION)
        assertHappened("start here: true", "generate: true")
    }

    @Test
    fun anAnswerThatFindsNoTripIsLetGo() {
        lateinit var start: () -> Unit
        var page = Page("t")
        show { start = rememberGuidanceStarter(page.tripId, onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
        // The app was ended while the question was open, and its routes with it.
        page = Page(tripId = null)
        turnThePhone()
        answer(emptySet())
        assertHappened()
    }

    /** The planner is on screen long before it has a route, and only then is anything asked for. */
    @Test
    fun aTripThatCameAfterThePageIsGuidedOnceTheQuestionIsAnswered() {
        lateinit var start: () -> Unit
        val page = Page(tripId = null)
        show {
            val trip = page.tripId
            start = rememberGuidanceStarter(trip, onStart = { happened += "started $trip" }, onDenied = { happened += "$trip: $it" })
        }

        composeRule.runOnIdle { page.tripId = "t" }
        composeRule.runOnIdle { start() }
        answer(emptySet())
        assertHappened("t: ${PermissionCopy.NAV_LOCATION}")

        composeRule.runOnIdle { page.tripId = "another one" }
        composeRule.runOnIdle { start() }
        answer(LOCATION)
        assertHappened("t: ${PermissionCopy.NAV_LOCATION}", "started another one")
    }

    @Test
    fun aTripThatCameAfterThePageGoesToTheMapAppOnceTheQuestionsAreAnswered() {
        assumeFalse("This device lets the app show windows already", NavigationControlAvailability.canShowOverlay(appContext))
        lateinit var start: () -> Unit
        val page = Page(tripId = null)
        show {
            val trip = page.tripId
            start = rememberExternalTripStarter(trip, onStart = { happened += "started $trip" }, onDenied = { happened += "$trip: $it" })
        }

        composeRule.runOnIdle { page.tripId = "t" }
        composeRule.runOnIdle { start() }
        answer(LOCATION + NOTIFICATIONS)
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).performClick()
        composeRule.runOnIdle { android.answer(Intent()) }
        assertHappened(if (hasControl) "started t" else "t: ${ExternalMapCopy.NEED_CONTROL}")
    }

    @Test
    fun theFloatingWindowIsStillAskedForAfterATurnAndTheTripStarts() {
        assumeFalse("This device lets the app show windows already", NavigationControlAvailability.canShowOverlay(appContext))
        lateinit var start: () -> Unit
        show { start = rememberExternalTripStarter("t", onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
        turnThePhone()
        answer(LOCATION + NOTIFICATIONS)
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertIsDisplayed()

        turnThePhone()
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertIsDisplayed()
        composeRule.letButtonsSettle()
        // Without the window the notification has to do; whether it can be seen is up to the device.
        composeRule.onNodeWithText(if (hasControl) ExternalMapCopy.OVERLAY_SKIP else CommonCopy.CANCEL).performClick()
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertDoesNotExist()
        assertHappened(*if (hasControl) arrayOf("started") else emptyArray())
    }

    /** The card of the trip leads to the setting for whoever changes their mind. */
    @Test
    fun whoeverIsContentWithTheNotificationIsNotAskedForTheWindowAgain() {
        assumeFalse("This device lets the app show windows already", NavigationControlAvailability.canShowOverlay(appContext))
        assumeTrue("Without a notification only the window is left", hasControl)
        allowed = LOCATION + NOTIFICATIONS
        lateinit var start: () -> Unit
        show { start = rememberExternalTripStarter("t", onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
        composeRule.onNodeWithText(CommonCopy.CANCEL).assertDoesNotExist()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_SKIP).performClick()
        assertHappened("started")

        composeRule.runOnIdle { start() }
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertDoesNotExist()
        assertHappened("started", "started")
    }

    @Test
    fun comingBackFromTheSettingsForTheWindowStartsTheTripAfterATurn() {
        assumeFalse("This device lets the app show windows already", NavigationControlAvailability.canShowOverlay(appContext))
        allowed = LOCATION + NOTIFICATIONS
        lateinit var start: () -> Unit
        show { start = rememberExternalTripStarter("t", onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(SettingsCopy.OPEN_SYSTEM_SETTINGS).performClick()
        turnThePhone()
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertDoesNotExist()
        composeRule.runOnIdle { android.answer(Intent()) }
        assertHappened(if (hasControl) "started" else ExternalMapCopy.NEED_CONTROL)
    }

    @Test
    fun theQuestionForTheWindowGoesWithItsTrip() {
        assumeFalse("This device lets the app show windows already", NavigationControlAvailability.canShowOverlay(appContext))
        allowed = LOCATION + NOTIFICATIONS
        lateinit var start: () -> Unit
        var page = Page("t")
        show { start = rememberExternalTripStarter(page.tripId, onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertIsDisplayed()
        page = Page(tripId = null)
        turnThePhone()
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertDoesNotExist()
        composeRule.runOnIdle { page.tripId = "another one" }
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertDoesNotExist()
        assertHappened()
    }

    @Test
    fun aSavedTripGoesOnThoughThePageHasToFindItAgain() {
        val repository = memoryTourRepository()
        val trip = runBlocking {
            repository.save(syntheticTrip("t"), NavigationProgress("t", state = NavigationState.NAVIGATING))
            checkNotNull(repository.get("t"))
        }
        lateinit var page: SavedTripStart
        show {
            page = rememberSavedTripStart(
                repository, "t",
                onStart = { happened += "began ${it.id}" },
                onResume = { happened += "went on with ${it.plan.id}" },
            )
        }

        composeRule.runOnIdle { page.start(trip) }
        turnThePhone()
        answer(emptySet())
        composeRule.runOnIdle { assertEquals(PermissionCopy.NAV_LOCATION, page.refusal) }
        turnThePhone()
        composeRule.runOnIdle {
            assertEquals("What is missing is still said", PermissionCopy.NAV_LOCATION, page.refusal)
            page.start(trip)
        }

        turnThePhone()
        answer(LOCATION)
        composeRule.waitUntil(LOOK_UP_MILLIS) { happened.isNotEmpty() }
        assertHappened("went on with t")
        composeRule.runOnIdle {
            assertEquals(null, page.refusal)
            page.start(trip)
            assertEquals("With nothing left to ask it goes on at once", 2, happened.size)
        }
    }

    private fun show(content: @Composable () -> Unit) = restoration.setContent {
        AnitabiTheme {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides android,
                LocalContext provides Allowing(OwnFiles(LocalContext.current)) { it in allowed },
                // Whether notifications are asked for depends on the device. Without an activity they are not.
                LocalActivity provides null,
                content = content,
            )
        }
    }

    /** The page goes with all it did not save, and comes back. What Android was asked stays open. */
    private fun turnThePhone() = restoration.emulateSavedInstanceStateRestore()

    /** The user answers the open question; [permissions] are all the app is allowed from then on. */
    private fun answer(permissions: Set<String>) {
        allowed = permissions
        composeRule.runOnIdle { android.answer(permissionAnswer(LOCATION.associateWith { it in permissions })) }
    }

    private fun assertHappened(vararg expected: String) = composeRule.runOnIdle { assertEquals(expected.toList(), happened) }

    private val appContext: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val hasControl: Boolean
        get() = NavigationControlAvailability.hasExternalTripControl(Allowing(appContext) { it in LOCATION + NOTIFICATIONS })

    private class Page(tripId: String?) {
        var tripId by mutableStateOf(tripId)
    }

    private companion object {
        const val LOOK_UP_MILLIS = 5_000L
    }
}
