package cn.anitabi.navigator.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.data.images.CoverSheet
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.discovery.LocalCoverSheet
import cn.anitabi.navigator.ui.discovery.subjectSelection
import cn.anitabi.navigator.ui.search.SearchViewModel
import cn.anitabi.navigator.ui.trips.SavedTripsViewModel
import kotlinx.coroutines.awaitCancellation

/** Connects the home screen to the shared view models. */
@Composable
fun MapHomeRoute(
    viewModel: DiscoveryViewModel,
    selection: SearchViewModel,
    savedTrips: SavedTripsViewModel,
    placesInNoTrip: Int,
    ongoing: OngoingTrip?,
    imagesEnabled: Boolean,
    darkTheme: Boolean,
    classify: (GeoPoint) -> TerritoryRegion?,
    onImagesEnabled: (Boolean) -> Unit,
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
    val previewPrefs = remember(context) { context.getSharedPreferences("map_layers", android.content.Context.MODE_PRIVATE) }
    var previews by remember { mutableStateOf(previewPrefs.getBoolean("scene_previews", true)) }
    var locateHelp by rememberSaveable { mutableStateOf<LocateHelp?>(null) }
    val locate = rememberLocateAction(onHelp = { locateHelp = it }, onLocate = { viewModel.locate() })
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
            DiscoveryPanel.Trips -> if (savedTrips.state.value.failed) savedTrips.refresh()
            // A list-only work is not kept across process death; its card has nothing to show.
            is DiscoveryPanel.RemoteWork -> if (panel.subjectId !in selection.state.value.remoteWorks) viewModel.backPanel()
            else -> Unit
        }
    }
    LaunchedEffect(savedTrips, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { savedTrips.follow() }
    }

    val snapshot = state.data.snapshot
    val workOnMap = workNowOnMap(panel, selected.remoteWorks, snapshot)
    LaunchedEffect(workOnMap) {
        if (workOnMap != null) {
            viewModel.backPanel()
            viewModel.openSubject(workOnMap)
        }
    }
    val togglePoint: (DiscoveryPoint) -> Unit = { point ->
        snapshot?.subjects?.find { it.id == point.subjectId }?.let { subject ->
            selection.toggleDiscoveryPoint(subject.anime, point.toPilgrimagePoint().copy(id = point.rawId))
        }
    }
    val actions = remember(
        viewModel, selection, savedTrips, snapshot, selected, locate, onPlan, onSavedTrip, onResumeNavigation, onSettings, onImagesEnabled,
    ) {
        HomeActions(
            onDetent = viewModel::setDetent,
            onPanelPresentation = { key, reported ->
                viewModel.rememberPanel(key, viewModel.state.value.panel.withListPosition(key, reported))
            },
            onBack = viewModel::backPanel,
            onOpenSearch = { selection.startSearch(); viewModel.openSearch() },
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
            onSetPinned = viewModel::setPinned,
            onClearPins = viewModel::clearPins,
            onOpenShown = viewModel::openShown,
            onAutoSeries = viewModel::setAutoSeries,
            onRetrySeries = viewModel::retrySeries,
            onPoint = viewModel::openPoint,
            onOverlap = viewModel::openOverlap,
            onCity = viewModel::openCity,
            onTogglePoint = togglePoint,
            // Tapped twice before the list is drawn again, the cross still takes the place out.
            onRemoveSelected = { selection.removeSelections(setOf(it)) },
            onToggleRemotePoint = selection::toggleDiscoveryPoint,
            onAddShots = { id, group ->
                val work = snapshot?.subjects?.find { it.id == id }
                val missing = group.filter { it.subjectId == id && it.id !in selection.state.value.selectedPointIds }
                if (work != null && missing.isNotEmpty()) {
                    selection.addSelections(missing.map { work.anime to it.toPilgrimagePoint().copy(id = it.rawId) })
                    missing.size
                } else 0
            },
            onAddAll = { id ->
                val data = snapshot?.subjectSelection(id)
                val missing = data?.let { unselectedPoints(it.points, id, selection.state.value.selectedPointIds) }.orEmpty()
                if (data != null && missing.isNotEmpty()) selection.addSelections(missing.map { data.anime to it })
                missing.size
            },
            onAddAllRemote = { id ->
                val data = selected.remoteWorks[id]?.data
                val missing = data?.let { unselectedPoints(it.points, id, selection.state.value.selectedPointIds) }.orEmpty()
                if (data != null && missing.isNotEmpty()) selection.addSelections(missing.map { data.anime to it })
                missing.size
            },
            onRemoveAll = selection::removeWork,
            onUndoAll = selection::undoWork,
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
            onLocate = locate,
            onResetBearing = viewModel::resetBearing,
            onImagesEnabled = onImagesEnabled,
            onScenePreviews = {
                previews = it
                previewPrefs.edit().putBoolean("scene_previews", it).apply()
            },
            onRetryMap = viewModel::retryMap,
            onRefresh = viewModel::refresh,
            onMessageShown = viewModel::clearMessage,
            onSelectionMessageShown = selection::clearMessage,
            onCameraChanged = viewModel::cameraChanged,
            onManualMove = viewModel::manualMove,
            onMapUnavailable = viewModel::mapUnavailable,
            onMapDetached = viewModel::mapDetached,
            onCameraCommandApplied = viewModel::cameraCommandApplied,
            onViewportInvalidated = { viewModel.invalidateViewport(it) },
            onViewportCalculated = { token, ids -> viewModel.viewportCalculated(token, ids) },
        )
    }
    val sheets = (context.applicationContext as? AnitabiApplication)?.container?.coverSheets
    val showIcons = imagesEnabled && snapshot != null
    var icons by remember(sheets, showIcons) { mutableStateOf<CoverSheet?>(null) }
    LaunchedEffect(lifecycleOwner, sheets, showIcons) {
        if (sheets == null || !showIcons) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val network = context.getSystemService(android.net.ConnectivityManager::class.java)
            sheets.sheets(allowDownload = network?.isActiveNetworkMetered == false).collect { icons = it }
        }
    }
    CompositionLocalProvider(LocalCoverSheet provides icons) {
        MapHomeScreen(
            ui = HomeUi(
                discovery = state,
                search = search,
                selection = selected,
                saved = saved,
                placesInNoTrip = placesInNoTrip,
                ongoing = ongoing,
                imagesEnabled = imagesEnabled,
                scenePreviews = previews,
                darkTheme = darkTheme,
                classify = classify,
            ),
            actions = actions,
        )
    }
    BaiduLocationConsentPrompt()
    locateHelp?.let { help ->
        LocateHelpPrompt(
            help,
            onSolved = {
                locateHelp = null
                locate()
            },
            onDismiss = { locateHelp = null },
        )
    }
}
