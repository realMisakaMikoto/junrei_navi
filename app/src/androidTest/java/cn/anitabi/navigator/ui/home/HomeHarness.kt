package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.UriHandler
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.data.series.SeriesResult
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoverySeries
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportSnapshot
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.discovery.rescoped
import cn.anitabi.navigator.ui.home.HomeFixture.fixture
import cn.anitabi.navigator.ui.home.HomeFixture.selectionOf
import cn.anitabi.navigator.ui.home.HomeFixture.subjects
import cn.anitabi.navigator.ui.search.RemoteWork
import cn.anitabi.navigator.ui.search.SearchUiState

/** The home screen with a synthetic map and a small model behind it that answers its actions and counts them. */
internal class HomeHarness(
    initial: DiscoveryUiState = fixture(),
    selected: Set<String> = emptySet(),
    imagesEnabled: Boolean = true,
    private val ongoing: OngoingTrip? = null,
) {
    var state by mutableStateOf(initial)
    var selectedIds by mutableStateOf(selected)
    var query by mutableStateOf("")
    var imagesEnabled by mutableStateOf(imagesEnabled)
    var remoteWorks by mutableStateOf(emptyMap<Long, RemoteWork>())
    var addAllRequests = 0
    var planRequests = 0
    var retryRequests = 0
    var refreshRequests = 0
    var locateRequests = 0
    var resumeRequests = 0
    var bangumiRequests = 0
    var messagesShown = 0
    var seriesRetries = 0
    var totalFakeMaps = 0
    val openedUris = mutableListOf<String>()
    var opensUris = true
    val uriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            require(opensUris) { "No app takes the address" }
            openedUris += uri
        }
    }

    fun open(panel: DiscoveryPanel, series: SeriesResult? = null) {
        val found = (panel as? DiscoveryPanel.Subject)?.takeIf { series != null }?.let { DiscoverySeries(it.subjectId, series) }
        state = state.copy(panel = state.panel.open(panel), series = found).rescoped()
    }

    /** What the view model makes of a tap on a spot where several places lie. */
    fun openSpot(ids: List<String>) {
        val panel = state.panel.forget(DiscoveryPanel.Overlap).openFromMap(DiscoveryPanel.Overlap)
        state = state.copy(overlapIds = ids, panel = panel).rescoped()
    }
    private fun pin(ids: List<Long>) { state = state.copy(pinnedSubjectIds = ids).rescoped() }
    private fun toggle(id: String) { selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id }
    private fun missingIds(subjectId: Long) = subjects.first { it.id == subjectId }.pointIds.filter { it !in selectedIds }

    @Composable
    fun Content(dark: Boolean) {
        MapHomeScreen(
            ui = HomeUi(
                discovery = state,
                selection = selectionOf(selectedIds).copy(query = query, remoteWorks = remoteWorks),
                ongoing = ongoing,
                imagesEnabled = imagesEnabled,
                darkTheme = dark,
                // Synthetic split: low longitudes in Japan, high ones in mainland China.
                classify = { if (it.longitude < 12) TerritoryRegion.JAPAN else TerritoryRegion.MAINLAND_CHINA },
            ),
            actions = HomeActions(
                onDetent = { detent ->
                    state = state.copy(panel = state.panel.remember(state.panel.current.key, state.panel.presentation.copy(detent = detent)))
                },
                onPanelPresentation = { key, reported ->
                    state = state.copy(panel = state.panel.remember(key, state.panel.withListPosition(key, reported)))
                },
                onBack = { state = state.copy(panel = state.panel.back()).rescoped() },
                onSetPinned = { ids, pinned -> pin(if (pinned) (state.pinnedSubjectIds + ids).distinct() else state.pinnedSubjectIds - ids.toSet()) },
                onClearPins = { pin(emptyList()) },
                onOpenShown = { open(DiscoveryPanel.Shown) },
                onAutoSeries = { state = state.copy(autoSeries = it) },
                onRetrySeries = { seriesRetries++ },
                onOpenSearch = { open(DiscoveryPanel.Search) },
                onQuery = { query = it },
                onSearchBangumi = { bangumiRequests++ },
                onSubject = { open(DiscoveryPanel.Subject(it)) },
                onPoint = { id, _ -> open(DiscoveryPanel.Point(id)) },
                onTogglePoint = { toggle(it.id) },
                onToggleRemotePoint = { work, place -> toggle("${work.subjectId}::${place.id}") },
                onRemoveSelected = { toggle(it) },
                onOpenTrip = { open(DiscoveryPanel.Trip) },
                onOpenTrips = { open(DiscoveryPanel.Trips) },
                onGroupByEpisode = { state = state.copy(groupByEpisode = it) },
                onAddAll = { id -> addAllRequests++; missingIds(id).also { selectedIds = selectedIds + it }.size },
                onRemoveAll = { id -> chosenPointIds(id, selectedIds).also { selectedIds = selectedIds - it }.size },
                onPlan = { planRequests++ },
                onImagesEnabled = { imagesEnabled = it },
                onLocate = { locateRequests++ },
                onResumeNavigation = { resumeRequests++ },
                onRefresh = { refreshRequests++ },
                onMessageShown = { messagesShown++; state = state.copy(message = null) },
                onRetryMap = { retryRequests++; state = state.copy(listMode = false, mapFailed = false) },
            ),
            mapContent = { modifier ->
                DisposableEffect(Unit) {
                    totalFakeMaps++
                    onDispose { }
                }
                Box(modifier.background(Color.LightGray))
            },
        )
    }
}

