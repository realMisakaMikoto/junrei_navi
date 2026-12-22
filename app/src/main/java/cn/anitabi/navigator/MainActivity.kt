package cn.anitabi.navigator

import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.data.network.isPhoneOffline
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.map.LocalApiKeys
import cn.anitabi.navigator.ui.onboarding.OnboardingRoute
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.planner.PlannerViewModel
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.navigation.appPagesOnScreen
import cn.anitabi.navigator.ui.theme.AnitabiTheme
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
            isOffline = { isPhoneOffline(applicationContext) },
        )
    }
    private val plannerViewModel by viewModels<PlannerViewModel> {
        PlannerViewModel.Factory(
            planner = container.tourPlanner,
            repository = container.tourRepository,
            locationProvider = container.locationProvider,
            draftRepository = container.plannerDraftRepository,
            classify = container.territoryClassifier::classify,
            isOffline = { isPhoneOffline(applicationContext) },
        )
    }
    private val navigationViewModel by viewModels<NavigationViewModel> {
        NavigationViewModel.Factory(application, container.tourRepository, container.tourPlanner)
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
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val diagnostics = (application as AnitabiApplication).discoveryDiagnostics
        windowDiagnostics = diagnostics.observeWindow(window)
        enableEdgeToEdge()
        setContent {
            var appearance by remember { mutableStateOf(container.appSettingsStore.appearance()) }
            var imagesEnabled by remember { mutableStateOf(container.appSettingsStore.imageMarkersEnabled()) }
            androidx.compose.runtime.CompositionLocalProvider(
                cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace provides diagnostics.trace,
                LocalApiKeys provides container.apiKeyStore,
            ) { AnitabiTheme(appearance = appearance) {
                val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                // The bars follow the app's own light or dark choice, which can differ from the
                // phone's. On Android 8 and 9 this also picks the navigation bar scrim.
                LaunchedEffect(dark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                        navigationBarStyle = SystemBarStyle.auto(LIGHT_BAR_SCRIM, DARK_BAR_SCRIM) { dark },
                    )
                }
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
                            onAppearanceChange = { appearance = it; container.appSettingsStore.setAppearance(it) },
                            imagesEnabled = imagesEnabled,
                            onImagesEnabledChange = { imagesEnabled = it; container.appSettingsStore.setImageMarkersEnabled(it) },
                            darkTheme = dark,
                        )
                    } else {
                        OnboardingRoute(
                            settingsStore = container.appSettingsStore,
                            onComplete = { onboardingComplete = true },
                        )
                    }
                    }
                }
            } }
        }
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

/** Same scrims androidx.activity uses by default; only the light or dark choice changes. */
private val LIGHT_BAR_SCRIM = Color.argb(0xe6, 0xff, 0xff, 0xff)
private val DARK_BAR_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
