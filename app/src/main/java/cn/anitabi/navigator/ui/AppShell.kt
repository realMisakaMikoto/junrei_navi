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
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.ui.journal.Book
import cn.anitabi.navigator.ui.journal.BookPages
import cn.anitabi.navigator.ui.journal.BookOverlay
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.core.model.laterStopsOf
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.home.MapHomeRoute
import cn.anitabi.navigator.ui.home.ongoingTrip
import cn.anitabi.navigator.ui.navigation.GuidanceSettings
import cn.anitabi.navigator.ui.navigation.NavigationRoute
import cn.anitabi.navigator.ui.planner.PlannerProblem
import cn.anitabi.navigator.ui.planner.PlannerRoute
import cn.anitabi.navigator.ui.planner.PlannerViewModel
import cn.anitabi.navigator.ui.settings.ReportingKeyDesk
import cn.anitabi.navigator.ui.settings.RouteServiceScreen
import cn.anitabi.navigator.ui.settings.SettingsScreen
import cn.anitabi.navigator.ui.settings.ignoresBatteryOptimizations
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.sheet.LocalSheetMotion
import cn.anitabi.navigator.ui.sheet.SheetMotion
import cn.anitabi.navigator.ui.trips.SavedTripPage
import cn.anitabi.navigator.ui.trips.SavedTripsViewModel
import cn.anitabi.navigator.ui.trips.placesNotYetInATrip
import cn.anitabi.navigator.ui.trips.rememberPlanOpening
import cn.anitabi.navigator.update.launchInstaller
import kotlinx.coroutines.launch

/** Route names. Home is the start; every other screen is pushed on top of it. */
internal object AppRoutes {
    const val HOME = "home"
    const val PLANNER = "planner/{draftId}"
    const val PREVIEW = "preview/{draftId}"
    const val NAVIGATION = "navigation"
    const val TRIP = "trip/{id}"
    const val SETTINGS = "settings"
    const val ROUTE_SERVICE = "route-service"
    fun planner(draftId: String) = "planner/$draftId"
    fun preview(draftId: String) = "preview/$draftId"
    fun trip(id: String) = "trip/$id"
}

/**
 * A page covers the whole screen and is pushed on top, so it slides in from the end side. Every
 * other screen is a map with a card: those differ only in what the map and the card show, so one
 * fades into the next while the card keeps its place.
 */
private fun NavBackStackEntry.isPage(): Boolean = destination.route in PAGES

private val PAGES = setOf(AppRoutes.SETTINGS, AppRoutes.ROUTE_SERVICE)

/**
 * Opens [route] once, however quickly it is asked for again. The page that is open already is left as
 * it is: a second visit would give it a new life, and with that a new map that is blank at first.
 */
internal fun NavHostController.open(route: String) {
    if (currentDestination?.route != route) navigate(route) { launchSingleTop = true }
}

/**
 * Leaves the screen [route] and nothing below it. A page on its way out still takes taps, and a
 * plain `popBackStack()` answered the second one by closing the home screen too.
 */
private fun NavHostController.leave(route: String) {
    popBackStack(route, inclusive = true)
}

