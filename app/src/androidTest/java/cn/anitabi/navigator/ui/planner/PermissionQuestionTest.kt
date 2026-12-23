package cn.anitabi.navigator.ui.planner

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions.Companion.EXTRA_PERMISSIONS
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions.Companion.EXTRA_PERMISSION_GRANT_RESULTS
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
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.trips.SavedTripStart
import cn.anitabi.navigator.ui.trips.memoryTourRepository
import cn.anitabi.navigator.ui.trips.rememberSavedTripStart
import cn.anitabi.navigator.ui.trips.syntheticTrip
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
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
        // Without the window the notification has to do; whether it can be seen is up to the device.
        composeRule.onNodeWithText(if (hasControl) ExternalMapCopy.OVERLAY_SKIP else CommonCopy.CANCEL).performClick()
        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_TITLE).assertDoesNotExist()
        assertHappened(*if (hasControl) arrayOf("started") else emptyArray())
    }

    @Test
    fun comingBackFromTheSettingsForTheWindowStartsTheTripAfterATurn() {
        assumeFalse("This device lets the app show windows already", NavigationControlAvailability.canShowOverlay(appContext))
        allowed = LOCATION + NOTIFICATIONS
        lateinit var start: () -> Unit
        show { start = rememberExternalTripStarter("t", onStart = { happened += "started" }, onDenied = { happened += it }) }

        composeRule.runOnIdle { start() }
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
                onResume = { happened += "went on with ${it.id}" },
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
                LocalContext provides Allowing(LocalContext.current) { it in allowed },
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

    /** The app with just the permissions the test gives it. */
    private class Allowing(base: Context, private val isAllowed: (String) -> Boolean) : ContextWrapper(base) {
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (isAllowed(permission)) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    /**
     * Stands in for Android: one question is open at a time, and stays open until it is answered.
     * One put meanwhile is answered with nothing at once, as `Activity.requestPermissions` does.
     */
    private class Questions : ActivityResultRegistryOwner {
        private var open: Int? = null

        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (open == null) open = requestCode else dispatchResult(requestCode, Activity.RESULT_OK, permissionAnswer(emptyMap()))
            }
        }

        fun answer(data: Intent) {
            val question = checkNotNull(open) { "Nothing was asked" }
            open = null
            activityResultRegistry.dispatchResult(question, Activity.RESULT_OK, data)
        }
    }

    private companion object {
        val LOCATION = setOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val NOTIFICATIONS = setOf(Manifest.permission.POST_NOTIFICATIONS)
        const val LOOK_UP_MILLIS = 5_000L

        /** The answer in the form in which the activity passes it on. */
        fun permissionAnswer(isGranted: Map<String, Boolean>): Intent = Intent()
            .putExtra(EXTRA_PERMISSIONS, isGranted.keys.toTypedArray())
            .putExtra(
                EXTRA_PERMISSION_GRANT_RESULTS,
                isGranted.values.map { if (it) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED }.toIntArray(),
            )
    }
}
