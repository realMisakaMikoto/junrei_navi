package cn.anitabi.navigator.ui.trips

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.ActiveNavigationStore
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.planner.LookAgain
import cn.anitabi.navigator.ui.planner.mayStartTrip
import cn.anitabi.navigator.ui.planner.rememberExternalTripStarter
import cn.anitabi.navigator.ui.planner.rememberGuidanceStarter
import cn.anitabi.navigator.ui.settings.openAppSettings
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The page of one saved trip, with what it needs from the rest of the app. [planFailure] says why it could not be planned. */
@Composable
internal fun SavedTripPage(
    container: AppContainer,
    tourId: String,
    runningTourId: String?,
    onBack: () -> Unit,
    onStart: (TourPlan) -> Unit,
    onResume: (TourPlan) -> Unit,
    onReplan: (SavedTour) -> Unit,
    onAgain: (SavedTour) -> Unit,
    planFailure: String?,
) {
    val context = LocalContext.current
    val draft by container.plannerDraftRepository.state.collectAsStateWithLifecycle()
    val tripStart = rememberSavedTripStart(container.tourRepository, tourId, onStart, onResume)
    SavedTripRoute(
        repository = container.tourRepository,
        tourId = tourId,
        actions = SavedTripActions(
            onBack = onBack,
            onResume = tripStart.start,
            onReplan = onReplan,
            onAgain = onAgain,
            onDelete = { trip ->
                removeTrip(trip.storedTour.id, container.tourRepository, container.plannerDraftRepository) { id ->
                    ActiveNavigationStore.clear(context, expectedTourId = id)
                }
            },
            onOpenSettings = tripStart.openSettings,
        ),
        runningTourId = runningTourId,
        placesAtStake = draft::placesLostTo,
        refusal = tripStart.refusal,
        planFailure = planFailure,
    )
}

/** Going on with a saved trip, or beginning it. [refusal] says what the app is not allowed that it needs. */
internal class SavedTripStart(val refusal: String?, val start: (SavedTour) -> Unit, val openSettings: () -> Unit)

/** Asks for what the trip [tourId] needs and then goes on with it or begins it. [onStart] is for one that begins in a map app. */
@Composable
internal fun rememberSavedTripStart(
    repository: TourRepository,
    tourId: String,
    onStart: (TourPlan) -> Unit,
    onResume: (TourPlan) -> Unit,
): SavedTripStart {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refusal by rememberSaveable(tourId) { mutableStateOf<String?>(null) }
    var isForMapApp by rememberSaveable(tourId) { mutableStateOf(false) }
    var tapped by remember(tourId) { mutableStateOf<SavedTour?>(null) }
    fun goWith(trip: SavedTour) =
        if (trip.plan.externalMap != null && trip.storedTour.isUnstarted) onStart(trip.plan) else onResume(trip.plan)
    val go: () -> Unit = {
        val trip = tapped
        if (trip != null) {
            goWith(trip)
        } else {
            // The page was made anew while Android asked. Nothing was tapped on this one, and it may not have read the trip yet.
            scope.launch { repository.tripThatCanGo(tourId, Instant.now())?.let { goWith(it) } }
        }
    }
    val goHere = rememberGuidanceStarter(tourId, go, onDenied = { reason -> refusal = reason; isForMapApp = false })
    val goInMapApp = rememberExternalTripStarter(tourId, go, onDenied = { reason -> refusal = reason; isForMapApp = true })
    LookAgain(refusal) { if (refusal != null && mayStartTrip(context, isForMapApp)) refusal = null }
    return SavedTripStart(
        refusal = refusal,
        start = { trip ->
            tapped = trip
            refusal = null
            if (trip.plan.externalMap == null) goHere() else goInMapApp()
        },
        openSettings = { if (!openAppSettings(context)) refusal = SettingsCopy.OPEN_FAILED },
    )
}

/** The trip as it is saved now, when it can still go on or begin. Where it can not, its page shows what is left to do. */
internal suspend fun TourRepository.tripThatCanGo(tourId: String, now: Instant): SavedTour? = try {
    get(tourId)?.takeIf { it.routingError == null && canGo(it, now) }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
