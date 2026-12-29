package cn.anitabi.navigator

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.ui.baidu.BaiduRouteConsentHost
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.map.LocalApiKeys
import cn.anitabi.navigator.ui.onboarding.OnboardingRoute
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.planner.PlannerViewModel
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.navigation.appPagesOnScreen
import cn.anitabi.navigator.navigation.finishedTourId
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.theme.SystemBars
import cn.anitabi.navigator.ui.theme.shareAppearance
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cn.anitabi.navigator.ui.discovery.DiscoveryLocationSource
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.AppShell
import kotlinx.coroutines.flow.update

class MainActivity : ComponentActivity() {
    private var windowDiagnostics: java.io.Closeable? = null
    private val container by lazy { (application as AnitabiApplication).container }
    private val searchViewModel by viewModels<SearchViewModel> {
        SearchViewModel.Factory(
            container.bangumiApi,
            container.pilgrimageRepository,
            container.plannerDraftRepository,
            container.territoryClassifier::classify,
            isOffline = container::isOffline,
        )
    }
    private val plannerViewModel by viewModels<PlannerViewModel> {
        PlannerViewModel.Factory(
            planner = container.tourPlanner,
            repository = container.tourRepository,
            locationProvider = container.locationProvider,
            draftRepository = container.plannerDraftRepository,
            classify = container.territoryClassifier::classify,
            isOffline = container::isOffline,
        )
    }
    private val navigationViewModel by viewModels<NavigationViewModel> {
        NavigationViewModel.Factory(application, container.tourRepository, container.tourPlanner, container.transitLiveApi)
    }
    private val discoveryViewModel by viewModels<DiscoveryViewModel> {
        viewModelFactory {
            initializer {
                DiscoveryViewModel(
                    container.discoveryRepository, container.discoveryPreferences,
                    container.locationProvider,
                    createSavedStateHandle(),
                    locationSource = DiscoveryLocationSource.from(container.locationProvider, container.liveLocation.tracker),
                    trace = container.discoveryTrace,
                    elapsedMillis = SystemClock::elapsedRealtime,
                    seriesLookup = container.seriesLookup,
                    offlineIndex = container.offlineLibrary.fallback,
                    areas = container.placeGuide.areas,
                )
            }
        }
    }

    /** A trip in a map app that has just been finished, until the app has shown its end. */
    private var finishedTourId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) finishedTourId = intent.finishedTourId
        val diagnostics = (application as AnitabiApplication).discoveryDiagnostics
        windowDiagnostics = diagnostics.observeWindow(window)
        enableEdgeToEdge()
        shareAppearance(container.appSettingsStore.appearance())
        setContent {
            var appearance by remember { mutableStateOf(container.appSettingsStore.appearance()) }
            var imagesEnabled by remember { mutableStateOf(container.appSettingsStore.imageMarkersEnabled()) }
            androidx.compose.runtime.CompositionLocalProvider(
                cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace provides diagnostics.trace,
                LocalApiKeys provides container.apiKeyStore,
            ) { AnitabiTheme(appearance = appearance) {
                val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                SystemBars(dark)
                var onboardingComplete by remember {
                    mutableStateOf(container.appSettingsStore.hasCompletedOnboarding())
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    Crossfade(onboardingComplete, animationSpec = Motion.screen(), label = "first run") { complete ->
                    if (complete) {
                        AppShell(
                            container = container,
                            searchViewModel = searchViewModel,
                            discoveryViewModel = discoveryViewModel,
                            plannerViewModel = plannerViewModel,
                            navigationViewModel = navigationViewModel,
                            appearance = appearance,
                            onAppearanceChange = {
                                appearance = it
                                container.appSettingsStore.setAppearance(it)
                                shareAppearance(it)
                            },
                            imagesEnabled = imagesEnabled,
                            onImagesEnabledChange = { imagesEnabled = it; container.appSettingsStore.setImageMarkersEnabled(it) },
                            darkTheme = dark,
                            finishedTourId = finishedTourId,
                            onFinishShown = { finishedTourId = null },
                        )
                    } else {
                        OnboardingRoute(
                            settingsStore = container.appSettingsStore,
                            onComplete = { onboardingComplete = true },
                        )
                    }
                    }
                    if (onboardingComplete) {
                        BaiduRouteConsentHost(container.baiduRouteConsent)
                        LaunchedEffect(container) {
                            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                container.sourcePolicy.watch(container.appSettingsStore.routeSourceChanges)
                            }
                        }
                    }
                }
            } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        finishedTourId = intent.finishedTourId
    }

    override fun onStart() {
        super.onStart()
        appPagesOnScreen.update { it + 1 }
    }

    override fun onStop() {
        appPagesOnScreen.update { it - 1 }
        super.onStop()
    }

    override fun onDestroy() {
        windowDiagnostics?.close()
        windowDiagnostics = null
        super.onDestroy()
    }
}
