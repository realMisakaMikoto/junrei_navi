package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.routeMapContent
import cn.anitabi.navigator.ui.map.stopsMapContent
import android.annotation.SuppressLint
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.core.model.TourPlan
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction

@SuppressLint("InlinedApi")
@Composable
fun PlannerRoute(
    viewModel: PlannerViewModel,
    onBack: () -> Unit,
    onStartNavigation: (TourPlan) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingNavigationPlan by remember { mutableStateOf<TourPlan?>(null) }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result.values.any { it }) viewModel.setUseCurrentLocation() else viewModel.locationPermissionDenied()
    }
    val navigationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val pending = pendingNavigationPlan ?: return@rememberLauncherForActivityResult
        pendingNavigationPlan = null
        val permissionError = navigationPermissionError(
            hasLocation = AndroidLocationProvider.hasLocationPermission(context),
            hasNotifications = hasNotificationPermission(context),
        )
        if (permissionError == null) onStartNavigation(pending) else viewModel.navigationPermissionDenied(permissionError)
    }
    val startNavigation: (TourPlan) -> Unit = { plan ->
        val permissions = navigationRuntimePermissions(
            hasLocation = AndroidLocationProvider.hasLocationPermission(context),
            hasNotifications = hasNotificationPermission(context),
        )
        if (permissions.isEmpty()) {
            onStartNavigation(plan)
        } else {
            pendingNavigationPlan = plan
            navigationPermissionLauncher.launch(permissions.toTypedArray())
        }
    }
    val startExternalTrip = rememberExternalTripStarter(onDenied = viewModel::navigationPermissionDenied)
    val plan = state.plan
    if (state.isRestoringDraft || state.draftRecoveryError != null) {
        PlannerRestorePage(DraftCopy.RESTORING_TITLE, onBack) {
            if (state.isRestoringDraft) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = LocalAppColors.current.ink)
                Notice(CommonCopy.LOADING)
            } else {
                Notice(state.draftRecoveryError.orEmpty(), warning = true)
                InkButton(DraftCopy.BACK_HOME, onBack, Modifier.fillMaxWidth().padding(top = Space.m))
            }
        }
    } else if (plan == null && state.restoredTourId != null) {
        PlannerRestorePage(state.anime?.nameCn ?: state.anime?.name ?: SavedTripCopy.REPLAN, onBack) {
            Notice(DraftCopy.SAVED_BODY)
            if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = LocalAppColors.current.ink)
            state.errorMessage?.let { Notice(it, warning = true) }
            if (state.externalMapPlan != null && !state.isLoading) ExternalMapAction(viewModel::useExternalMap)
            if (!state.isLoading) {
                InkButton(CommonCopy.RETRY, viewModel::generate, Modifier.fillMaxWidth().padding(top = Space.m))
            }
            TextAction(DraftCopy.BACK_TRIPS, onBack, Modifier.fillMaxWidth())
        }
    } else {
        val stops = remember(state.selectedPoints) { stopsMapContent(state.selectedPoints) }
        val route = remember(plan) { plan?.let(::routeMapContent) }
        PlannerScreen(
            state = state,
            actions = PlannerActions(
                onBack = onBack,
                onModeChange = viewModel::setMode,
                onObjectiveChange = viewModel::setObjective,
                onEndPolicyChange = viewModel::setEndPolicy,
                onStartChange = viewModel::setStartPoint,
                onUseCurrentLocation = {
                    if (AndroidLocationProvider.hasLocationPermission(context)) {
                        viewModel.setUseCurrentLocation()
                    } else {
                        locationPermissionLauncher.launch(
                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                        )
                    }
                },
                onFixedEndChange = viewModel::setFixedEndPoint,
                onTransitScheduleChange = viewModel::setTransitSchedule,
                onTransitPreferenceChange = viewModel::setTransitRoutingPreference,
                onTransitTravelModeToggle = viewModel::toggleTransitTravelMode,
                onDwellChange = viewModel::setDwellMinutes,
                onGenerate = viewModel::generate,
                onUseExternalMap = viewModel::useExternalMap,
                onCloseRoute = if (state.restoredTourId != null) onBack else viewModel::clearPlan,
                onMove = viewModel::moveDraft,
                onApplyOrder = viewModel::applyManualOrder,
                onStartNavigation = {
                    when {
                        plan == null -> Unit
                        plan.externalMap != null -> startExternalTrip { onStartNavigation(plan) }
                        else -> startNavigation(plan)
                    }
                },
            ),
            mapContent = { padding ->
                RouteMap(if (plan != null) route else stops, Modifier.fillMaxSize(), padding)
            },
        )
    }
}

/** A plain page shown while the planner restores its settings or when it cannot. */
@Composable
private fun PlannerRestorePage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(LocalAppColors.current.surface).statusBarsPadding().navigationBarsPadding()) {
        SheetHeader(title, Modifier.padding(horizontal = Space.l), closeLabel = CommonCopy.CLOSE, onClose = onBack)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.m),
            verticalArrangement = Arrangement.spacedBy(Space.s),
            content = content,
        )
    }
}
