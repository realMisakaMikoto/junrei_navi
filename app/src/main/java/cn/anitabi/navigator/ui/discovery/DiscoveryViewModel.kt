package cn.anitabi.navigator.ui.discovery

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.annotation.MainThread
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoveryRepository
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.measure
import cn.anitabi.navigator.data.series.SeriesLookup
import cn.anitabi.navigator.data.series.SeriesResult
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import cn.anitabi.navigator.data.places.AreaIndex
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class DiscoveryUiState(
    val data: DiscoveryState = DiscoveryState(),
    val dataPreparing: Boolean = false,
    val mapPoints: List<DiscoveryMapPoint> = emptyList(),
    val mapDataVersion: String = "",
    val pointsById: Map<String, DiscoveryPoint> = emptyMap(),
    val areas: PointAreas? = null,
    val scope: DiscoveryScope = DiscoveryScope(),
    /** Every pinned work, also one the current data does not have. */
    val pinnedSubjectIds: List<Long> = emptyList(),
    /** Opening a work brings its series along. */
    val autoSeries: Boolean = true,
    /** The series of the open work; null when none is open or [autoSeries] is off. */
    val series: DiscoverySeries? = null,
    val viewportToken: DiscoveryViewportToken = DiscoveryViewportToken(),
    val viewportSnapshot: DiscoveryViewportSnapshot? = null,
    /** The places in view when the map last came to rest under the home card. */
    val lastAreaIds: Set<String> = emptySet(),
    val panel: DiscoveryPanelState = DiscoveryPanelState(),
    val overlapIds: List<String> = emptyList(),
    val listMode: Boolean = false,
    val nearby: Boolean = false,
    val nearbyRevision: Long = 0,
    val nearbyResult: DiscoveryNearbyResult? = null,
    val location: GeoPoint? = null,
    /** How exact [location] is, in meters; null when the platform did not say. */
    val locationAccuracyMeters: Double? = null,
    /** When [location] was read, on the view model's clock. */
    val locationCapturedAtMillis: Long? = null,
    /** No read could renew [location] since, so it is where the user was a moment ago. */
    val isLocationStale: Boolean = false,
    /** The map may draw [location]; a paused map keeps it for lists only. */
    val locationShown: Boolean = false,
    /** Where the nearby list was last measured from; it follows [location] in steps, not every second. */
    val nearbyAnchor: GeoPoint? = null,
    /** A fix has been shown on the map once, so the map has something to show without the index. */
    val locationEstablished: Boolean = false,
    val locating: Boolean = false,
    val cameraCommand: DiscoveryCameraCommand? = null,
    /** Where the map last came to rest. */
    val camera: DiscoveryCameraPosition? = null,
    val message: String? = null,
    val groupByEpisode: Boolean = false,
    /** The map view failed to load; the home card offers a retry instead of a list. */
    val mapFailed: Boolean = false,
    val recentSubjectIds: List<Long> = emptyList(),
) {
    private val currentViewport: DiscoveryViewportSnapshot? get() = viewportSnapshot?.takeIf { viewportIsCurrent(it.token) }
    /** The places in view for certain: none from the moment something moves until the map is read again. */
    val visibleIds: Set<String> get() = currentViewport?.visibleIds.orEmpty()
    val canSelectViewport: Boolean get() = visibleIds.isNotEmpty()
    /** The places the home card speaks of. While the map moves they are those from before, so its works do not blink. */
    val areaIds: Set<String> get() = currentViewport?.visibleIds ?: lastAreaIds
    val nearbyKey: DiscoveryNearbyKey? get() = (nearbyAnchor ?: location)?.takeIf { nearby && location != null }
        // Only the home card lists them, where no work is open; opening one must not sort them again.
        ?.let { DiscoveryNearbyKey(nearbyRevision, it, scope.pinnedIds) }
    val currentNearby: DiscoveryNearbyResult? get() = nearbyResult?.takeIf { it.key == nearbyKey }
    val nearbyPreparing: Boolean get() = nearbyKey != null && currentNearby == null

    /**
     * What the nearby list shows. While a new position is being measured this is the list from a
     * few steps back, so the list of someone on the move never blinks; its distances are off by no
     * more than those steps. Other places, other filters or a jump across town start over.
     */
    val shownNearby: DiscoveryNearbyResult?
        get() {
            val key = nearbyKey ?: return null
            return nearbyResult?.takeIf { old ->
                old.key == key || old.key.revision == key.revision && old.key.filters == key.filters &&
                    TourOptimizer.haversineMeters(old.key.location, key.location) <= NEARBY_KEEP_METERS
            }
        }

    /** The map draws [location] as a rough position: it is coarse, or no read could renew it. */
    val isLocationApproximate: Boolean
        get() = isLocationStale || (locationAccuracyMeters ?: 0.0) > ROUGH_LOCATION_ACCURACY_METERS
}