internal fun AppContainer.plannerFactory(drafts: PlannerDraftRepository) = PlannerViewModel.Factory(
    planner = tourPlanner,
    repository = tourRepository,
    locationProvider = locationProvider,
    draftRepository = drafts,
    classify = territoryClassifier::classify,
    isOffline = ::isOffline,
)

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
    finishedTourId: String? = null,
    onFinishShown: () -> Unit = {},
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
    // A downloaded update goes to the system installer when the app is opened or the download finishes,
    // never during a trip: installing ends the app. Ending a trip does not bring it up by itself.
    LaunchedEffect(update, foregroundEntries) {
        if (foregroundEntries == 0 || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect
        val navigating = navigation.isInHand || route == AppRoutes.NAVIGATION
        updater.apkToPrompt(navigating)?.let { apk -> if (!launchInstaller(context, apk)) updater.onInstallerUnavailable() }
    }

    val openPlanner: () -> Unit = {
        scope.launch {
            plannerViewModel.dropPreviewOfStartedTrip()
            // Last, so that the planner opens with places that are still chosen.
            val draftId = searchViewModel.preparePlanner() ?: return@launch
            // Another page that was opened while the places were stored stays in front.
            if (controller.currentDestination?.route == AppRoutes.HOME) controller.open(AppRoutes.planner(draftId))
        }
    }
    val openNavigation: () -> Unit = {
        searchViewModel.openNavigation()
        controller.open(AppRoutes.NAVIGATION)
    }
    val activeId = navigation.plan?.id
    val recoverable = activeId != null && (navigation.errorMessage != null || navigation.isPreparing) &&
        navigation.progress?.isOver == false
    LaunchedEffect(activeId, navigation.isRunning, recoverable, selection.hiddenNavigationTourId) {
        if (activeId != null && (navigation.isRunning || recoverable) && activeId != selection.hiddenNavigationTourId &&
            route != AppRoutes.NAVIGATION
        ) {
            controller.open(AppRoutes.NAVIGATION)
        }
    }
    LaunchedEffect(finishedTourId) {
        if (finishedTourId == null) return@LaunchedEffect
        if (finishedTourId == activeId) openNavigation()
        onFinishShown()
    }
    val closeNavigation: (String?) -> Unit = { id ->
        searchViewModel.closeNavigation(id)
        discoveryViewModel.openHome()
        controller.navigate(AppRoutes.HOME) { popUpTo(AppRoutes.HOME) { inclusive = false }; launchSingleTop = true }
    }

    val startNavigation: (TourPlan) -> Unit = { plan -> navigationViewModel.start(plan); openNavigation() }

    val density = LocalDensity.current
    val sheetMotion = remember { SheetMotion() }
    val pages: BookPages = viewModel()
    val previewPlanner: PlannerViewModel = viewModel(
        key = "route-preview", factory = remember(container) { container.plannerFactory(container.routePreviewDrafts) },
    )
    val book = remember(container, controller, pages) {
        Book(container, pages, scope, discoveryViewModel, searchViewModel,
            openPlanner = { input ->
                val entry = controller.currentBackStackEntry
                val page = pages.stack.lastOrNull()
                val day = (page as? Page.Day)?.id
                previewPlanner.dropPreviewOfStartedTrip()
                val drafts = container.routePreviewDrafts
                drafts.awaitLoaded()
                val id = drafts.replace(input)
                // A slow write must not reopen a day the user has already left or switched.
                val ready = drafts.flush(id) && controller.currentBackStackEntry === entry &&
                    pages.stack.lastOrNull() === page && (page as? Page.Day)?.id == day
                if (ready) {
                    controller.popBackStack(AppRoutes.HOME, inclusive = false)
                    controller.open(AppRoutes.preview(id))
                } else drafts.clear(id)
                ready
            },
            goHome = { controller.popBackStack(AppRoutes.HOME, inclusive = false) },
            openSaved = { id -> controller.open(AppRoutes.trip(id)) },
            openSettings = { controller.open(AppRoutes.SETTINGS) },
        )
    }
    CompositionLocalProvider(LocalSheetMotion provides sheetMotion, LocalBook provides book) {
    NavHost(
        navController = controller, startDestination = AppRoutes.HOME, modifier = Modifier.fillMaxSize(),
        enterTransition = { if (targetState.isPage()) Motion.pageEnter(density, forward = true) else Motion.screenFadeIn },
        exitTransition = { if (targetState.isPage()) Motion.pageExit(density, forward = true) else Motion.screenFadeOut },
        popEnterTransition = { if (initialState.isPage()) Motion.pageEnter(density, forward = false) else Motion.screenFadeIn },
        popExitTransition = { if (initialState.isPage()) Motion.pageExit(density, forward = false) else Motion.screenFadeOut },
    ) {
        composable(AppRoutes.HOME) {
            val draft by container.plannerDraftRepository.state.collectAsStateWithLifecycle()
            MapHomeRoute(
                viewModel = discoveryViewModel,
                selection = searchViewModel,
                savedTrips = savedTrips,
                placesInNoTrip = draft.placesNotYetInATrip(),
                ongoing = ongoingTrip(navigation),
                imagesEnabled = imagesEnabled,
                darkTheme = darkTheme,
                classify = container.territoryClassifier::classify,
                onImagesEnabled = onImagesEnabledChange,
                onPlan = openPlanner,
                onSavedTrip = { id -> controller.open(AppRoutes.trip(id)) },
                onResumeNavigation = openNavigation,
                onSettings = { controller.open(AppRoutes.SETTINGS) },
            )
        }
        for (destination in listOf(AppRoutes.PLANNER, AppRoutes.PREVIEW)) {
            composable(destination) { entry ->
                val draftId = entry.arguments?.getString("draftId").orEmpty()
                val preview = destination == AppRoutes.PREVIEW
                val model = if (preview) previewPlanner else plannerViewModel
                LaunchedEffect(draftId) { model.restoreDraft(draftId) }
                val close: () -> Unit = {
                    model.cancelPlanning()
                    controller.leave(destination)
                    if (preview) container.routePreviewDrafts.clear(draftId)
                    else scope.launch { container.plannerDraftRepository.flush() }
                }
                BackHandler(onBack = close)
                PlannerRoute(model, close, startNavigation, onOpenRouteService = { controller.open(AppRoutes.ROUTE_SERVICE) })
            }
        }
        composable(AppRoutes.NAVIGATION) {
            val addable = remember(selection, navigation.plan) {
                selection.combinedPilgrimageData?.let { laterStopsOf(it.anime, it.points, navigation.plan) }.orEmpty()
            }
            NavigationRoute(
                navigationViewModel, addable, closeNavigation,
                settings = GuidanceSettings(
                    isVoiceOn = voiceGuidance,
                    isHeadingUp = mapHeadingUp,
                    onVoiceChange = { container.appSettingsStore.setVoiceGuidanceOn(it); voiceGuidance = it },
                    onHeadingUpChange = { container.appSettingsStore.setMapHeadingUp(it); mapHeadingUp = it },
                ),
                showBackgroundTip = backgroundTip && !ignoresBatteryOptimizations(context),
                onBackgroundTipDone = { container.appSettingsStore.markBackgroundTipSeen(); backgroundTip = false },
                classify = container.territoryClassifier::classify,
            )
        }
        composable(AppRoutes.TRIP) { entry ->
            val planning = rememberPlanOpening(
                isOnTop = { controller.currentBackStackEntry?.id == entry.id },
                open = { draftId -> controller.open(AppRoutes.preview(draftId)) },
            )
            SavedTripPage(
                container = container, tourId = entry.arguments?.getString("id").orEmpty(),
                runningTourId = navigation.plan?.id.takeIf { navigation.isInHand },
                onBack = { controller.leave(AppRoutes.TRIP) },
                onStart = startNavigation,
                onResume = { trip -> navigationViewModel.resume(trip.plan, trip.progress); openNavigation() },
                onReplan = { saved -> planning.start { previewPlanner.prepareReplan(saved) } },
                onAgain = { saved -> planning.start { previewPlanner.prepareAgain(saved) } },
                planFailure = planning.failure,
            )
        }
        composable(AppRoutes.SETTINGS) {
            val routeAgreed by container.baiduRouteConsent.agreed.collectAsStateWithLifecycle()
            val baidu = container.liveLocation.baidu
            var baiduAgreed by remember(baidu) { mutableStateOf(baidu.consent() == true) }
            SettingsScreen(
                baiduRouteEnabled = (routeAgreed == true).takeIf { baidu.available },
                onBaiduRouteChange = container.baiduRouteConsent::change,
                baiduLocationEnabled = baiduAgreed.takeIf { baidu.available },
                onBaiduLocationChange = { agreed -> baidu.change(agreed).also { baiduAgreed = baidu.consent() == true } },
                onBack = { controller.leave(AppRoutes.SETTINGS) }, telemetryConsentController = container.telemetryConsentController,
                appearance = appearance, onAppearanceChange = onAppearanceChange,
                imageMarkersEnabled = imagesEnabled, onImageMarkersEnabledChange = onImagesEnabledChange,
                places = discovery.data,
                onUpdatePlaces = { discoveryViewModel.refresh() },
                update = update,
                onUpdate = {
                    updater.onUserRequest()?.let { apk -> if (!launchInstaller(context, apk)) updater.onInstallerUnavailable() }
                },
                // Read again whenever this page comes back from the one where it is changed.
                routeSource = container.keyDesk.source(),
                onRouteService = { controller.open(AppRoutes.ROUTE_SERVICE) },
            )
        }
        composable(AppRoutes.ROUTE_SERVICE) {
            // The planner may still be showing what was wrong with the service before.
            val desk = remember {
                ReportingKeyDesk(container.keyDesk) {
                    plannerViewModel.problemSolved(PlannerProblem.ROUTE_SERVICE)
                    previewPlanner.problemSolved(PlannerProblem.ROUTE_SERVICE)
                }
            }
            RouteServiceScreen(desk, onBack = { controller.leave(AppRoutes.ROUTE_SERVICE) })
        }
    }
    if (route == AppRoutes.HOME || book.pages.stack.firstOrNull() !in book.pages.roots) {
        BookOverlay(book, onHome = route == AppRoutes.HOME)
    }
    }
}
