package cn.anitabi.navigator.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.home.MapHomeRoute
import cn.anitabi.navigator.ui.home.ongoingTrip
import cn.anitabi.navigator.ui.navigation.GuidanceSettings
import cn.anitabi.navigator.ui.navigation.NavigationRoute
import cn.anitabi.navigator.ui.planner.PlannerRoute
import cn.anitabi.navigator.ui.planner.PlannerViewModel
import cn.anitabi.navigator.ui.settings.RouteServiceScreen
import cn.anitabi.navigator.ui.settings.SettingsScreen
import cn.anitabi.navigator.ui.settings.ignoresBatteryOptimizations
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.sheet.LocalSheetMotion
import cn.anitabi.navigator.ui.sheet.SheetMotion
import cn.anitabi.navigator.ui.trips.SavedTripRoute
import cn.anitabi.navigator.ui.trips.SavedTripsViewModel
import cn.anitabi.navigator.update.launchInstaller
import kotlinx.coroutines.launch

/** Route names. Home is the start; every other screen is pushed on top of it. */
internal object AppRoutes {
    const val HOME = "home"
    const val PLANNER = "planner/{draftId}"
    const val NAVIGATION = "navigation"
    const val TRIP = "trip/{id}"
    const val SETTINGS = "settings"
    const val ROUTE_SERVICE = "route-service"
    fun planner(draftId: String) = "planner/$draftId"
    fun trip(id: String) = "trip/$id"
}

/**
 * A page covers the whole screen and is pushed on top, so it slides in from the end side. Every
 * other screen is a map with a card: those differ only in what the map and the card show, so one
 * fades into the next while the card keeps its place.
 */
private fun NavBackStackEntry.isPage(): Boolean = destination.route in PAGES

private val PAGES = setOf(AppRoutes.SETTINGS, AppRoutes.ROUTE_SERVICE)

