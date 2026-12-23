package cn.anitabi.navigator.navigation

import android.Manifest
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
import java.io.FileInputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Trips that a map app guides, with the real service and the real storage. No map app is opened. */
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
        runBlocking { listOf(OWN_TRIP, MAP_APP_TRIP).forEach { repository.clearRuntimeProgress(it); repository.delete(it) } }
    }

    /** The app would offer it at every start for ever, as nothing can guide it and it cannot be deleted while it is under way. */
    @Test
    fun aTripWhosePlacesHaveNoMapAnyMoreCanBeEnded() = runBlocking {
        repository.save(plan(MAP_APP_TRIP).copy(externalMap = ExternalMapApp.GOOGLE_MAPS), underWay(MAP_APP_TRIP))
        ActiveNavigationStore.set(application, MAP_APP_TRIP)
        application.useProductionRegionPolicy()
        assertEquals(StoredRoutingError.REGION_UNRESOLVED, repository.get(MAP_APP_TRIP)?.routingError)

        val answers = mutableListOf<HandoffResult>()
        application.startService(end(MAP_APP_TRIP, answers))
        await("nobody answered") { answers.isNotEmpty() }

        assertEquals(listOf<HandoffResult>(HandoffResult.Done(isTripOver = false)), answers)
        assertEquals(NavigationState.PLANNED, repository.get(MAP_APP_TRIP)?.progress?.state)
        assertNull(ActiveNavigationStore.get(application))
        assertFalse(NavigationRuntime.state.value.isInHand)
        await("a notification is left") { notifications() == 0 }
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
            assertEquals(MAP_APP_TRIP, ActiveNavigationStore.get(application))
        } finally {
            scenario.close()
        }
    }

    private fun isGuided(tourId: String): Boolean = NavigationRuntime.state.value.let { it.plan?.id == tourId && it.isRunning }

    private fun end(tourId: String, answers: MutableList<HandoffResult>): Intent {
        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                answers += HandoffReply.read(resultCode, resultData, unknownMessage = "")
            }
        }
        return HandoffRequest(HandoffMode.END, tourId, legIndex = null)
            .writeTo(ExternalNavigationService.intent(application, ExternalNavigationService.ACTION_HAND_OFF, tourId))
            .putExtra(NavigationService.EXTRA_RESULT_RECEIVER, receiver)
    }

    private fun notifications(): Int =
        (application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).activeNotifications.size

    private suspend fun await(message: String, condition: suspend () -> Boolean) {
        repeat(150) {
            if (condition()) return
            delay(100L)
        }
        throw AssertionError(message)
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
    }
}
