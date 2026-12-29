package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.discovery.DiscoveryCity
import cn.anitabi.navigator.ui.discovery.DiscoverySearchResults
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.PanelPresentation
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.trips.SavedTripsState

/**
 * The trip the app still has in hand: it leads the way, or gets ready to, or the user has paused it.
 * One that could not go on and only has a message to read is not [isUnderWay], and [isUnstarted] when
 * it could not even begin.
 */
data class OngoingTrip(
    val tourId: String,
    val title: String,
    val done: Int,
    val total: Int,
    val isUnderWay: Boolean = true,
    val isPaused: Boolean = false,
    val isUnstarted: Boolean = false,
)

/** Everything the home screen draws. Built by [MapHomeRoute]; tests build it directly. */
data class HomeUi(
    val discovery: DiscoveryUiState,
    val search: DiscoverySearchResults = DiscoverySearchResults(),
    val selection: SearchUiState = SearchUiState(),
    val saved: SavedTripsState = SavedTripsState(),
    /** Chosen places that no saved trip has yet, offered as the plan to finish. */
    val placesInNoTrip: Int = 0,
    val ongoing: OngoingTrip? = null,
    val imagesEnabled: Boolean = true,
    val darkTheme: Boolean = false,
    val classify: (GeoPoint) -> TerritoryRegion? = { null },
    val scenePreviews: Boolean = true,
)

/**
 * Every user action on the home screen. Defaults do nothing so UI tests can
 * pass only what they observe.
 */
class HomeActions(
    val onDetent: (PanelDetent) -> Unit = {},
    val onPanelPresentation: (String, PanelPresentation) -> Unit = { _, _ -> },
    val onBack: () -> Unit = {},
    val onOpenSearch: () -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onSearchBangumi: () -> Unit = {},
    val onBangumiWork: (Anime) -> Unit = {},
    val onSubject: (Long) -> Unit = {},
    val onSetPinned: (subjectIds: Collection<Long>, pinned: Boolean) -> Unit = { _, _ -> },
    val onClearPins: () -> Unit = {},
    val onOpenShown: () -> Unit = {},
    val onAutoSeries: (Boolean) -> Unit = {},
    val onRetrySeries: () -> Unit = {},
    val onPoint: (id: String, fromMap: Boolean) -> Unit = { _, _ -> },
    val onOverlap: (List<String>) -> Unit = {},
    val onCity: (DiscoveryCity) -> Unit = {},
    val onTogglePoint: (DiscoveryPoint) -> Unit = {},
    val onRemoveSelected: (String) -> Unit = {},
    val onToggleRemotePoint: (Anime, PilgrimagePoint) -> Unit = { _, _ -> },
    val onAddAll: (Long) -> Int = { 0 },
    val onAddShots: (Long, List<DiscoveryPoint>) -> Int = { _, _ -> 0 },
    val onAddAllRemote: (Long) -> Int = { 0 },
    val onRemoveAll: (Long) -> Int = { 0 },
    val onUndoAll: (Long) -> Int = { 0 },
    val onFitSubject: (Long) -> Unit = {},
    val onGroupByEpisode: (Boolean) -> Unit = {},
    val onRetryDetails: (Long) -> Unit = {},
    val onRetryRemote: (Anime) -> Unit = {},
    val onOpenTrip: () -> Unit = {},
    val onClearTrip: () -> Unit = {},
    val onPlan: () -> Unit = {},
    val onOpenTrips: () -> Unit = {},
    val onSavedTrip: (String) -> Unit = {},
    val onRetrySavedTrips: () -> Unit = {},
    val onResumeNavigation: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onLocate: () -> Unit = {},
    val onResetBearing: () -> Unit = {},
    val onImagesEnabled: (Boolean) -> Unit = {},
    val onScenePreviews: (Boolean) -> Unit = {},
    val onRetryMap: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
    val onSelectionMessageShown: () -> Unit = {},
    val onVisibleIds: (Set<String>) -> Unit = {},
    val onCameraChanged: (DiscoveryCameraPosition) -> Unit = {},
    val onManualMove: () -> Unit = {},
    val onMapUnavailable: () -> Unit = {},
    val onMapDetached: () -> Unit = {},
    val onCameraCommandApplied: (Long, DiscoveryCameraPosition) -> Unit = { _, _ -> },
    val onViewportInvalidated: (DiscoveryViewportInvalidation) -> Unit = {},
    val onViewportCalculated: (DiscoveryViewportToken, Set<String>) -> Boolean = { _, _ -> false },
)
