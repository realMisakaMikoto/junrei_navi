package cn.anitabi.navigator.ui.basemap

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.createSavedStateHandle
import cn.anitabi.navigator.core.model.GeoPoint
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.data.discovery.DiscoveryRepository
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.journal.Scene as JournalScene
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.discovery.DiscoveryCameraStore
import cn.anitabi.navigator.ui.discovery.DiscoveryViewModel
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.home.MapHomeScreen
import cn.anitabi.navigator.ui.home.withListPosition
import cn.anitabi.navigator.ui.journal.Book
import cn.anitabi.navigator.ui.journal.BookPages
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.ui.search.SearchViewModel

/** Same discovery, gallery and journal state holders as the ordinary application. The source and
 * location reader are local fixtures and the study never opens the personal journal directory.
 */
@Composable
internal fun rememberStudyBook(): Book {
    val context = LocalContext.current
    val app = (context.applicationContext as AnitabiApplication).container
    val pages: BookPages = viewModel()
    val scope = rememberCoroutineScope()
    val discovery: DiscoveryViewModel = viewModel {
        val saved = createSavedStateHandle()
        DiscoveryViewModel(DiscoveryRepository(StudyData, StudyData, pages.work), object : DiscoveryCameraStore {
            override fun lastCamera() = saved.get<DoubleArray>("study-camera")?.let {
                DiscoveryCameraPosition(GeoPoint(it[0], it[1]), it[2].toFloat(), it[3].toFloat())
            } ?: SampleScene.overview
            override fun saveCamera(camera: DiscoveryCameraPosition) {
                saved["study-camera"] = doubleArrayOf(camera.center.latitude, camera.center.longitude,
                    camera.zoom.toDouble(), camera.bearing.toDouble())
            }
            override fun autoSeries() = false
        }, StudyData, saved, locationSource = StudyData)
    }
    val selection: SearchViewModel = viewModel { SearchViewModel(app.bangumiApi, app.pilgrimageRepository, isOffline = { true }) }
    return remember(app, pages, scope) {
        Book(app, pages, scope, discovery, selection, { false }, {}, {},
            store = JournalStore(context.cacheDir.resolve("offline-page-fixture")))
    }
}

private const val DAY = "study-day"

@Composable
internal fun StudyHome(book: Book, page: StudyPage, open: (StudyPage) -> Unit) {
    val discovery = book.discovery
    val selection = book.search
    val state by discovery.state.collectAsStateWithLifecycle()
    val selected by selection.state.collectAsStateWithLifecycle()
    val results by discovery.searchResults.collectAsStateWithLifecycle()
    var images by rememberSaveable { mutableStateOf(true) }
    var previews by rememberSaveable { mutableStateOf(true) }
    val controls = LocalPageControls.current
    val snapshot = state.data.snapshot
    LaunchedEffect(selected.query) { discovery.updateQuery(selected.query) }
    LaunchedEffect(page, book) {
        if (page == StudyPage.DAY && book.mapPage == null) {
            val ready = book.store.update { journal ->
                if (journal.day(DAY) != null) journal else {
                    val stops = StudyData.points.map { DayStop(JournalScene(it, StudyData.work)) }
                    val day = JournalDay("2027-01-01", stops, zone = "Asia/Shanghai", id = DAY)
                    journal.copy(journeys = journal.journeys + Journey("街角 · 自建日程", listOf(day)))
                }
            }
            if (ready) book.open(Page.Day(DAY))
        }
    }

    MapHomeScreen(
        HomeUi(state, results, selected, imagesEnabled = images, scenePreviews = previews, darkTheme = LocalAppColors.current.isDark),
        HomeActions(
            onDetent = discovery::setDetent,
            onPanelPresentation = { key, reported ->
                discovery.rememberPanel(key, discovery.state.value.panel.withListPosition(key, reported))
            },
            onBack = discovery::backPanel,
            onOpenSearch = { selection.startSearch(); discovery.openSearch() },
            onQuery = selection::updateQuery,
            onSubject = discovery::openSubject,
            onSetPinned = discovery::setPinned,
            onClearPins = discovery::clearPins,
            onOpenShown = discovery::openShown,
            onPoint = discovery::openPoint,
            onOverlap = discovery::openOverlap,
            onCity = discovery::openCity,
            onTogglePoint = { point ->
                snapshot?.subjects?.find { it.id == point.subjectId }?.let { work ->
                    selection.toggleDiscoveryPoint(work.anime, point.toPilgrimagePoint().copy(id = point.rawId))
                }
            },
            onRemoveSelected = { selection.removeSelections(setOf(it)) },
            onAddAll = { id ->
                val subject = snapshot?.subjects?.find { it.id == id }
                val points = snapshot?.points.orEmpty().filter { it.subjectId == id && it.id !in selected.selectedPointIds }
                if (subject != null) selection.addSelections(points.map { subject.anime to it.toPilgrimagePoint().copy(id = it.rawId) })
                points.size
            },
            onAddShots = { id, points ->
                val subject = snapshot?.subjects?.find { it.id == id }
                val add = points.filter { it.subjectId == id && it.id !in selected.selectedPointIds }
                if (subject != null) selection.addSelections(add.map { subject.anime to it.toPilgrimagePoint().copy(id = it.rawId) })
                add.size
            },
            onRemoveAll = selection::removeWork,
            onUndoAll = selection::undoWork,
            onFitSubject = { id -> snapshot?.subjects?.find { it.id == id }?.let { discovery.fitAll(it.pointIds.toSet()) } },
            onGroupByEpisode = discovery::setGroupByEpisode,
            onOpenTrip = discovery::openTrip,
            onClearTrip = selection::clearSelection,
            onPlan = { open(StudyPage.PREVIEW) },
            onOpenTrips = { open(StudyPage.SAVED) },
            onSettings = { controls.options = true },
            onLocate = { discovery.locate() },
            onResetBearing = discovery::resetBearing,
            onImagesEnabled = { images = it },
            onScenePreviews = { previews = it },
            onRetryMap = discovery::retryMap,
            onMessageShown = discovery::clearMessage,
            onSelectionMessageShown = selection::clearMessage,
            onCameraChanged = discovery::cameraChanged,
            onManualMove = discovery::manualMove,
            onMapUnavailable = discovery::mapUnavailable,
            onMapDetached = discovery::mapDetached,
            onCameraCommandApplied = discovery::cameraCommandApplied,
            onViewportInvalidated = { discovery.invalidateViewport(it) },
            onViewportCalculated = discovery::viewportCalculated,
        ),
    )
}