/** Works and places the home screen is tested with. */
internal object HomeFixture {
    const val POINTS_PER_SUBJECT = 16
    const val SUBJECT_101 = "Synthetic Subject 101"
    const val SOURCE_URL = "https://example.com/synthetic-source"
    const val MISSING_DETAILS = "102::point-missing"

    fun id(subject: Long, index: Int) = "$subject::point-$index"

    // No downloaded names, coordinates, images, or provider responses are used.
    val points = listOf(101L, 102L).flatMap { subject ->
        (0 until POINTS_PER_SUBJECT).map { index ->
            DiscoveryPoint(
                subject, "point-$index", GeoPoint(0.0, index.toDouble()),
                name = "Synthetic Point $subject-$index", detailsVersion = "fixture",
                groupName = if (index < 8) "Synthetic Group A" else "Synthetic Group B",
                episode = if (index < 8) "1" else "2",
                source = "Synthetic source", sourceUrl = SOURCE_URL,
            )
        }
    } + DiscoveryPoint(102L, "point-missing", GeoPoint(0.0, 3.5))
    val subjects = listOf(101L, 102L).map { id ->
        DiscoverySubject(Anime(id, "Synthetic Subject $id"), city = "Test City", pointIds = points.filter { it.subjectId == id }.map { it.id })
    }

    fun fixture(): DiscoveryUiState {
        val snapshot = DiscoverySnapshot("fixture", 1, 2, subjects, points, loadedPages = setOf(0), endVersionVerified = true)
        return DiscoveryUiState(
            data = DiscoveryState(snapshot = snapshot, initialized = true),
            pointsById = points.associateBy { it.id },
            viewportSnapshot = DiscoveryViewportSnapshot(DiscoveryViewportToken(), points.map { it.id }.toSet()),
            recentSubjectIds = listOf(102),
        )
    }

    /** The shared selection as SearchViewModel holds it: per-work data plus scoped point ids. */
    fun selectionOf(scopedIds: Set<String>): SearchUiState {
        if (scopedIds.isEmpty()) return SearchUiState()
        val bySubject = subjects.filter { subject -> scopedIds.any { it.startsWith("${subject.id}::") } }
        return SearchUiState(
            selectedAnimeData = bySubject.associate { subject ->
                subject.id to PilgrimageData(
                    subject.anime,
                    points.filter { it.subjectId == subject.id }.map { it.toPilgrimagePoint().copy(id = it.rawId) },
                    subject.pointIds.size,
                )
            },
            selectedPointIds = scopedIds,
        )
    }
}
