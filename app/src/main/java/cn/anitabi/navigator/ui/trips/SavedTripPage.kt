package cn.anitabi.navigator.ui.trips

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.navigation.ActiveNavigationStore
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.planner.PlannerProblem
import cn.anitabi.navigator.ui.planner.isSolved
import cn.anitabi.navigator.ui.planner.rememberExternalTripStarter
import cn.anitabi.navigator.ui.planner.rememberGuidanceStarter
import cn.anitabi.navigator.ui.settings.openAppSettings

private data class Refusal(val plan: TourPlan, val reason: String)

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
    var refusal by remember { mutableStateOf<Refusal?>(null) }
    var asked by remember { mutableStateOf<TourPlan?>(null) }
    val onDenied: (String) -> Unit = { reason -> refusal = asked?.let { Refusal(it, reason) } }
    val goHere = rememberGuidanceStarter(onStart = onResume, onDenied = onDenied)
    val goInMapApp = rememberExternalTripStarter(onDenied = onDenied)
    LifecycleResumeEffect(refusal) {
        // The user may come back from the system settings with what the message asked for.
        if (refusal?.let { isSolved(context, PlannerProblem.NAVIGATION, it.plan) } == true) refusal = null
        onPauseOrDispose { }
    }
    SavedTripRoute(
        repository = container.tourRepository,
        tourId = tourId,
        actions = SavedTripActions(
            onBack = onBack,
            onResume = { trip ->
                asked = trip.plan
                refusal = null
                when {
                    trip.plan.externalMap == null -> goHere(trip.plan)
                    trip.storedTour.isUnstarted -> goInMapApp { onStart(trip.plan) }
                    else -> goInMapApp { onResume(trip.plan) }
                }
            },
            onReplan = onReplan,
            onAgain = onAgain,
            onDelete = { trip ->
                removeTrip(trip.storedTour.id, container.tourRepository, container.plannerDraftRepository) { id ->
                    ActiveNavigationStore.clear(context, expectedTourId = id)
                }
            },
            onOpenSettings = {
                if (!openAppSettings(context)) refusal = refusal?.copy(reason = SettingsCopy.OPEN_FAILED)
            },
        ),
        runningTourId = runningTourId,
        placesAtStake = draft::placesLostTo,
        refusal = refusal?.reason,
        planFailure = planFailure,
    )
}
