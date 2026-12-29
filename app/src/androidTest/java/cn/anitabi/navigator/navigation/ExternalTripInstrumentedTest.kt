package cn.anitabi.navigator.navigation

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.MainActivity
import cn.anitabi.navigator.TEST_REGION_DATA_VERSION
import cn.anitabi.navigator.TestAnitabiApplication
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.StoredRoutingError
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.design.SECOND_TAP_MILLIS
import java.io.FileInputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Trips that a map app guides, and what both ways to guide have in common, with the real services and the real storage. No map app is opened. */
@RunWith(AndroidJUnit4::class)
class ExternalTripInstrumentedTest {
    private val application: TestAnitabiApplication
        get() = ApplicationProvider.getApplicationContext()
    private val repository get() = application.container.tourRepository

    @Before
    fun letTheAppGuide() {
        val permissions = listOfNotNull(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU },
        )
        permissions.forEach { shell("pm grant ${application.packageName} $it") }
        application.container.appSettingsStore.markOnboardingComplete()
        stopEverything()
    }

    @After
    fun stopEverything() {
        application.useSyntheticRegionPolicy()
        listOf(NavigationService::class.java, ExternalNavigationService::class.java).forEach { application.stopService(Intent(application, it)) }
        ActiveNavigationStore.clear(application)
        NavigationRuntime.set(NavigationRuntimeState())
        NavigationRestoreReceiver.cancelRestoreEntry(application)
        runBlocking { listOf(OWN_TRIP, MAP_APP_TRIP).forEach { repository.clearRuntimeProgress(it); repository.delete(it) } }
    }

    /** The app would offer it at every start for ever, as nothing can guide it and it cannot be deleted while it is under way. */
    @Test
    fun aTripWhosePlacesHaveNoMapAnyMoreCanBeEnded() = runBlocking {
        repository.save(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS), underWay(MAP_APP_TRIP))
        ActiveNavigationStore.set(application, MAP_APP_TRIP)
        application.useMissingRegionData()
        assertEquals(StoredRoutingError.REGION_UNRESOLVED, repository.get(MAP_APP_TRIP)?.routingError)

        val answers = mutableListOf<HandoffResult>()
        application.startService(handOff(HandoffMode.END, MAP_APP_TRIP, answers))
        await("nobody answered") { answers.isNotEmpty() }

        assertEquals(listOf<HandoffResult>(HandoffResult.Done(isTripOver = false)), answers)
        assertEquals(NavigationState.PLANNED, repository.get(MAP_APP_TRIP)?.progress?.state)
        assertNull(ActiveNavigationStore.get(application))
        assertFalse(NavigationRuntime.state.value.isInHand)
        await("a notification is left") { notifications() == 0 }
    }

    @Test
    fun nextWaitsForTheChosenMapAndCannotAdvanceTwice() = runBlocking {
        val progress = underWay(MAP_APP_TRIP).copy(
            completedPointIds = setOf(START, "stop-a"),
            state = NavigationState.DWELLING,
            dwellingUntilEpochMillis = System.currentTimeMillis() + 120_000L,
        )
        repository.save(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.CHOOSE), progress)
        ActiveNavigationStore.set(application, MAP_APP_TRIP)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            await("external trip did not resume") { isGuided(MAP_APP_TRIP) }
            suspend fun ask(request: HandoffRequest): HandoffResult {
                val answers = java.util.concurrent.CopyOnWriteArrayList<HandoffResult>()
                application.startService(handOff(request, answers))
                await("no reply for the map chooser") { answers.isNotEmpty() }
                return answers.single()
            }
            val request = HandoffRequest(HandoffMode.NEXT, MAP_APP_TRIP, legIndex = 0)
            val preview = ask(request) as HandoffResult.Open
            assertEquals(0, preview.legIndex)
            assertEquals(plan(MAP_APP_TRIP).legs.last().to, preview.target.destination)
            // Cancelling (or finding no suitable app) sends no approval. A fresh tap previews the same leg.
            assertEquals(preview, ask(request))
            val changed = request.copy(approvedTarget = preview.target.copy(name = "different stop"))
            assertTrue(ask(changed) is HandoffResult.Failed)
            assertEquals(0, repository.get(MAP_APP_TRIP)?.progress?.legIndex)

            val chosen = request.copy(approvedTarget = preview.target)
            val opened = ask(chosen) as HandoffResult.Open
            assertEquals(preview.copy(legIndex = 1), opened)
            assertTrue(ask(chosen) is HandoffResult.Failed)
            // A disappearing app after selection must reopen this leg, even on the final segment.
            val retry = HandoffRequest(HandoffMode.OPEN, MAP_APP_TRIP, legIndex = 1, approvedTarget = opened.target)
            assertEquals(opened, ask(retry))
            val kept = requireNotNull(repository.get(MAP_APP_TRIP)?.progress)
            assertEquals(1, kept.legIndex)
            assertEquals(progress.completedPointIds, kept.completedPointIds)
            assertEquals(NavigationState.NAVIGATING, kept.state)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun theTripThatOneInAMapAppTakesOverFromIsPutAway() = runBlocking {
        repository.save(plan(OWN_TRIP), underWay(OWN_TRIP))
        repository.save(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS))
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            await("the first trip did not go on") { isGuided(OWN_TRIP) }
            application.stopService(Intent(application, NavigationService::class.java))
            ContextCompat.startForegroundService(
                application,
                ExternalNavigationService.intent(application, ExternalNavigationService.ACTION_START, MAP_APP_TRIP),
            )
            await("the trip in the map app did not begin") { isGuided(MAP_APP_TRIP) }

            val putAway = repository.get(OWN_TRIP)?.progress
            assertEquals(NavigationState.PLANNED, putAway?.state)
            assertEquals(setOf(START), putAway?.completedPointIds)
            assertEquals(NavigationState.NAVIGATING, repository.get(MAP_APP_TRIP)?.progress?.state)
            // It is noted once the window over the map app is up, which takes a slow emulator a moment.
            await("the app would come back to the first trip") { ActiveNavigationStore.get(application) == MAP_APP_TRIP }
        } finally {
            scenario.close()
        }
    }

    /** Nothing but the services keep the rule for a step in a notification: the app itself is asked for none of this. */
    @Test
    fun aTripBegunByItsNotificationStopsTheOneTheAppGuides() = runBlocking {
        repository.save(plan(OWN_TRIP), underWay(OWN_TRIP))
        repository.save(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS))
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            await("the first trip did not go on") { isGuided(OWN_TRIP) }
            application.startService(handOff(HandoffMode.OPEN, MAP_APP_TRIP, mutableListOf()))
            await("the trip in the map app did not begin") { isGuided(MAP_APP_TRIP) }

            // Each service shows its trip once a second for as long as it runs.
            repeat(30) {
                delay(100L)
                assertTrue("the first trip is still guided", isGuided(MAP_APP_TRIP))
            }
            assertEquals(NavigationState.PLANNED, repository.get(OWN_TRIP)?.progress?.state)
            await("the first trip still has a notification") { notifications() == 1 }
        } finally {
            scenario.close()
        }
    }

    /** The notification is all there is of a paused trip outside the app. It has to say what is missing, and be there to try again. */
    @Test
    fun aPausedTripThatCannotGoOnYetKeepsItsNotification() = runBlocking {
        assumeTrue("No command turns the location off here", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val paused = underWay(MAP_APP_TRIP).copy(isPaused = true, pausedAtEpochMillis = System.currentTimeMillis())
        repository.save(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS), paused)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            await("the paused trip is not shown") { NavigationRuntime.state.value.progress?.isPaused == true }
            shell("cmd location set-location-enabled false")
            application.startService(ExternalNavigationService.intent(application, ExternalNavigationService.ACTION_RESUME, MAP_APP_TRIP))
            val reason = navigationFailureMessage(LocationServicesDisabledException())
            await("nothing says what is missing") { NavigationRuntime.state.value.errorMessage == reason }

            // A service with nothing left to do goes with its notification, after a last sentence.
            delay(2_000L)
            val left = checkNotNull(tripNotification()) { "the notification is gone" }
            assertEquals(reason, left.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            // Opened it shows the whole sentence, and never its age: it was put up when the trip began.
            assertEquals(reason, left.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
            assertFalse(left.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
            assertEquals(listOf(ExternalMapCopy.RESUME, ExternalMapCopy.END), left.actions.map { it.title.toString() })
            assertEquals(true, repository.get(MAP_APP_TRIP)?.progress?.isPaused)

            shell("cmd location set-location-enabled true")
            application.startService(ExternalNavigationService.intent(application, ExternalNavigationService.ACTION_RESUME, MAP_APP_TRIP))
            await("the trip did not go on") { isGuided(MAP_APP_TRIP) }
            assertEquals(false, repository.get(MAP_APP_TRIP)?.progress?.isPaused)
        } finally {
            shell("cmd location set-location-enabled true")
            scenario.close()
        }
    }

    /** With the location off the trip goes on by taps, but it cannot begin again with other places. */
    @Test
    fun aTripThatStopsOverAChangeToItsLaterPlacesSaysWhy() = runBlocking {
        assumeTrue("No command turns the location off here", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val planned = plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS)
        repository.save(planned)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            ContextCompat.startForegroundService(
                application,
                ExternalNavigationService.intent(application, ExternalNavigationService.ACTION_START, MAP_APP_TRIP),
            )
            await("the trip did not begin") { isGuided(MAP_APP_TRIP) }
            shell("cmd location set-location-enabled false")
            val shorter = planned.copy(orderedPoints = planned.orderedPoints.dropLast(1), legs = planned.legs.dropLast(1))
            val progress = checkNotNull(repository.get(MAP_APP_TRIP)?.progress)
            assertTrue(repository.saveActiveEditIfCurrent(planned, progress, shorter, progress))

            assertEquals(TourReloadResult.FAILED, ServiceGuidance(application).reload(shorter))

            val state = NavigationRuntime.state.value
            assertFalse(state.isRunning)
            assertEquals(navigationFailureMessage(LocationServicesDisabledException()), state.errorMessage)
            assertEquals("the card has to lead to the switch", TripNeed.LOCATION_SWITCH, state.needs)
        } finally {
            shell("cmd location set-location-enabled true")
            scenario.close()
        }
    }

    /** Android starts the service again by itself after it had ended the app. The user is in another app then. */
    @Test
    fun aTripInAMapAppThatAndroidCannotTakeUpAgainLeavesAWayBack() =
        leavesAWayBack(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS), Intent(application, ExternalNavigationService::class.java))

    @Test
    fun aTripOfTheAppThatAndroidCannotTakeUpAgainLeavesAWayBack() = leavesAWayBack(plan(OWN_TRIP), Intent(application, NavigationService::class.java))

    /** The app was opened and goes on with the trip, but the phone is in a pocket before the position or the route is there. */
    @Test
    fun aTripThatCannotGoOnWhileNobodyLooksLeavesAWayBack() = leavesAWayBack(
        plan(OWN_TRIP),
        Intent(application, NavigationService::class.java).setAction(NavigationService.ACTION_START).putExtra(NavigationService.EXTRA_TOUR_ID, OWN_TRIP),
    )

    /** The way back into a trip was offered after a restart of the phone. The page says why it does not go on. */
    @Test
    fun aTripPutAwayInFrontOfTheUserIsNoLongerOfferedByItsNotification() = runBlocking {
        assumeTrue("No command turns the location off here", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        repository.save(plan(OWN_TRIP), underWay(OWN_TRIP))
        ActiveNavigationStore.set(application, OWN_TRIP)
        NavigationRestoreReceiver.offerWayBack(application)
        await("nothing leads back into the trip") { notification(NavigationRestoreReceiver.RESTORE_NOTIFICATION_ID) != null }
        try {
            shell("cmd location set-location-enabled false")
            ActivityScenario.launch(MainActivity::class.java).use {
                await("the trip was not put away") { repository.get(OWN_TRIP)?.progress?.state == NavigationState.PLANNED }
                await("a notification still offers to go on with it") { notifications() == 0 }
                assertNull(ActiveNavigationStore.get(application))
            }
        } finally {
            shell("cmd location set-location-enabled true")
        }
    }

    /** The buttons close up when the first of them goes, and the one that ends the trip comes to lie under the finger. */
    @Test
    fun theSecondOfTwoQuickTapsOnGoOnInTheNotificationDoesNotEndTheTrip() = runBlocking {
        val stay = underWay(OWN_TRIP).copy(
            completedPointIds = setOf(START, "stop-a"),
            state = NavigationState.DWELLING,
            dwellingUntilEpochMillis = System.currentTimeMillis() + 600_000L,
        )
        repository.save(plan(OWN_TRIP).copy(dwellMinutes = 10), stay)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("the stay is not in the notification") { notification(NavigationService.NOTIFICATION_ID)?.actions?.size == 2 }
            // Its buttons have just come up, and nobody finds the right one so soon.
            delay(SECOND_TAP_MILLIS)
            val (goOn, end) = checkNotNull(notification(NavigationService.NOTIFICATION_ID)).actions
            goOn.actionIntent.send()
            end.actionIntent.send()
            await("the trip did not go on") { NavigationRuntime.state.value.progress?.state != NavigationState.DWELLING }
            delay(1_000L)
            assertTrue("the second tap has ended the trip", isGuided(OWN_TRIP))

            end.actionIntent.send()
            await("the trip did not end") { !isGuided(OWN_TRIP) }
        }
    }

    /** Paused near a place there is no step to take. Going on brings it back, and the second tap must not count the place. */
    @Test
    fun theSecondOfTwoQuickTapsOnGoOnWithAMapAppChangesNothing() = runBlocking {
        val atPlace = underWay(MAP_APP_TRIP).copy(state = NavigationState.ARRIVING)
        val pausedButtons = listOf(ExternalMapCopy.RESUME, ExternalMapCopy.END)
        val underWayButtons = listOf(ExternalMapCopy.PAUSE, ExternalMapCopy.END, ExternalMapCopy.CONFIRM_ARRIVAL)
        repository.save(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS), atPlace)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("the trip is not in the notification") { tripButtons() == underWayButtons }
            delay(SECOND_TAP_MILLIS)
            pressFirstTripButton()
            // On a busy emulator the second tap can come too late to be one. It pauses the trip then, as a tap of its own does.
            val changedNothing = (1..TRIES_OF_A_QUICK_TAP).any {
                await("the trip is not paused") { tripButtons() == pausedButtons }
                delay(SECOND_TAP_MILLIS)
                pressFirstTripButton()
                await("the trip did not go on", lookEveryMillis = 10L) { tripButtons() == underWayButtons }
                pressFirstTripButton()
                delay(1_000L)
                isGuided(MAP_APP_TRIP)
            }
            assertTrue("the second tap has stopped the trip again", changedNothing)
            assertEquals("the second tap has counted the place", setOf(START), repository.get(MAP_APP_TRIP)?.progress?.completedPointIds)

            pressFirstTripButton()
            await("a tap of its own does not pause the trip") { repository.get(MAP_APP_TRIP)?.progress?.isPaused == true }
        }
    }

    private fun tripButtons(): List<String> = tripNotification()?.actions?.map { it.title.toString() }.orEmpty()

    private fun pressFirstTripButton() = checkNotNull(tripNotification()).actions.first().actionIntent.send()

    private fun leavesAWayBack(plan: TourPlan, start: Intent) = runBlocking {
        assumeTrue("No command turns the location off here", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        repository.save(plan, underWay(plan.id))
        ActiveNavigationStore.set(application, plan.id)
        try {
            shell("cmd location set-location-enabled false")
            application.startService(start)
            await("nothing leads back into the trip") { notification(NavigationRestoreReceiver.RESTORE_NOTIFICATION_ID) != null }

            await("the notification of a trip that nobody follows is left") { notifications() == 1 }
            assertEquals("the app goes on with it once it is opened", NavigationState.NAVIGATING, repository.get(plan.id)?.progress?.state)
            assertEquals(plan.id, ActiveNavigationStore.get(application))
        } finally {
            shell("cmd location set-location-enabled true")
        }
    }

    private fun isGuided(tourId: String): Boolean = NavigationRuntime.state.value.let { it.plan?.id == tourId && it.isRunning }

    private fun handOff(mode: HandoffMode, tourId: String, answers: MutableList<HandoffResult>): Intent =
        handOff(HandoffRequest(mode, tourId, legIndex = null), answers)

    private fun handOff(request: HandoffRequest, answers: MutableList<HandoffResult>): Intent {
        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                answers += HandoffReply.read(resultCode, resultData, unknownMessage = "")
            }
        }
        return request.writeTo(
            ExternalNavigationService.intent(application, ExternalNavigationService.ACTION_HAND_OFF, requireNotNull(request.tourId)),
        )
            .putExtra(NavigationService.EXTRA_RESULT_RECEIVER, receiver)
    }

    /** Android puts a summary of its own over two notifications of an app, and can leave it over the last one. */
    private fun notifications(): Int =
        notificationManager.activeNotifications.count { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

    private fun tripNotification(): Notification? = notification(ExternalNavigationService.NOTIFICATION_ID)

    private fun notification(id: Int): Notification? = notificationManager.activeNotifications.firstOrNull { it.id == id }?.notification

    private val notificationManager get() = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private suspend fun await(message: String, lookEveryMillis: Long = 100L, condition: suspend () -> Boolean) {
        withTimeoutOrNull(AWAIT_MILLIS) {
            while (!condition()) delay(lookEveryMillis)
        } ?: throw AssertionError(message)
    }

    private fun shell(command: String): String = InstrumentationRegistry.getInstrumentation().uiAutomation
        .executeShellCommand(command)
        .use { FileInputStream(it.fileDescriptor).bufferedReader().readText() }

    private fun underWay(tourId: String) =
        NavigationProgress(tourId = tourId, completedPointIds = setOf(START), state = NavigationState.NAVIGATING)

    private fun plan(id: String): TourPlan {
        val points = listOf(START, "stop-a", "stop-b").mapIndexed { index, name ->
            PilgrimagePoint(id = name, name = "Synthetic $name", coordinate = GeoPoint(0.01 * index, 0.01 * index))
        }
        val legs = points.zipWithNext { from, to ->
            TourLeg(
                from = from.coordinate,
                to = to.coordinate,
                mode = TravelMode.WALK,
                geometry = listOf(from.coordinate, to.coordinate),
                steps = listOf(RouteStep("Continue to ${to.name}", 1_500.0, 1_200.0, to.coordinate)),
                distanceMeters = 1_500.0,
                durationSeconds = 1_200.0,
                source = "Synthetic",
                destinationPointId = to.id,
            )
        }
        return TourPlan(
            id = id,
            anime = Anime(subjectId = 1L, name = "Synthetic work"),
            selectedPoints = points,
            orderedPoints = points,
            legs = legs,
            mode = TravelMode.WALK,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 2_400.0,
            attribution = listOf("Synthetic"),
            dwellMinutes = 0,
            initialStart = points.first().coordinate,
            regionDataVersion = TEST_REGION_DATA_VERSION,
        )
    }

    private companion object {
        const val OWN_TRIP = "synthetic-own-trip"
        const val MAP_APP_TRIP = "synthetic-map-app-trip"
        const val START = "start"
        const val AWAIT_MILLIS = 30_000L
        const val TRIES_OF_A_QUICK_TAP = 5
    }
}
