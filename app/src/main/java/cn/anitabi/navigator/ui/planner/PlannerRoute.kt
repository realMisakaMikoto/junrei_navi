package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.routeMapContent
import cn.anitabi.navigator.ui.map.stopsMapContent
import android.annotation.SuppressLint
import android.Manifest
import android.os.Build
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
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.navigation.requestGoogleNavigationTerms
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isExternalMapNavigation
import cn.anitabi.navigator.ui.components.JournalTopBar
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager

@SuppressLint("InlinedApi")
@Composable
fun PlannerRoute(
    viewModel: PlannerViewModel,
    classify: (GeoPoint) -> TerritoryRegion?,
    onBack: () -> Unit,
    onStartNavigation: (TourPlan) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingNavigationPlan by remember { mutableStateOf<TourPlan?>(null) }
    var navigationTermsRequestInFlight by remember { mutableStateOf(false) }
    val startAfterPermissions: (TourPlan) -> Unit = { pending ->
        if (!requiresGoogleNavigationTerms(pending)) {
            onStartNavigation(pending)
        } else {
            val activity = context.findActivity()
            if (activity == null) {
                viewModel.navigationPermissionDenied("无法打开 Google 导航条款，请重新打开应用后再试")
            } else if (!navigationTermsRequestInFlight) {
                navigationTermsRequestInFlight = true
                requestGoogleNavigationTerms(
                    activity = activity,
                    onReady = {
                        navigationTermsRequestInFlight = false
                        onStartNavigation(pending)
                    },
                    onError = { message ->
                        navigationTermsRequestInFlight = false
                        viewModel.navigationPermissionDenied(message)
                    },
                )
            }
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result.values.any { it }) viewModel.setUseCurrentLocation() else viewModel.locationPermissionDenied()
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val pending = pendingNavigationPlan
        if (pending == null) return@rememberLauncherForActivityResult
        val hasFineLocation = AndroidLocationProvider.hasFineLocationPermission(context)
        val hasControl = NavigationControlAvailability.hasExternalTransitControl(context)
        if (hasFineLocation && hasControl) {
            pendingNavigationPlan = null
            startAfterPermissions(pending)
        } else {
            viewModel.navigationPermissionDenied(
                externalTransitPermissionError(hasFineLocation, hasControl, pending.executionStrategy)
                    ?: externalMapStartFailureMessage(pending.executionStrategy),
            )
        }
    }
    val navigationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val pending = pendingNavigationPlan
        if (pending == null) return@rememberLauncherForActivityResult
        if (pending.executionStrategy.isExternalMapNavigation()) {
            val hasFineLocation = AndroidLocationProvider.hasFineLocationPermission(context)
            val hasControl = NavigationControlAvailability.hasExternalTransitControl(context)
            when {
                hasFineLocation && hasControl -> {
                    pendingNavigationPlan = null
                    startAfterPermissions(pending)
                }
                hasFineLocation -> {
                    viewModel.navigationPermissionDenied(externalMapControlMessage(pending.executionStrategy))
                    overlayPermissionLauncher.launch(overlaySettingsIntent(context))
                }
                else -> viewModel.navigationPermissionDenied(
                    externalTransitPermissionError(hasFineLocation, hasControl, pending.executionStrategy)
                        ?: externalMapStartFailureMessage(pending.executionStrategy),
                )
            }
        } else {
            pendingNavigationPlan = null
            val hasLocation = AndroidLocationProvider.hasLocationPermission(context)
            val hasNotifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            val permissionError = navigationPermissionError(hasLocation, hasNotifications)
            if (permissionError == null) {
                startAfterPermissions(pending)
            } else {
                viewModel.navigationPermissionDenied(permissionError)
            }
        }
    }
    val startNavigation: (TourPlan) -> Unit = { plan ->
        if (plan.executionStrategy.isExternalMapNavigation()) {
            NavigationControlAvailability.ensureChannel(context)
            val hasFineLocation = AndroidLocationProvider.hasFineLocationPermission(context)
            val hasControl = NavigationControlAvailability.hasExternalTransitControl(context)
            if (hasFineLocation && hasControl) {
                startAfterPermissions(plan)
            } else {
                pendingNavigationPlan = plan
                val notificationPermissionMissing =
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                val permissions = externalTransitRuntimePermissions(
                    hasFineLocation = hasFineLocation,
                    requestNotificationPermission = !hasControl && notificationPermissionMissing,
                )
                if (permissions.isNotEmpty()) {
                    navigationPermissionLauncher.launch(permissions.toTypedArray())
                } else {
                    viewModel.navigationPermissionDenied(
                        externalMapControlMessage(plan.executionStrategy),
                    )
                    overlayPermissionLauncher.launch(overlaySettingsIntent(context))
                }
            }
        } else {
            val hasLocation = AndroidLocationProvider.hasLocationPermission(context)
            val hasNotifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (hasLocation && hasNotifications) {
                startAfterPermissions(plan)
            } else {
                pendingNavigationPlan = plan
                val permissions = buildList {
                    if (!hasLocation) {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                    if (!hasNotifications) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                navigationPermissionLauncher.launch(permissions.toTypedArray())
            }
        }
    }
    val plan = state.plan
    if (state.isRestoringDraft || state.draftRecoveryError != null) {
        Column(Modifier.fillMaxSize()) {
            JournalTopBar("\u6062\u590d\u89c4\u5212\u8349\u7a3f", onBack)
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state.isRestoringDraft) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("\u6b63\u5728\u6062\u590d\u5730\u70b9\u4e0e\u89c4\u5212\u8bbe\u7f6e")
                } else {
                    Text(state.draftRecoveryError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    Button(onClick = onBack) { Text("\u8fd4\u56de\u9009\u62e9\u5730\u70b9") }
                }
            }
        }
    } else if (plan == null && state.restoredTourId != null) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                cn.anitabi.navigator.ui.components.JournalTopBar("恢复保存的行程", onBack)
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(state.anime?.nameCn ?: state.anime?.name.orEmpty(), style = MaterialTheme.typography.titleLarge)
                    Text("保留原有地点、顺序与规划设置，重新获取路线。")
                    if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (!state.isLoading) Button(onClick = viewModel::generate) { Text("重试刷新") }
                    TextButton(onClick = onBack) { Text("返回行程记录") }
                }
            }
        }
    } else {
        val stops = remember(state.selectedPoints, classify) { stopsMapContent(state.selectedPoints, classify) }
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
                onUseAmapExternalFallback = viewModel::useAmapExternalFallback,
                onCloseRoute = if (state.restoredTourId != null) onBack else viewModel::clearPlan,
                onMove = viewModel::moveDraft,
                onApplyOrder = viewModel::applyManualOrder,
                onStartNavigation = { plan?.let(startNavigation) },
            ),
            mapContent = { padding ->
                RouteMap(if (plan != null) route else stops, Modifier.fillMaxSize(), padding)
            },
        )
    }
}