@Composable
fun AppShell(
    container: AppContainer,
    searchViewModel: SearchViewModel,
    discoveryViewModel: DiscoveryViewModel,
    plannerViewModel: PlannerViewModel,
    navigationViewModel: NavigationViewModel,
    appearance: AppAppearance,
    onAppearanceChange: (AppAppearance) -> Unit,
    imagesEnabled: Boolean,
    onImagesEnabledChange: (Boolean) -> Unit,
    darkTheme: Boolean,
) {
    val controller = rememberNavController()
    val scope = rememberCoroutineScope()
    val backStack by controller.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: AppRoutes.HOME
    val selection by searchViewModel.state.collectAsStateWithLifecycle()
    val navigation by navigationViewModel.state.collectAsStateWithLifecycle()
    val savedTrips: SavedTripsViewModel = viewModel(factory = SavedTripsViewModel.Factory(container.tourRepository))
    val discovery by discoveryViewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var backgroundTip by remember { mutableStateOf(!container.appSettingsStore.hasSeenBackgroundTip()) }
    var voiceGuidance by remember { mutableStateOf(container.appSettingsStore.isVoiceGuidanceOn()) }
    var mapHeadingUp by remember { mutableStateOf(container.appSettingsStore.isMapHeadingUp()) }
    val updater = container.appUpdater
    val update by updater.state.collectAsStateWithLifecycle()
    var foregroundEntries by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        // An observer added while the screen is already started still receives ON_START, so a cold start checks too.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    discoveryViewModel.setForeground(true)
                    updater.onForeground()
                    foregroundEntries++
                }
                Lifecycle.Event.ON_STOP -> discoveryViewModel.setForeground(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        discoveryViewModel.setForeground(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); discoveryViewModel.setForeground(false) }
    }
    // Saved progress changes while navigating; keep the trips list in step with it.
    LaunchedEffect(navigation.plan?.id, navigation.progress?.state) { savedTrips.refresh() }
    // A downloaded update goes to the system installer when the app is opened or the download finishes,
    // never during a trip: installing ends the app. Ending a trip does not bring it up by itself.
    LaunchedEffect(update, foregroundEntries) {
        if (foregroundEntries == 0 || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect
        val navigating = navigation.isRunning || route == AppRoutes.NAVIGATION
        updater.apkToPrompt(navigating)?.let { apk -> if (!launchInstaller(context, apk)) updater.onInstallerUnavailable() }
    }

    val openPlanner: () -> Unit = {
        scope.launch {
            searchViewModel.preparePlanner()?.let { id ->
                controller.navigate(AppRoutes.planner(id)) { launchSingleTop = true }
            }
        }
    }
    val openNavigation: () -> Unit = {
        searchViewModel.openNavigation()
        controller.navigate(AppRoutes.NAVIGATION) { launchSingleTop = true }
    }
    val activeId = navigation.plan?.id
    val recoverable = activeId != null && navigation.errorMessage != null && navigation.progress?.state?.let {
        it != NavigationState.COMPLETED && it != NavigationState.ENDED
    } == true
    LaunchedEffect(activeId, navigation.isRunning, recoverable, selection.hiddenNavigationTourId) {
        if (activeId != null && (navigation.isRunning || recoverable) && activeId != selection.hiddenNavigationTourId &&
            route != AppRoutes.NAVIGATION
        ) {
            controller.navigate(AppRoutes.NAVIGATION) { launchSingleTop = true }
        }
    }
    val closeNavigation: (String?) -> Unit = { id ->
        searchViewModel.closeNavigation(id)
        controller.navigate(AppRoutes.HOME) { popUpTo(AppRoutes.HOME) { inclusive = false }; launchSingleTop = true }
    }

    val density = LocalDensity.current
    val sheetMotion = remember { SheetMotion() }
    CompositionLocalProvider(LocalSheetMotion provides sheetMotion) {
    NavHost(
        navController = controller, startDestination = AppRoutes.HOME, modifier = Modifier.fillMaxSize(),
        enterTransition = { if (targetState.isPage()) Motion.pageEnter(density, forward = true) else Motion.screenFadeIn },
        exitTransition = { if (targetState.isPage()) Motion.pageExit(density, forward = true) else Motion.screenFadeOut },
        popEnterTransition = { if (initialState.isPage()) Motion.pageEnter(density, forward = false) else Motion.screenFadeIn },
        popExitTransition = { if (initialState.isPage()) Motion.pageExit(density, forward = false) else Motion.screenFadeOut },
    ) {
        composable(AppRoutes.HOME) {
            MapHomeRoute(
                viewModel = discoveryViewModel,
                selection = searchViewModel,
                savedTrips = savedTrips,
                ongoing = ongoingTrip(navigation),
                imagesEnabled = imagesEnabled,
                darkTheme = darkTheme,
                classify = container.territoryClassifier::classify,
                onImagesEnabled = onImagesEnabledChange,
                onPlan = openPlanner,
                onSavedTrip = { id -> controller.navigate(AppRoutes.trip(id)) },
                onResumeNavigation = openNavigation,
                onSettings = { controller.navigate(AppRoutes.SETTINGS) },
            )
        }
        composable(AppRoutes.PLANNER) { entry ->
            val draftId = entry.arguments?.getString("draftId").orEmpty()
            LaunchedEffect(draftId) { plannerViewModel.restoreDraft(draftId) }
            val close: () -> Unit = {
                scope.launch {
                    plannerViewModel.cancelPlanning()
                    val plannerState = plannerViewModel.state.value
                    if (plannerState.draftRecoveryError != null || plannerState.draftId == null || plannerViewModel.flushDraft() != null) {
                        controller.popBackStack()
                    }
                }
            }
            BackHandler(onBack = close)
            PlannerRoute(plannerViewModel, close, onStartNavigation = { plan ->
                navigationViewModel.start(plan)
                openNavigation()
            })
        }
        composable(AppRoutes.NAVIGATION) {
            NavigationRoute(
                navigationViewModel, selection.combinedPilgrimageData?.points.orEmpty(), closeNavigation,
                settings = GuidanceSettings(
                    isVoiceOn = voiceGuidance,
                    isHeadingUp = mapHeadingUp,
                    onVoiceChange = { container.appSettingsStore.setVoiceGuidanceOn(it); voiceGuidance = it },
                    onHeadingUpChange = { container.appSettingsStore.setMapHeadingUp(it); mapHeadingUp = it },
                ),
                showBackgroundTip = backgroundTip && !ignoresBatteryOptimizations(context),
                onBackgroundTipDone = { container.appSettingsStore.markBackgroundTipSeen(); backgroundTip = false },
            )
        }
        composable(AppRoutes.TRIP) { entry ->
            SavedTripRoute(
                repository = container.tourRepository, tourId = entry.arguments?.getString("id").orEmpty(),
                runningTourId = navigation.plan?.id.takeIf { navigation.isRunning },
                onBack = { controller.popBackStack() },
                onResume = { saved -> navigationViewModel.resume(saved.plan); openNavigation() },
                onReplan = { saved ->
                    scope.launch {
                        plannerViewModel.prepareSavedDraft(saved)?.let { id -> controller.navigate(AppRoutes.planner(id)) }
                    }
                },
            )
        }
        composable(AppRoutes.SETTINGS) {
            val amap = container.liveLocation.amap
            var amapAgreed by remember(amap) { mutableStateOf(amap.consent() == true) }
            SettingsScreen(
                amapLocationEnabled = amapAgreed.takeIf { amap.available },
                onAmapLocationChange = { agreed ->
                    amap.answer(agreed)
                    amapAgreed = agreed
                },
                onBack = { controller.popBackStack() }, telemetryConsentController = container.telemetryConsentController,
                appearance = appearance, onAppearanceChange = onAppearanceChange,
                imageMarkersEnabled = imagesEnabled, onImageMarkersEnabledChange = onImagesEnabledChange,
                placesUpdating = discovery.data.refreshing,
                onUpdatePlaces = { discoveryViewModel.refresh() },
                update = update,
                onUpdate = {
                    updater.onUserRequest()?.let { apk -> if (!launchInstaller(context, apk)) updater.onInstallerUnavailable() }
                },
                // Read again whenever this page comes back from the one where it is changed.
                routeSource = container.keyDesk.source(),
                onRouteService = { controller.navigate(AppRoutes.ROUTE_SERVICE) { launchSingleTop = true } },
            )
        }
        composable(AppRoutes.ROUTE_SERVICE) { RouteServiceScreen(container.keyDesk, onBack = { controller.popBackStack() }) }
    }
    }
}
