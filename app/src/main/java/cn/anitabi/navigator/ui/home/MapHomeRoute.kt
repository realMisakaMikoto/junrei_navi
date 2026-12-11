package cn.anitabi.navigator.ui.home

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.subjectSelection
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.trips.SavedTripsViewModel
import kotlinx.coroutines.awaitCancellation

/** Same page the settings screen links for AMap; opened only on the user's tap. */
private const val AMAP_POLICY_URL = "https://lbs.amap.com/api/android-sdk/summary"

/** Connects the home screen to the shared view models. */
@Composable
fun MapHomeRoute(
    viewModel: DiscoveryViewModel,
    selection: SearchViewModel,
    savedTrips: SavedTripsViewModel,
    ongoing: OngoingTrip?,
    privacyReady: Boolean,
    imagesEnabled: Boolean,
    darkTheme: Boolean,
    classify: (GeoPoint) -> TerritoryRegion?,
    onImagesEnabled: (Boolean) -> Unit,
    onAmapConsent: () -> Unit,
    onPlan: () -> Unit,
    onSavedTrip: (String) -> Unit,
    onResumeNavigation: () -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val search by viewModel.searchResults.collectAsStateWithLifecycle()
    val selected by selection.state.collectAsStateWithLifecycle()
    val saved by savedTrips.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.locate()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, state.listMode) {
        if (state.listMode) {
            viewModel.setMapLocationActive(false)
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.setMapLocationActive(true)
            viewModel.initializeLocation(AndroidLocationProvider.hasLocationPermission(context))
            try { awaitCancellation() } finally { viewModel.setMapLocationActive(false) }
        }
    }
    // The home card lists nearby spots as soon as a location is known.
    val hasLocation = state.location != null
    LaunchedEffect(hasLocation) { if (hasLocation) viewModel.setNearby(true) }
    LaunchedEffect(selected.query) { viewModel.updateQuery(selected.query) }
    val panel = state.panel.current
    LaunchedEffect(panel) {
        when (panel) {
            DiscoveryPanel.Trips -> savedTrips.refresh()
            // A list-only work is not kept across process death; its card has nothing to show.
            is DiscoveryPanel.RemoteWork -> if (panel.subjectId !in selection.state.value.remoteWorks) viewModel.backPanel()
            else -> Unit
        }
    }
    LaunchedEffect(Unit) { if (!savedTrips.state.value.loaded) savedTrips.refresh() }

    val snapshot = state.data.snapshot
    val togglePoint: (DiscoveryPoint) -> Unit = { point ->
        snapshot?.subjects?.find { it.id == point.subjectId }?.let { subject ->
            selection.toggleDiscoveryPoint(subject.anime, point.toPilgrimagePoint().copy(id = point.rawId))
        }
    }
    val actions = remember(viewModel, selection, savedTrips, snapshot, selected, onPlan, onSavedTrip, onResumeNavigation, onSettings, onImagesEnabled, onAmapConsent) {
        HomeActions(
            onDetent = viewModel::setDetent,
            onPanelPresentation = viewModel::rememberPanel,
            onBack = viewModel::backPanel,
            onOpenSearch = viewModel::openSearch,
            onQuery = selection::updateQuery,
            onSearchBangumi = selection::search,
            onBangumiWork = { anime ->
                if (snapshot?.subjects?.any { it.id == anime.subjectId } == true) viewModel.openSubject(anime.subjectId)
                else {
                    selection.openRemoteWork(anime)
                    viewModel.openRemoteWorkLayer(anime.subjectId)
                }
            },
            onSubject = { viewModel.openSubject(it) },
            // The cover is already in view; fitting the whole work would yank the camera away.
            onMapWork = { viewModel.openSubject(it, focus = false) },
            onPoint = viewModel::openPoint,
            onOverlap = viewModel::openOverlap,
            onCity = viewModel::openCity,
            onTogglePoint = togglePoint,
            onRemoveSelected = selection::togglePoint,
            onToggleRemotePoint = selection::toggleDiscoveryPoint,
            onAddAll = { id ->
                val data = snapshot?.subjectSelection(id)
                val missing = data?.let { unselectedPoints(it.points, id, selected.selectedPointIds) }.orEmpty()
                if (data != null && missing.isNotEmpty()) selection.addSelections(missing.map { data.anime to it })
                missing.size
            },
            onAddAllRemote = { id ->
                val data = selected.remoteWorks[id]?.data
                val missing = data?.let { unselectedPoints(it.points, id, selected.selectedPointIds) }.orEmpty()
                if (data != null && missing.isNotEmpty()) selection.addSelections(missing.map { data.anime to it })
                missing.size
            },
            onFitSubject = { id -> snapshot?.subjects?.find { it.id == id }?.let { viewModel.fitAll(it.pointIds.toSet()) } },
            onGroupByEpisode = viewModel::setGroupByEpisode,
            onRetryDetails = viewModel::retrySubjectDetails,
            onRetryRemote = { selection.openRemoteWork(it, retry = true) },
            onOpenTrip = viewModel::openTrip,
            onClearTrip = selection::clearSelection,
            onPlan = onPlan,
            onOpenTrips = viewModel::openTrips,
            onSavedTrip = onSavedTrip,
            onRetrySavedTrips = savedTrips::refresh,
            onResumeNavigation = onResumeNavigation,
            onSettings = onSettings,
            onLocate = {
                if (AndroidLocationProvider.hasLocationPermission(context)) viewModel.locate()
                else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            onResetBearing = viewModel::resetBearing,
            onProvider = viewModel::selectProvider,
            onImagesEnabled = onImagesEnabled,
            onAmapConsent = onAmapConsent,
            onAmapPolicy = { runCatching { uriHandler.openUri(AMAP_POLICY_URL) } },
            onRetryMap = viewModel::retryMap,
            onRefresh = viewModel::refresh,
            onMessageShown = viewModel::clearMessage,
            onCameraChanged = viewModel::cameraChanged,
            onManualMove = {
                viewModel.manualMove()
                // Dragging the map tucks the card away, as other map apps do.
                if (viewModel.state.value.panel.presentation.detent == PanelDetent.HALF) viewModel.collapseCurrent()
            },
            onMapUnavailable = viewModel::mapUnavailable,
            onMapDetached = viewModel::mapDetached,
            onCameraCommandApplied = viewModel::cameraCommandApplied,
            onViewportInvalidated = { viewModel.invalidateViewport(it) },
            onViewportCalculated = { token, ids -> viewModel.viewportCalculated(token, ids) },
        )
    }
    MapHomeScreen(
        ui = HomeUi(
            discovery = state,
            search = search,
            selection = selected,
            saved = saved,
            ongoing = ongoing,
            privacyReady = privacyReady,
            imagesEnabled = imagesEnabled,
            darkTheme = darkTheme,
            classify = classify,
        ),
        actions = actions,
    )
}
