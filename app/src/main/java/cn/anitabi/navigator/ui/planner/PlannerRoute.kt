package cn.anitabi.navigator.ui.planner

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.InkProgress
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.routeMapContent
import cn.anitabi.navigator.ui.map.stopsMapContent
import cn.anitabi.navigator.ui.settings.openAppSettings
import cn.anitabi.navigator.ui.settings.openLocationSettings

@Composable
fun PlannerRoute(
    viewModel: PlannerViewModel,
    onBack: () -> Unit,
    onStartNavigation: (TourPlan) -> Unit,
    onOpenRouteService: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.isRestoringDraft || state.draftRecoveryError != null) {
        PlannerRestorePage(state.draftRecoveryError, onBack)
        return
    }
    val context = LocalContext.current
    val plan = state.plan
    val startPlan: () -> Unit = { if (plan != null) onStartNavigation(plan) }
    val startGuidance = rememberGuidanceStarter(plan?.id, startPlan, onDenied = viewModel::navigationPermissionDenied)
    val startExternalTrip = rememberExternalTripStarter(plan?.id, startPlan, onDenied = viewModel::navigationPermissionDenied)
    val useCurrentLocation = rememberLocationRequest { isAllowed ->
        if (isAllowed) viewModel.setUseCurrentLocation() else viewModel.locationPermissionDenied()
    }
    val generateFromHere = rememberLocationRequest { isAllowed ->
        // Without the position a saved trip is planned from where it began, and says so.
        if (isAllowed || state.replansFromHere) viewModel.generate() else viewModel.locationPermissionDenied()
    }
    val generate: () -> Unit = {
        if (state.replansFromHere || state.startsHere && !state.isSavedTrip) generateFromHere() else viewModel.generate()
    }
    LaunchedEffect(state.isReplanRequested) {
        // The newest state: an answer that came while the page was made anew has begun the route already.
        if (viewModel.state.value.isReplanRequested) generate()
    }
    LifecycleResumeEffect(state.problem, plan) {
        if (isSolved(context, state.problem, plan)) viewModel.problemSolved(state.problem)
        onPauseOrDispose { }
    }
    val content = rememberPlannerMap(state)
    PlannerScreen(
        state = state,
        actions = PlannerActions(
            onBack = onBack,
            onModeChange = viewModel::setMode,
            onObjectiveChange = viewModel::setObjective,
            onEndPolicyChange = viewModel::setEndPolicy,
            onStartChange = viewModel::setStartPoint,
            onUseCurrentLocation = useCurrentLocation,
            onFixedEndChange = viewModel::setFixedEndPoint,
            onAutomaticOrder = viewModel::setAutomaticOrder,
            onTransitScheduleChange = viewModel::setTransitSchedule,
            onTransitPreferenceChange = viewModel::setTransitRoutingPreference,
            onTransitTravelModeToggle = viewModel::toggleTransitTravelMode,
            onDwellChange = viewModel::setDwellMinutes,
            onGenerate = generate,
            onGenerateAgain = { viewModel.leaveNow(); generate() },
            onCancel = viewModel::cancelPlanning,
            onUseExternalMap = viewModel::useExternalMap,
            onOpenSettings = { problem ->
                when {
                    problem == PlannerProblem.ROUTE_SERVICE -> onOpenRouteService()
                    !openSettingsFor(context, problem) -> viewModel.systemSettingsUnavailable()
                }
            },
            onCloseRoute = when {
                state.isSavedTrip -> onBack
                state.isLoading -> viewModel::cancelPlanning
                else -> viewModel::clearPlan
            },
            onMove = viewModel::moveDraft,
            onApplyOrder = viewModel::applyManualOrder,
            onStartNavigation = if (plan?.externalMap != null) startExternalTrip else startGuidance,
        ),
        mapContent = { padding -> RouteMap(content, Modifier.fillMaxSize(), padding) },
    )
}

/** The route once there is one; until then the places, in their order when a saved trip has set it. */
@Composable
private fun rememberPlannerMap(state: PlannerUiState): RouteMapContent? {
    val plan = state.plan
    val stops = remember(state.selectedPoints, state.draftOrder, state.isSavedTrip) {
        if (state.isSavedTrip) RouteMapContent(state.draftOrder) else stopsMapContent(state.selectedPoints)
    }
    val route = remember(plan, state.completedPointIds) { plan?.let { routeMapContent(it, state.completedPointIds) } }
    return if (plan != null) route else stops
}

private fun openSettingsFor(context: Context, problem: PlannerProblem): Boolean =
    if (problem == PlannerProblem.LOCATION_OFF) openLocationSettings(context) else openAppSettings(context)

/** A plain page shown while the planner restores its settings, and when it cannot: [problem] says why. */
@Composable
private fun PlannerRestorePage(problem: String?, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(LocalAppColors.current.surface).statusBarsPadding().navigationBarsPadding()) {
        SheetHeader(DraftCopy.RESTORING_TITLE, Modifier.padding(horizontal = Space.l), closeLabel = CommonCopy.CLOSE, onClose = onBack)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.m),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            if (problem == null) {
                InkProgress()
                Notice(CommonCopy.LOADING)
            } else {
                Notice(problem, warning = true)
                InkButton(DraftCopy.BACK_HOME, onBack, Modifier.fillMaxWidth().padding(top = Space.m))
            }
        }
    }
}
