package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.diagnostics.DiscoveryVisualFrame
import cn.anitabi.navigator.diagnostics.DiscoveryVisualMarker
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.ImageFailureBackoff
import cn.anitabi.navigator.data.images.imageFailure
import cn.anitabi.navigator.data.images.retryVisibleImages
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.measure
import cn.anitabi.navigator.ui.map.AmapMapView
import cn.anitabi.navigator.ui.map.NavigationMapView
import cn.anitabi.navigator.ui.map.isAmapMapCreationReady
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.ErrorResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.coroutines.coroutineContext

/**
 * dataVersion identifies the coordinate/member set, including active subject filters.
 * Detail-only changes may replace points without rebuilding the spatial index.
 * The caller supplies only classified points; the adapter also enforces provider equality.
 */
@Composable
fun DiscoveryMap(
    dataVersion: String,
    points: List<DiscoveryMapPoint>,
    provider: MapProvider,
    privacyReady: Boolean,
    selectedIds: Set<String>,
    focusedPointId: String?,
    imagesEnabled: Boolean,
    darkTheme: Boolean,
    padding: DiscoveryMapPadding,
    cameraCommand: DiscoveryCameraCommand?,
    onVisibleIdsChanged: (Set<String>) -> Unit,
    onPointClick: (String) -> Unit,
    onOverlapClick: (List<String>) -> Unit,
    onCameraChanged: (DiscoveryCameraPosition) -> Unit,
    onManualMove: () -> Unit,
    onUnavailable: () -> Unit,
    modifier: Modifier = Modifier,
    onCameraCommandApplied: (Long, DiscoveryCameraPosition) -> Unit = { _, _ -> },
    imageRetryRevision: Int = 0,
    viewportToken: DiscoveryViewportToken? = null,
    onViewportInvalidated: (DiscoveryViewportInvalidation) -> Unit = {},
    onViewportCalculated: (DiscoveryViewportToken, Set<String>) -> Boolean = { _, _ -> false },
    userLocation: GeoPoint? = null,
    userLocationProvider: MapProvider? = null,
    userHeading: Float? = null,
    motion: DiscoveryMotion = DiscoveryMotion.System,
) {
    val context = LocalContext.current
    val trace = LocalDiscoveryTrace.current
    val diagnostics = if (BuildConfig.DISCOVERY_MEASUREMENT)
        (context.applicationContext as? AnitabiApplication)?.discoveryDiagnostics else null
    val fontDensity = LocalDensity.current
    val density = fontDensity.density
    val currentPoints = rememberUpdatedState(points)
    val currentPointClick = rememberUpdatedState(onPointClick)
    val currentOverlapClick = rememberUpdatedState(onOverlapClick)
    val currentCameraChanged = rememberUpdatedState(onCameraChanged)
    val currentCommandApplied = rememberUpdatedState(onCameraCommandApplied)
    val currentManualMove = rememberUpdatedState(onManualMove)
    val currentUnavailable = rememberUpdatedState(onUnavailable)
    val currentVisible = rememberUpdatedState(onVisibleIdsChanged)
    val currentPadding = rememberUpdatedState(padding)
    val currentCommand = rememberUpdatedState(cameraCommand)
    val currentInvalidated = rememberUpdatedState(onViewportInvalidated)
    val currentViewportCalculated = rememberUpdatedState(onViewportCalculated)
    var adapter by remember(provider) { mutableStateOf<DiscoveryMapAdapter?>(null) }
    var width by remember(provider) { mutableIntStateOf(0) }
    var height by remember(provider) { mutableIntStateOf(0) }
    var cameraRevision by remember(provider) { mutableIntStateOf(0) }
    var cameraMoving by remember(provider) { mutableStateOf(false) }
    var index by remember(provider) { mutableStateOf<DiscoverySpatialIndex?>(null) }
    var displayPoints by remember(provider) { mutableStateOf<Map<String, GeoPoint>>(emptyMap()) }
    var clusters by remember(provider) { mutableStateOf<List<DiscoveryCluster>>(emptyList()) }
    var clusterToken by remember(provider) { mutableStateOf<DiscoveryCalculationToken?>(null) }
    var clusterInputs by remember(provider) { mutableStateOf<Any?>(null) }
    val calculationInputs = remember(adapter, dataVersion, cameraRevision, points, selectedIds,
        focusedPointId, padding, imagesEnabled, width, height, fontDensity, viewportToken) { Any() }
    val currentCalculationInputs = rememberUpdatedState(calculationInputs)
    val currentClusters = rememberUpdatedState(clusters)
    val currentDisplayPoints = rememberUpdatedState(displayPoints)
    val generation = remember(provider) { DiscoveryRequestGeneration() }
    val appliedMarkers = remember(adapter) { mutableMapOf<String, MarkerAppearance>() }
    val visualMarkers = remember(adapter) {
        if (BuildConfig.DISCOVERY_MEASUREMENT) mutableMapOf<String, DiscoveryVisualMarker>() else null
    }
    val images = remember { object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    } }
    val failedImages = remember { ImageFailureBackoff() }
    var imageRevision by remember { mutableIntStateOf(0) }
    var consumedCommand by remember(provider) { mutableStateOf<Long?>(null) }
    var pendingCommand by remember(adapter) { mutableStateOf<Long?>(null) }
    var pendingClusterGeometry by remember(adapter) { mutableStateOf<Triple<DiscoveryMapPadding, Int, Int>?>(null) }
    var cameraRequestGeneration by remember(adapter) { mutableIntStateOf(0) }
    var initializedCamera by remember(adapter) { mutableStateOf(false) }
    var userDisplayCoordinate by remember(adapter) { mutableStateOf<GeoPoint?>(null) }
    val flights = remember(adapter) { DiscoveryFlightRunner() }
    var commandGeometry by remember(adapter) { mutableStateOf<DiscoveryCommandGeometry?>(null) }
    // Only a map that has already shown a settled camera flies; a new map jumps into place.
    var mapSettled by remember(adapter) { mutableStateOf(false) }

    LaunchedEffect(adapter, userLocation, userLocationProvider, privacyReady) {
        userDisplayCoordinate = null
        val map = adapter ?: return@LaunchedEffect
        map.setUserLocation(null, null, density, darkTheme)
        if (userLocation == null || userLocationProvider != provider || provider == MapProvider.AMAP && !privacyReady) return@LaunchedEffect
        userDisplayCoordinate = runCatching { map.displayCoordinate("__user_location", userLocation) }.getOrNull()
    }
    LaunchedEffect(adapter, userDisplayCoordinate, userHeading, density, darkTheme) {
        // Heading never participates in source conversion, clustering or camera calculation keys.
        runCatching { adapter?.setUserLocation(userDisplayCoordinate, userHeading, density, darkTheme) }
    }

    DisposableEffect(padding, width, height, fontDensity, imagesEnabled) {
        generation.invalidate()
        currentInvalidated.value(DiscoveryViewportInvalidation.LAYOUT)
        onDispose { }
    }

    key(provider) {
        when (provider) {
            MapProvider.GOOGLE -> NavigationMapView(
                modifier = modifier,
                onMapReady = { adapter = GoogleDiscoveryMapAdapter(it) },
                onUnavailable = { currentUnavailable.value() },
                onViewportSizeChanged = { w, h ->
                    if (width != w || height != h) currentInvalidated.value(DiscoveryViewportInvalidation.LAYOUT)
                    width = w; height = h
                },
            )
            MapProvider.AMAP -> AmapMapView(
                modifier = modifier,
                privacyReady = privacyReady && isAmapMapCreationReady(context),
                onMapReady = { adapter = AmapDiscoveryMapAdapter(context, it) { currentUnavailable.value() } },
                onUnavailable = { currentUnavailable.value() },
                onViewportSizeChanged = { w, h ->
                    if (width != w || height != h) currentInvalidated.value(DiscoveryViewportInvalidation.LAYOUT)
                    width = w; height = h
                },
            )
        }
    }

    DisposableEffect(adapter) {
        val map = adapter
        if (map != null) {
            map.listen(
                onIdle = { cameraMoving = false; mapSettled = true; cameraRevision++; currentCameraChanged.value(map.camera()) },
                onMove = {
                    cameraMoving = true
                    generation.invalidate()
                    currentInvalidated.value(DiscoveryViewportInvalidation.CAMERA)
                },
                onGesture = {
                    generation.invalidate()
                    flights.cancel()
                    cameraRequestGeneration++
                    pendingCommand = null
                    pendingClusterGeometry = null
                    // A pending initial/focus command may not run after a user's gesture.
                    consumedCommand = currentCommand.value?.sequence
                    currentManualMove.value()
                },
                onMarker = { id ->
                    if (clusterInputs !== currentCalculationInputs.value || clusterToken?.let(generation::accepts) != true) return@listen
                    val cluster = currentClusters.value.firstOrNull { it.id == id } ?: return@listen
                    if (cluster.memberIds.size == 1) currentPointClick.value(cluster.memberIds.single())
                    else if (map.camera().zoom >= map.maxZoom - .1f) currentOverlapClick.value(cluster.memberIds)
                    else {
                        val anchor = currentDisplayPoints.value[cluster.anchorId] ?: return@listen
                        generation.invalidate()
                        currentInvalidated.value(DiscoveryViewportInvalidation.CAMERA)
                        cameraRequestGeneration++
                        pendingCommand = null
                        val requestGeneration = cameraRequestGeneration
                        pendingClusterGeometry = Triple(currentPadding.value, width, height)
                        map.focus(anchor, (map.camera().zoom + 2f).coerceAtMost(map.maxZoom),
                            currentPadding.value.content(width, height), onSettled = {
                                if (cameraRequestGeneration == requestGeneration) pendingClusterGeometry = null
                            })
                    }
                },
            )
        }
        onDispose {
            flights.cancel()
            cameraRequestGeneration++
            pendingCommand = null
            pendingClusterGeometry = null
            generation.invalidate()
            currentInvalidated.value(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
            visualMarkers?.clear()
            map?.let { diagnostics?.clearVisualFrame(it) }
            // A provider switch may have destroyed the old map lease before this effect.
            runCatching { map?.close() }
        }
    }

    LaunchedEffect(adapter, dataVersion, provider) {
        val map = adapter ?: return@LaunchedEffect
        generation.invalidate()
        index = null
        clusters = emptyList()
        clusterToken = null
        clusterInputs = null
        displayPoints = emptyMap()
        currentVisible.value(emptySet())
        try {
            val source = currentPoints.value.filter { it.provider == provider }
            val converted = LinkedHashMap<String, GeoPoint>(source.size)
            trace.measure(DiscoveryLoadPhase.CONVERT, source.size.toLong()) { source.forEachCooperatively(trace) { point ->
                require(point.id !in converted) { "Discovery IDs must be unique" }
                converted[point.id] = map.displayCoordinate(point.id, point.coordinate)
            } }
            trace.increment(DiscoveryLoadCounter.INDEX_REBUILD_COUNT)
            val rebuilt = withContext(Dispatchers.Default) {
                val workerContext = coroutineContext
                trace.measure(DiscoveryLoadPhase.INDEX_BUILD, converted.size.toLong()) {
                    DiscoverySpatialIndex(DiscoveryIndexKey(dataVersion, provider), converted.map { IndexedDiscoveryPoint(it.key, it.value) }) { workerContext.ensureActive() }
                }
            }
            map.trimCoordinates(converted.keys)
            displayPoints = converted
            index = rebuilt
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { currentUnavailable.value() }
    }

    LaunchedEffect(adapter, darkTheme, padding, width, height) {
        val map = adapter ?: return@LaunchedEffect
        if (width <= 0 || height <= 0) return@LaunchedEffect
        try {
            if (pendingClusterGeometry?.let { it != Triple(padding, width, height) } == true) {
                // Cancel a cluster tap's unfinished padding correction after a layout change.
                cameraRequestGeneration++
                pendingClusterGeometry = null
                map.stop()
            }
            map.configure(darkTheme, padding, width, height)
            if (shouldUseInitialDiscoveryOverview(initializedCamera, currentCommand.value, provider, consumedCommand)) {
                // Authored country overview, not a source/user location or a route target.
                map.restore(DiscoveryCameraPosition(GeoPoint(37.0, 138.0), 4.5f))
            }
            initializedCamera = true
            cameraRevision++
        } catch (_: RuntimeException) { currentUnavailable.value() }
    }

    LaunchedEffect(adapter, index, dataVersion, cameraCommand?.sequence, padding, width, height, density) {
        val map = adapter ?: return@LaunchedEffect
        val command = cameraCommand ?: run {
            if (pendingCommand != null) {
                cameraRequestGeneration++
                pendingCommand = null
                flights.cancel()
                runCatching(map::stop).onFailure { currentUnavailable.value() }
            }
            return@LaunchedEffect
        }
        if (width <= 0 || height <= 0 || (consumedCommand == command.sequence && pendingCommand != command.sequence)) return@LaunchedEffect
        val needsIndex = command is DiscoveryCameraCommand.Focus || command is DiscoveryCameraCommand.FitAll
        if (needsIndex && index?.key != DiscoveryIndexKey(dataVersion, provider)) return@LaunchedEffect
        val geometry = DiscoveryCommandGeometry(command.sequence, padding, width, height, density)
        // Data refreshes must not restart an unfinished move mid-air; only a new layout may.
        if (!needsIndex && pendingCommand == command.sequence && commandGeometry == geometry) return@LaunchedEffect
        commandGeometry = geometry
        if (command is DiscoveryCameraCommand.Focus && command.pointId !in displayPoints) return@LaunchedEffect
        try {
            val content = padding.content(width, height)
            generation.invalidate()
            currentInvalidated.value(DiscoveryViewportInvalidation.CAMERA)
            val requestGeneration = ++cameraRequestGeneration
            pendingClusterGeometry = null
            consumedCommand = command.sequence
            // Geometry changes restart only an unfinished command; settled/manual views stay put.
            pendingCommand = command.sequence
            val onSettled = {
                if (cameraRequestGeneration == requestGeneration && currentCommand.value?.sequence == command.sequence) {
                    pendingCommand = null
                    cameraMoving = false
                    currentCommandApplied.value(command.sequence, map.camera())
                    cameraRevision++
                }
            }
            flights.cancel()
            when (command) {
                is DiscoveryCameraCommand.Focus -> {
                    val point = displayPoints[command.pointId] ?: return@LaunchedEffect
                    map.focus(point, maxOf(15f, map.camera().zoom).coerceAtMost(map.maxZoom),
                        if (command.minimallyPan) content.inset(28f * density) else content,
                        command.minimallyPan, onSettled)
                }
                is DiscoveryCameraCommand.FitAll -> map.fit(
                    displayPoints.filterKeys { command.pointIds == null || it in command.pointIds }.values.toList(),
                    padding, width, height, onSettled,
                )
                is DiscoveryCameraCommand.Restore -> map.restore(command.camera, onSettled)
                is DiscoveryCameraCommand.ResetBearing -> map.resetBearing(onSettled)
                is DiscoveryCameraCommand.Locate -> {
                    val point = map.displayCoordinate("__user_location", command.coordinate)
                    val zoom = command.targetZoom(map.camera().zoom, map.maxZoom)
                    val legs = if (command.animate && mapSettled) map.planFlightTo(point, zoom, content, width, height, motion)
                    else emptyList()
                    if (legs.isEmpty()) map.focus(point, zoom, content, onSettled = onSettled)
                    else flights.start(
                        legs,
                        fly = { leg, finished, cancelled -> map.animate(leg.center, leg.zoom, leg.durationMillis, finished, cancelled) },
                        onArrived = { map.nudge(point, content, onSettled) },
                        // A gesture already cleared the command; any other interruption settles where it is.
                        onInterrupted = onSettled,
                    )
                }
            }
        } catch (_: RuntimeException) { pendingCommand = null; currentUnavailable.value() }
    }

    LaunchedEffect(index, calculationInputs, cameraMoving, pendingCommand) {
        val map = adapter ?: return@LaunchedEffect
        val spatialIndex = index ?: return@LaunchedEffect
        if (spatialIndex.key != DiscoveryIndexKey(dataVersion, provider)) return@LaunchedEffect
        if (width <= 0 || height <= 0) return@LaunchedEffect
        if (cameraMoving || pendingCommand != null || (cameraCommand != null && consumedCommand != cameraCommand.sequence)) return@LaunchedEffect
        val selectionToken = viewportToken
        val token = generation.next(spatialIndex.key)
        var readySpan: DiscoveryLoadTrace.Span? = null
        var readyOutcome = DiscoveryLoadOutcome.CANCELLED
        var readyCount: Long? = null
        try {
            val bounds = map.bounds()
            val camera = map.camera()
            val content = padding.content(width, height)
            val project = map.projector()
            // The same settled input/token owns both ends; debounce remains part of this work.
            if (selectionToken != null) readySpan = trace.begin(DiscoveryLoadPhase.READY_VIEWPORT_SELECTION)
            delay(300)
            if (!generation.accepts(token)) return@LaunchedEffect
            val pointMetadata = withContext(Dispatchers.Default) { points.filter { it.provider == provider }.associateBy { it.id } }
            val candidates = withContext(Dispatchers.Default) {
                val workerContext = coroutineContext
                spatialIndex.query(bounds) { workerContext.ensureActive() }.filter { it.id in pointMetadata }
            }
            val projected = ArrayList<ProjectedDiscoveryPoint>(candidates.size)
            candidates.forEachCooperatively(trace) { point ->
                if (!generation.accepts(token)) return@LaunchedEffect
                projected += ProjectedDiscoveryPoint(point.id, project(point.coordinate))
            }
            val result = withContext(Dispatchers.Default) {
                val workerContext = coroutineContext
                clusterDiscoveryPoints(projected, pointMetadata, selectedIds, focusedPointId, content,
                    (if (camera.zoom >= 18f) 28f else 48f) * density, camera.zoom, imagesEnabled, density,
                    markerBounds = { cluster, decoration ->
                        discoveryMarkerLayout(cluster.copy(decoration = decoration), fontDensity,
                            imageAvailable = decoration == DiscoveryMarkerDecoration.IMAGE).bounds
                    }) { workerContext.ensureActive() }
            }
            if (generation.accepts(token) && calculationInputs === currentCalculationInputs.value) {
                clusters = result
                clusterToken = token
                clusterInputs = calculationInputs
                currentVisible.value(result.flatMap { it.memberIds }.toSet())
                selectionToken?.let {
                    val ids = result.flatMap { cluster -> cluster.memberIds }.toSet()
                    if (currentViewportCalculated.value(it, ids)) {
                        readyOutcome = if (ids.isEmpty()) DiscoveryLoadOutcome.EMPTY else DiscoveryLoadOutcome.OBSERVED
                        readyCount = ids.size.toLong()
                    }
                }
            }
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { readyOutcome = DiscoveryLoadOutcome.FAILED; currentUnavailable.value() }
        finally { trace.end(readySpan, readyOutcome, itemCount = readyCount) }
    }

    val wantedImages = remember(clusters, imagesEnabled) {
        if (!imagesEnabled) emptySet() else clusters.filter { it.decoration == DiscoveryMarkerDecoration.IMAGE }
            .mapNotNull { AnitabiImageReference.request(it.imageUrl, AnitabiImageVariant.THUMBNAIL) }.toSet()
    }
    var appliedImageRetry by remember { mutableIntStateOf(imageRetryRevision) }
    LaunchedEffect(wantedImages, imageRetryRevision, imagesEnabled) {
        if (!imagesEnabled) {
            failedImages.retain(emptySet())
            return@LaunchedEffect
        }
        val wanted = wantedImages
        if (appliedImageRetry != imageRetryRevision) {
            failedImages.retry(wanted)
            appliedImageRetry = imageRetryRevision
        }
        retryVisibleImages(wanted, failedImages, cached = { images.get(it) != null }, now = SystemClock::elapsedRealtime) { url ->
            val result = SingletonImageLoader.get(context).execute(
                ImageRequest.Builder(context).data(url).size(240, 180).allowHardware(false).build(),
            )
            ensureActive()
            when (result) {
                is SuccessResult -> {
                    images.put(url, result.image.toBitmap())
                    imageRevision++
                    null
                }
                is ErrorResult -> {
                    if (result.throwable is CancellationException) throw result.throwable
                    imageFailure(result.throwable)
                }
            }
        }
    }

    LaunchedEffect(adapter, clusters, clusterToken, calculationInputs, imageRevision, darkTheme, points, displayPoints) {
        val map = adapter ?: return@LaunchedEffect
        val token = clusterToken
        if (clusters.isNotEmpty() && clusterInputs !== calculationInputs) return@LaunchedEffect
        fun current(): Boolean = calculationInputs === currentCalculationInputs.value &&
            (token == null || generation.accepts(token))
        if (!current()) return@LaunchedEffect
        val metadata = withContext(Dispatchers.Default) { points.associateBy { it.id } }
        val nextIds = clusters.mapTo(hashSetOf()) { it.id }
        try {
            trace.measure(DiscoveryLoadPhase.MARKER_UPDATE, clusters.size.toLong()) {
            discoveryMarkerDelta(appliedMarkers.keys, nextIds).removed.toList().forEachCooperatively(trace) { id ->
                if (!current()) return@LaunchedEffect
                map.remove(id)
                appliedMarkers.remove(id)
                visualMarkers?.remove(id)
            }
            clusters.forEachCooperatively(trace) { cluster ->
                if (!current()) return@LaunchedEffect
                val point = metadata[cluster.anchorId] ?: return@forEachCooperatively
                val coordinate = displayPoints[cluster.anchorId] ?: return@forEachCooperatively
                val image = AnitabiImageReference.request(cluster.imageUrl, AnitabiImageVariant.THUMBNAIL)
                    ?.let(images::get).takeIf { cluster.decoration == DiscoveryMarkerDecoration.IMAGE }
                val appearance = MarkerAppearance(cluster.memberIds, cluster.anchorId, coordinate, cluster.selected,
                    cluster.decoration, point.colorArgb, point.title, image, darkTheme, density, fontDensity.fontScale)
                if (appliedMarkers[cluster.id] != appearance) {
                    val artwork = discoveryMarkerArtwork(cluster, point, image, fontDensity, darkTheme)
                    val title = if (cluster.memberIds.size > 1) "${cluster.memberIds.size} \u4e2a\u5730\u70b9\uff0c${point.title}" else point.title
                    map.upsert(cluster.id, coordinate, title, artwork, cluster.selected)
                    visualMarkers?.set(cluster.id, DiscoveryVisualMarker(coordinate, artwork,
                        cluster.memberIds.size, image != null))
                    trace.increment(DiscoveryLoadCounter.MARKER_UPDATE_COUNT)
                    appliedMarkers[cluster.id] = appearance
                }
            }
            }
            if (current()) {
                trace.mark(DiscoveryLoadPhase.VIEWPORT_MARKERS_COMMITTED,
                    if (clusters.isEmpty()) DiscoveryLoadOutcome.EMPTY else DiscoveryLoadOutcome.OBSERVED,
                    itemCount = clusters.sumOf { it.memberIds.size }.toLong())
                val imageCount = appliedMarkers.values.count { it.image != null }
                trace.mark(DiscoveryLoadPhase.IMAGE_MARKERS_COMMITTED,
                    if (imageCount == 0) DiscoveryLoadOutcome.EMPTY else DiscoveryLoadOutcome.OBSERVED,
                    itemCount = imageCount.toLong())
                if (visualMarkers != null) diagnostics?.publishVisualFrame(
                    DiscoveryVisualFrame(map, viewportToken, padding.content(width, height), width, height,
                        visualMarkers.values.toList(), ::current),
                )
            }
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { currentUnavailable.value() }
    }
}

private data class MarkerAppearance(
    val members: List<String>, val anchorId: String, val coordinate: GeoPoint, val selected: Boolean,
    val decoration: DiscoveryMarkerDecoration, val color: Int, val title: String, val image: Bitmap?, val dark: Boolean,
    val density: Float, val fontScale: Float,
)


/** Bound each stretch of SDK work; no work is dropped to meet the frame budget. */
private suspend inline fun <T> List<T>.forEachCooperatively(trace: DiscoveryLoadTrace, action: (T) -> Unit) {
    var started = SystemClock.uptimeMillis()
    var segment = if (trace.enabled) System.nanoTime() else null
    var workNanos = 0L
    var segments = 0L
    try { for (item in this) {
        coroutineContext.ensureActive()
        action(item)
        if (SystemClock.uptimeMillis() - started >= 4) {
            segment?.let { workNanos += System.nanoTime() - it; segments++; segment = null }
            yield()
            started = SystemClock.uptimeMillis()
            if (trace.enabled) segment = System.nanoTime()
        }
    } } finally {
        segment?.let { workNanos += System.nanoTime() - it; segments++ }
        trace.increment(DiscoveryLoadCounter.MAIN_THREAD_SEGMENT_COUNT, segments)
        trace.increment(DiscoveryLoadCounter.MAIN_THREAD_WORK_NANOS, workNanos)
    }
}