private const val NANOS_PER_MILLI = 1_000_000L

class DiscoveryViewModel(
    private val repository: DiscoveryRepository,
    private val preferences: DiscoveryCameraStore,
    private val locationProvider: CurrentLocationProvider,
    private val savedState: SavedStateHandle,
    private val locationSource: DiscoveryLocationSource = DiscoveryLocationSource.fromFresh(locationProvider::currentLocation),
    private val trace: DiscoveryLoadTrace = DiscoveryLoadTrace(),
    private val preparationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val nearbyDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /**
     * The clock the age of the own point is counted on. The app passes one that keeps running
     * while the phone sleeps; this default stops then, which is enough for tests.
     */
    private val elapsedMillis: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
    private val seriesLookup: SeriesLookup = SeriesLookup.None,
    offlineIndex: Flow<DiscoverySnapshot?>? = null,
    areas: Flow<AreaIndex?>? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DiscoveryUiState(
        panel = savedState.restoredPanels(),
        overlapIds = savedState.restoredOverlapIds(),
        pinnedSubjectIds = preferences.pinnedSubjects(),
        autoSeries = preferences.autoSeries(),
        recentSubjectIds = preferences.recentSubjects(),
    ))
    val state = mutableState.asStateFlow()
    private val search = DiscoverySearch(viewModelScope, state.map { it.data.snapshot }, trace, preparationDispatcher,
        areas = state.map { if (areas == null) null else it.areas ?: PointAreas.Empty }) {
        state.value.camera?.center
    }
    val searchResults = search.results
    internal val pickIndex = search.pickIndex
    internal fun preparePickSearch() = search.prepare()
    private var preparedData: PreparedDiscoveryData? = null
    private var preparingSnapshot: DiscoverySnapshot? = null
    private var preparation: Deferred<PreparedDiscoveryData>? = null
    private var sequence = 0L
    private var initialLocationAttempted = false
    private var cameraIntent = 0L
    private var foreground = true
    private var mapLocationActive = false
    private var locationTrackingEnabled = false
    private var locationGeneration = 0L
    /** The own position is still to be shown; null once there is an answer. */
    private var pendingLocate: PendingLocate? = null
    private var locateJob: Job? = null
    private var locationTrackingJob: Job? = null
    private var seriesJob: Job? = null

    init {
        val last = preferences.lastCamera()
        if (last != null) mutableState.update {
            it.copy(camera = last, cameraCommand = restore(last)).invalidatedViewport(DiscoveryViewportInvalidation.CAMERA)
        }
        viewModelScope.launch { repository.initialize() }
        if (areas != null) viewModelScope.launch {
            state.map { it.nearbyRevision }.distinctUntilChanged().combine(areas) { revision, index -> revision to index }
                .collectLatest { (revision, index) ->
                    val snapshot = state.value.data.snapshot ?: return@collectLatest
                    val result = withContext(preparationDispatcher) {
                        index?.let { PointAreas.from(snapshot.points, it) { coroutineContext.ensureActive() } }
                    }
                    mutableState.update { if (it.nearbyRevision == revision) it.copy(areas = result ?: PointAreas.Empty) else it }
                }
        }
        viewModelScope.launch {
            val source = if (offlineIndex == null) repository.state else repository.state.combine(offlineIndex) { live, saved ->
                if (live.snapshot != null || saved == null) live else live.copy(snapshot = saved)
            }
            source.collectLatest { data ->
                val snapshot = data.snapshot
                val previous = preparedData
                val affectsViewport = snapshot?.version != previous?.snapshot?.version ||
                    snapshot?.points !== previous?.snapshot?.points || snapshot?.subjects !== previous?.snapshot?.subjects
                if (affectsViewport) mutableState.update {
                    it.copy(dataPreparing = true).invalidatedViewport(DiscoveryViewportInvalidation.DATA)
                }
                val prepared = if (snapshot == null) {
                    preparation?.cancel()
                    preparation = null
                    preparingSnapshot = null
                    null
                } else if (previous?.snapshot === snapshot) previous else prepareCurrentData(snapshot, previous)
                // Commit only after withContext's cancellation check; workers never mutate shared caches.
                preparedData = prepared
                mutableState.update { current -> val next = current.copy(
                    data = data, dataPreparing = false,
                    mapPoints = prepared?.mapPoints.orEmpty(), pointsById = prepared?.pointsById.orEmpty(),
                    mapDataVersion = prepared?.mapDataVersion.orEmpty(),
                    nearbyRevision = prepared?.nearbyRevision ?: 0,
                    areas = if (areas == null) null else if (prepared?.nearbyRevision == current.nearbyRevision)
                        current.areas ?: PointAreas.Empty else PointAreas.Empty,
                ).rescoped()
                    val shownChanged = next.scope.shownIds != current.scope.shownIds
                    if (affectsViewport || shownChanged || next.mapDataVersion != current.mapDataVersion)
                        next.invalidatedViewport(DiscoveryViewportInvalidation.DATA, filtersChanged = shownChanged) else next
                }
                followSeries()
            }
        }
        viewModelScope.launch {
            state.map { it.nearbyKey }.distinctUntilChanged().collectLatest { key ->
                if (key == null) return@collectLatest
                val captured = state.value
                if (captured.nearbyKey != key || captured.currentNearby != null) return@collectLatest
                val result = withContext(nearbyDispatcher) {
                    calculateDiscoveryNearby(captured.pointsById.values, key, trace) { coroutineContext.ensureActive() }
                }
                mutableState.update { current ->
                    if (current.nearbyKey == key) current.copy(nearbyResult = result) else current
                }
            }
        }
    }

    private suspend fun prepareCurrentData(snapshot: DiscoverySnapshot, previous: PreparedDiscoveryData?): PreparedDiscoveryData {
        val pending = preparingSnapshot
        val sameCoordinates = pending != null && pending.version == snapshot.version &&
            (pending.points === snapshot.points || withContext(preparationDispatcher) {
                pending.points.size == snapshot.points.size && pending.points.indices.all { index ->
                    currentCoroutineContext().ensureActive()
                    val before = pending.points[index]
                    val after = snapshot.points[index]
                    before.id == after.id && before.coordinate == after.coordinate
                }
            })
        if (!sameCoordinates || preparation == null) {
            preparation?.cancel()
            preparingSnapshot = snapshot
            // Metadata collectors may cancel their await; coordinate work belongs to the VM lifecycle.
            preparation = viewModelScope.async(preparationDispatcher) {
                prepareDiscoveryData(snapshot, previous, trace) { coroutineContext.ensureActive() }
            }
        }
        val work = requireNotNull(preparation)
        val classified = work.await()
        val current = if (classified.snapshot === snapshot) classified else withContext(preparationDispatcher) {
            prepareDiscoveryData(snapshot, classified, trace) { coroutineContext.ensureActive() }
        }
        currentCoroutineContext().ensureActive()
        if (preparation === work) {
            preparation = null
            preparingSnapshot = null
        }
        return current
    }

    fun setForeground(foreground: Boolean) {
        this.foreground = foreground
        if (!foreground) {
            invalidateViewport(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
            stopLocationWork()
        } else resumeLocationWork()
        repository.setForeground(foreground)
    }
    fun refresh() = repository.refresh(force = true)
    fun retrySubjectDetails(subjectId: Long) { viewModelScope.launch { repository.ensureSubjectDetails(subjectId) } }
    fun updateQuery(text: String) = search.updateQuery(text)

    fun initializeLocation(hasPermission: Boolean) {
        if (!hasPermission) {
            initialLocationAttempted = true
            locationTrackingEnabled = false
            pendingLocate = null
            // First, so that the map does not go the rest of the way to a point it may not show.
            mutableState.update { it.withoutOwnPoint().withoutLocate() }
            stopLocationWork()
            return
        }
        if (initialLocationAttempted) return
        initialLocationAttempted = true
        locate(initial = true)
    }

    fun locate(initial: Boolean = false) {
        if (state.value.locating || !foreground) return
        locationTrackingEnabled = true
        // A refinement from an earlier tap may still be running after the map already moved.
        locateJob?.cancel()
        locationTrackingJob?.cancel()
        locationTrackingJob = null
        // Whoever asks for the own position is done with where they had taken the map.
        if (!initial) savedState.userMovedMap = false
        val request = PendingLocate(initial, ++locationGeneration, ++cameraIntent)
        pendingLocate = request
        mutableState.update { it.copy(locating = true, message = null).invalidatedViewport(DiscoveryViewportInvalidation.CAMERA) }
        locateJob = viewModelScope.launch {
            try {
                runLocate(request)
            } finally {
                if (request.generation == locationGeneration) {
                    locateJob = null
                    startLocationTracking(delayFirst = true)
                }
            }
        }
    }

    /**
     * A cached fix moves the map at once; the fresh read then refines it or is the only read.
     * When that only read finds no signal, the last fix the system still holds is shown instead.
     */
    private suspend fun runLocate(request: PendingLocate) {
        val quick = readLocation(RECENT_LOCATION_TIMEOUT_MILLIS, missingIsFailure = false) { locationSource.recentFix() }
        if (!applyLocate(LocatePhase.QUICK, quick, request)) return
        val phase = if (quick.fix != null) LocatePhase.REFINE else LocatePhase.FRESH
        val fresh = readLocation(LOCATE_TIMEOUT_MILLIS, missingIsFailure = true) { locationSource.freshFix() }
        val earlier = if (fresh.callsForEarlierFix(phase)) {
            readLocation(RECENT_LOCATION_TIMEOUT_MILLIS, missingIsFailure = false) { locationSource.lastKnownFix() }
        } else {
            null
        }
        if (earlier?.fix != null) applyLocate(LocatePhase.EARLIER, earlier, request) else applyLocate(phase, fresh, request)
    }

    /** Publishes one read; returns whether the fresh read should follow this quick one. */
    private suspend fun applyLocate(phase: LocatePhase, read: DiscoveryLocationRead, request: PendingLocate): Boolean {
        currentCoroutineContext().ensureActive()
        if (request.generation != locationGeneration || !foreground) return false
        if (read.permissionDenied) locationTrackingEnabled = false
        val now = elapsedMillis()
        mutableState.update { current ->
            val mayMove = request.intent == cameraIntent && (!request.initial || !savedState.userMovedMap)
            current.located(phase, read, request.initial, mayMove, now) { ++sequence }
        }
        if (!state.value.locating) pendingLocate = null
        return phase == LocatePhase.QUICK && read.failure == null
    }

    /** The host supplies map-mode visibility and lifecycle, including loading/empty maps. */
    fun setMapLocationActive(active: Boolean) {
        mapLocationActive = active
        if (active) resumeLocationWork() else stopLocationWork()
    }

    /** Whoever turned the phone, or left, before the own position was found is still taken there. */
    private fun resumeLocationWork() {
        val waiting = pendingLocate?.takeIf { mapLocationActive && it.intent == cameraIntent }
        if (waiting != null) locate(waiting.initial) else startLocationTracking()
    }

    private fun stopLocationWork() {
        locationGeneration++
        locateJob?.cancel()
        locateJob = null
        locationTrackingJob?.cancel()
        locationTrackingJob = null
        finishLocate()
        // Keep the last local coordinate for nearby lists; it is no longer eligible for SDK display.
        mutableState.update { it.copy(locating = false, locationShown = false) }
    }

    /** A map left in the middle of a flight shows where it was going when it is back, and after a restart. */
    private fun finishLocate() {
        val destination = state.value.locateDestination() ?: return
        mutableState.update { it.copy(camera = destination, cameraCommand = restore(destination)) }
        preferences.saveCamera(destination)
    }

    private fun startLocationTracking(delayFirst: Boolean = false) {
        if (!foreground || !mapLocationActive || !locationTrackingEnabled ||
            locateJob?.isActive == true || locationTrackingJob?.isActive == true) return
        val generation = locationGeneration
        val stream = locationSource.fixes()
        locationTrackingJob = viewModelScope.launch {
            if (stream != null) followLocation(stream, generation) else pollLocation(delayFirst, generation)
        }
    }

    /** A source that can only be asked is asked again every quarter of a minute. */
    private suspend fun pollLocation(delayFirst: Boolean, generation: Long) {
        if (delayFirst) delay(LOCATION_REFRESH_MILLIS)
        while (currentCoroutineContext().isActive) {
            val result = readLocation(TRACKING_TIMEOUT_MILLIS, missingIsFailure = true) { locationSource.freshFix() }
            currentCoroutineContext().ensureActive()
            if (!applyTracked(result, generation) || result.permissionDenied) return
            delay(LOCATION_REFRESH_MILLIS)
        }
    }

    /**
     * Moves the own point with every position of [stream]. Half a minute without one turns the
     * point into a rough one, as a failed read does. A stream that ends in a failure is taken as
     * that failure and tried again later, unless the permission is what is missing.
     */
    private suspend fun followLocation(stream: Flow<DiscoveryLocationFix>, generation: Long) {
        while (currentCoroutineContext().isActive) {
            val failure = try {
                // The wait starts with the stream, not with its first position: a stream that never
                // says anything, as after coming back with no signal, is as silent as one that stopped.
                stream.map<DiscoveryLocationFix, DiscoveryLocationFix?> { it }.onStart { emit(null) }.collectLatest { fix ->
                    if (fix != null) applyTracked(DiscoveryLocationRead(fix), generation)
                    while (true) {
                        delay(LOCATION_SILENCE_MILLIS)
                        applyTracked(DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE), generation)
                    }
                }
                DiscoveryLocateFailure.UNAVAILABLE
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                locateFailureOf(error)
            }
            val read = DiscoveryLocationRead(null, failure)
            if (!applyTracked(read, generation) || read.permissionDenied) return
            delay(LOCATION_REFRESH_MILLIS)
        }
    }

    /** Applies one background read; false once this tracking run is no longer the current one. */
    private fun applyTracked(read: DiscoveryLocationRead, generation: Long): Boolean {
        if (generation != locationGeneration || !foreground || !mapLocationActive) return false
        if (read.permissionDenied) locationTrackingEnabled = false
        val now = elapsedMillis()
        mutableState.update { it.refreshed(read, now) }
        return true
    }

    /** A timeout counts as a failure only for reads that were expected to produce a fix. */
    private suspend fun readLocation(
        timeoutMillis: Long,
        missingIsFailure: Boolean,
        read: suspend () -> DiscoveryLocationFix?,
    ): DiscoveryLocationRead = try {
        val fix = withTimeoutOrNull(timeoutMillis) { read() }
        DiscoveryLocationRead(fix, DiscoveryLocateFailure.UNAVAILABLE.takeIf { fix == null && missingIsFailure })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        DiscoveryLocationRead(null, locateFailureOf(error))
    }

    /** Keeps [subjectIds] on the map until they are let go of again, also after a restart. */
    fun setPinned(subjectIds: Collection<Long>, pinned: Boolean) {
        val before = state.value.pinnedSubjectIds
        val after = if (pinned) (before + subjectIds).distinct() else before - subjectIds.toSet()
        if (after == before) return
        changeShown { it.copy(pinnedSubjectIds = after) }
        preferences.savePinnedSubjects(after)
    }
    fun clearPins() = setPinned(state.value.pinnedSubjectIds, pinned = false)

    /** Switched off, nothing about an opened work is sent to Bangumi any more. */
    fun setAutoSeries(enabled: Boolean) {
        preferences.saveAutoSeries(enabled)
        mutableState.update { it.copy(autoSeries = enabled) }
        followSeries()
    }
    fun retrySeries() {
        if (state.value.series?.failed != true) return
        mutableState.update { it.copy(series = null) }
        followSeries()
    }

    /** Applies [change] and works out again which works the map shows. */
    private fun changeShown(change: (DiscoveryUiState) -> DiscoveryUiState) = mutableState.update { current ->
        val next = change(current).rescoped()
        if (next.scope.shownIds == current.scope.shownIds) next
        else next.invalidatedViewport(DiscoveryViewportInvalidation.FILTER)
    }

    /** Looks up the series of the work that is open now and drops the search for any other. */
    private fun followSeries() {
        val current = state.value
        val subjectId = current.scope.openId.takeIf { current.autoSeries }
        if (current.series?.subjectId == subjectId) return
        seriesJob?.cancel()
        changeShown { it.copy(series = subjectId?.let(it.series::handedTo)) }
        seriesJob = subjectId?.let { viewModelScope.launch { lookUpSeries(it) } }
    }

    private suspend fun lookUpSeries(subjectId: Long) {
        val remembered = seriesLookup.remembered(subjectId)
        val result = if (remembered != null) SeriesResult.Found(remembered) else {
            // Someone leafing through works does not make Bangumi answer for each of them.
            delay(SERIES_SETTLE_MILLIS)
            val snapshot = state.value.data.snapshot ?: return
            seriesLookup.find(subjectId, snapshot.seriesCatalogue())
        }
        // The map never moves for it: the works simply join the one being looked at.
        changeShown { current ->
            val outdated = current.series?.subjectId != subjectId
            val noBetter = result == SeriesResult.Failed && current.series?.result != null
            if (outdated || noBetter) current else current.copy(series = DiscoverySeries(subjectId, result))
        }
    }

    @MainThread
    fun invalidateViewport(reason: DiscoveryViewportInvalidation): DiscoveryViewportToken {
        mutableState.update { it.invalidatedViewport(reason) }
        return state.value.viewportToken
    }

    @MainThread
    fun viewportCalculated(token: DiscoveryViewportToken, ids: Set<String>): Boolean {
        val current = state.value
        if (!current.viewportIsCurrent(token) || !validViewportMembers(current, ids)) return false
        val snapshot = DiscoveryViewportSnapshot(token, ids)
        // Under the card of a work the map shows only its places, which say nothing about the area.
        val area = if (current.panel.current == DiscoveryPanel.Overview) snapshot.visibleIds else current.lastAreaIds
        val accepted = mutableState.compareAndSet(current, current.copy(viewportSnapshot = snapshot, lastAreaIds = area))
        if (accepted) trace.mark(DiscoveryLoadPhase.VIEWPORT_SELECTION_READY,
            if (ids.isEmpty()) DiscoveryLoadOutcome.EMPTY else DiscoveryLoadOutcome.OBSERVED, itemCount = ids.size.toLong())
        return accepted
    }

    /** No suspension: validation and the one selection update share this latest UI snapshot. */
    @MainThread
    fun selectViewport(addSelections: (List<Pair<Anime, PilgrimagePoint>>) -> Unit): Boolean {
        val current = state.value
        if (!current.canSelectViewport || !validViewportMembers(current, current.visibleIds)) return false
        val subjects = current.data.snapshot?.subjects?.associateBy { it.id } ?: return false
        val batch = current.visibleIds.map { id ->
            val point = current.pointsById[id] ?: return false
            val anime = subjects[point.subjectId]?.anime ?: return false
            anime to point.toPilgrimagePoint().copy(id = point.rawId)
        }
        if (state.value !== current) return false
        addSelections(java.util.Collections.unmodifiableList(batch))
        return true
    }

    private fun validViewportMembers(current: DiscoveryUiState, ids: Set<String>): Boolean = ids.all { id ->
        val point = current.pointsById[id]
        point != null && current.scope.shows(point.subjectId)
    }

    fun setListMode(enabled: Boolean) { mutableState.update {
        it.copy(listMode = enabled, message = null, lastAreaIds = emptySet())
            .invalidatedViewport(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
    } }
    fun setNearby(enabled: Boolean) { mutableState.update { it.copy(nearby = enabled && it.location != null) } }
    fun setGroupByEpisode(enabled: Boolean) { mutableState.update { it.copy(groupByEpisode = enabled) } }
    fun mapUnavailable() { mutableState.update {
        // The map area itself says the map failed and offers a retry.
        it.copy(listMode = true, mapFailed = true, message = null, lastAreaIds = emptySet())
            .invalidatedViewport(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
    } }
    fun cameraChanged(camera: DiscoveryCameraPosition) {
        mutableState.update { current ->
            if (camera == current.camera) current
            else current.copy(camera = camera).invalidatedViewport(DiscoveryViewportInvalidation.CAMERA)
        }
        preferences.saveCamera(camera)
    }
    fun cameraCommandApplied(commandSequence: Long, camera: DiscoveryCameraPosition) {
        if (state.value.cameraCommand?.sequence != commandSequence) return
        cameraChanged(camera)
        mutableState.update { it.copy(cameraCommand = null) }
    }
    fun mapDetached() {
        finishLocate()
        invalidateViewport(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
        val camera = state.value.camera ?: return
        if (state.value.cameraCommand != null) return
        mutableState.update { it.copy(cameraCommand = restore(camera)) }
    }
    fun manualMove() = moveCamera(null)
    fun showAt(place: GeoPoint) {
        mutableState.update { it.copy(listMode = false) }
        frame(restore(DiscoveryCameraPosition(place, 17f)))
    }
    /** Turns north up. A locate under way still gets where it was going, only at once. */
    fun resetBearing() = moveCamera(state.value.locateDestination()?.let { restore(it.copy(bearing = 0f)) }
        ?: DiscoveryCameraCommand.ResetBearing(++sequence))
    /** Frames [pointIds], or everything shown. With none of them on the map, a move under way goes on. */
    fun fitAll(pointIds: Set<String>? = null) {
        val current = state.value
        val ids = current.mapPoints.filter { current.scope.shows(it.subjectId) && (pointIds == null || it.id in pointIds) }
            .mapTo(linkedSetOf()) { it.id }
        if (ids.isNotEmpty()) frame(DiscoveryCameraCommand.FitAll(++sequence, ids))
    }
    /** Under a card at full height there is no map to frame anything on, so that card comes down to half. */
    private fun frame(command: DiscoveryCameraCommand) {
        mutableState.update { it.copy(panel = it.panel.makingRoomForMap()) }
        savedState.savePanels(state.value)
        moveCamera(command)
    }
    private fun moveCamera(command: DiscoveryCameraCommand?) {
        savedState.userMovedMap = true
        cameraIntent++
        mutableState.update { it.copy(cameraCommand = command).invalidatedViewport(DiscoveryViewportInvalidation.CAMERA) }
    }
    /** Opens a work, leaves only it and its series on the map, and frames its own places. */
    fun openSubject(subjectId: Long) {
        open(DiscoveryPanel.Subject(subjectId))
        val recent = cn.anitabi.navigator.ui.home.pushRecent(state.value.recentSubjectIds, subjectId)
        if (recent != state.value.recentSubjectIds) {
            mutableState.update { it.copy(recentSubjectIds = recent) }
            preferences.saveRecentSubjects(recent)
        }
        viewModelScope.launch { repository.ensureSubjectDetails(subjectId) }
        state.value.data.snapshot?.subjects?.find { it.id == subjectId }?.let { fitAll(it.pointIds.toSet()) }
    }
    fun openPoint(id: String, fromMap: Boolean = false) {
        val point = state.value.pointsById[id] ?: return
        val panel = DiscoveryPanel.Point(id)
        changePanel { if (fromMap) it.openFromMap(panel) else it.open(panel) }
        viewModelScope.launch { repository.ensureSubjectDetails(point.subjectId) }
        moveCamera(DiscoveryCameraCommand.Focus(++sequence, id, minimallyPan = fromMap))
    }
    /** Lists the places at one spot of the map, where they cannot be told apart. */
    fun openOverlap(ids: List<String>) {
        mutableState.update { it.copy(overlapIds = ids) }
        // Every spot has the same card, which was last left at the list of some other spot.
        changePanel { it.forget(DiscoveryPanel.Overlap).openFromMap(DiscoveryPanel.Overlap) }
    }
    fun openCity(city: DiscoveryCity) {
        changePanel { it.openHomeOnTop() }
        val current = state.value
        val places = placesInCity(city.pointIds.mapNotNull(current.pointsById::get), current.data.snapshot?.subjects.orEmpty())
        // While only some works are shown, most places of the city are not on the map to be framed.
        if (!current.scope.isLimited) return fitAll(places.mapTo(HashSet()) { it.id })
        if (places.isNotEmpty()) frame(DiscoveryCameraCommand.FitCoordinates(++sequence, places.map { it.coordinate }))
    }
    fun openShown() = open(DiscoveryPanel.Shown)
    /** A new search: its list starts at the top, wherever the last one was left. */
    fun openSearch() {
        search.prepare()
        changePanel { it.forget(DiscoveryPanel.Search).open(DiscoveryPanel.Search) }
    }
    fun openTrip() = open(DiscoveryPanel.Trip)
    fun openTrips() = open(DiscoveryPanel.Trips)
    /** Card layer for a Bangumi work whose spots are not on the map. */
    fun openRemoteWorkLayer(subjectId: Long) = open(DiscoveryPanel.RemoteWork(subjectId))
    /** The first card from its top, at the stage it opens with: a trip under way or left behind is said there. */
    fun openHome() {
        rememberPanel(DiscoveryPanel.Overview.key, PanelPresentation(defaultDetent(DiscoveryPanel.Overview)))
        open(DiscoveryPanel.Overview)
    }
    /** Card stage for the current layer, reported by a drag or a button. */
    fun setDetent(detent: PanelDetent) {
        val panel = state.value.panel
        if (panel.presentation.detent != detent) rememberPanel(panel.current.key, panel.presentation.copy(detent = detent))
    }
    /** Tries the map view again after [mapUnavailable]. */
    fun retryMap() { mutableState.update {
        it.copy(mapFailed = false, listMode = false, message = null).invalidatedViewport(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
    } }
    fun clearMessage() { mutableState.update { it.copy(message = null) } }
    fun backPanel() = changePanel { it.back() }
    fun rememberPanel(presentation: PanelPresentation) {
        rememberPanel(state.value.panel.current.key, presentation)
    }
    fun rememberPanel(key: String, presentation: PanelPresentation) {
        mutableState.update { current ->
            val next = current.copy(panel = current.panel.remember(key, presentation))
            if (key == current.panel.current.key && current.panel.presentation.detent != presentation.detent)
                next.invalidatedViewport(DiscoveryViewportInvalidation.LAYOUT) else next
        }
        savedState.savePanels(state.value)
    }
    private fun open(panel: DiscoveryPanel) = changePanel { it.open(panel) }
    private fun changePanel(change: (DiscoveryPanelState) -> DiscoveryPanelState) {
        mutableState.update { current ->
            val next = current.copy(panel = change(current.panel)).rescoped()
            next.invalidatedViewport(DiscoveryViewportInvalidation.LAYOUT,
                filtersChanged = next.scope.shownIds != current.scope.shownIds)
        }
        savedState.savePanels(state.value)
        followSeries()
    }
    private fun restore(camera: DiscoveryCameraPosition) = DiscoveryCameraCommand.Restore(++sequence, camera)

    private companion object {
        /** A work has to stay open this long before its series is asked for. */
        const val SERIES_SETTLE_MILLIS = 300L
        const val LOCATION_REFRESH_MILLIS = 15_000L
        /** Cached fixes answer in milliseconds; this only guards a misbehaving platform call. */
        const val RECENT_LOCATION_TIMEOUT_MILLIS = 2_000L
        /** Indoors the network and fused providers usually answer well before this. */
        const val LOCATE_TIMEOUT_MILLIS = 20_000L
        const val TRACKING_TIMEOUT_MILLIS = 12_000L

        /** A stream of positions that has said nothing for this long no longer knows where the user is. */
        const val LOCATION_SILENCE_MILLIS = 30_000L
    }
}

internal data class PreparedDiscoveryData(
    val snapshot: DiscoverySnapshot,
    val mapPoints: List<DiscoveryMapPoint>,
    val pointsById: Map<String, DiscoveryPoint>,
    val membershipRevision: Long,
    val nearbyRevision: Long,
) {
    val mapDataVersion: String get() = "${snapshot.version}:$membershipRevision"
}

/** Immutable worker result; a cancelled generation never marks the shared cache current. */
internal fun prepareDiscoveryData(
    snapshot: DiscoverySnapshot,
    previous: PreparedDiscoveryData?,
    trace: DiscoveryLoadTrace = DiscoveryLoadTrace(),
    checkCancellation: () -> Unit = {},
): PreparedDiscoveryData {
    checkCancellation()
    if (previous != null && previous.snapshot.version == snapshot.version &&
        previous.snapshot.points === snapshot.points && previous.snapshot.subjects === snapshot.subjects
    ) return previous.copy(snapshot = snapshot)
    val sameGeneration = previous?.snapshot?.version == snapshot.version
    val subjects = snapshot.subjects.associateBy { it.id }
    val pointsById = LinkedHashMap<String, DiscoveryPoint>(snapshot.points.size)
    // One WGS-84 map shows every place; regions matter only when a route is planned.
    val mapPoints = trace.measure(DiscoveryLoadPhase.MAP_POINT_PREPARE, snapshot.points.size.toLong()) { snapshot.points.map { point ->
        checkCancellation()
        pointsById[point.id] = point
        val subject = subjects[point.subjectId]
        DiscoveryMapPoint(
            id = point.id, subjectId = point.subjectId, coordinate = point.coordinate,
            title = point.displayName,
            colorArgb = subjectColor(subject?.color, point.subjectId),
            imageUrl = point.imageUrl, subjectImageUrl = subject?.anime?.imageUrl,
            subjectTitle = subject?.name,
            detailsLoaded = point.detailsLoaded,
        )
    } }
    // Cache repair can restore members or correct coordinates within the same source generation.
    val membershipChanged = previous == null || !sameGeneration || previous.pointsById.keys != pointsById.keys ||
        pointsById.any { (id, point) -> previous.pointsById[id]?.coordinate != point.coordinate }
    val revision = (previous?.membershipRevision ?: 0) + if (membershipChanged) 1 else 0
    val nearbyChanged = previous == null || previous.pointsById.keys != pointsById.keys ||
        pointsById.any { (id, point) ->
            checkCancellation()
            previous.pointsById[id]?.coordinate != point.coordinate || previous.pointsById[id]?.subjectId != point.subjectId
        }
    val nearbyRevision = (previous?.nearbyRevision ?: 0) + if (nearbyChanged) 1 else 0
    return PreparedDiscoveryData(snapshot, mapPoints, pointsById, revision, nearbyRevision)
}

internal fun subjectColor(color: String?, id: Long): Int {
    val hex = color?.removePrefix("#")
    if (hex?.length == 6) hex.toLongOrNull(16)?.let { return (0xff000000 or it).toInt() }
    val palette = intArrayOf(0xffa94236.toInt(), 0xff426b62.toInt(), 0xff4d6686.toInt(), 0xff86623a.toInt(), 0xff825675.toInt())
    return palette[Math.floorMod(id, palette.size.toLong()).toInt()]
}
