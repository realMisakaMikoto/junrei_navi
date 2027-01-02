package cn.anitabi.navigator.ui.map

import android.content.Context
import cn.anitabi.navigator.data.offline.offlineLibrary
import kotlinx.coroutines.flow.combine
import android.util.Log
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadError
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.security.KeyService
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.MapCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.home.MapControlAreas
import cn.anitabi.navigator.ui.settings.SourcesDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.AttributionDialogManager
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

private const val LOG_TAG = "MapLibreMapView"

/** What MapLibre calls the view of the mark in the corner. */
internal const val ATTRIBUTION_TAG = "attrView"

/**
 * The global map: MapLibre drawing the app's own style over Mapbox vector tiles, in WGS-84
 * everywhere. [onStyleLoaded] runs after every style load, including a theme change and a new Mapbox
 * token, because a new style drops every source, layer and image added at runtime.
 */
@Composable
internal fun MapLibreMapView(
    darkTheme: Boolean,
    onMapReady: (MapLibreMap) -> Unit,
    onStyleLoaded: (MapLibreMap, Style) -> Unit,
    modifier: Modifier = Modifier,
    onUnavailable: () -> Unit = {},
    onViewportSizeChanged: (width: Int, height: Int) -> Unit = { _, _ -> },
    /** Whether the map has been moved to where it is meant to open; it stays hidden until then. */
    isPlaced: Boolean = true,
    /** What covers the map. Keep the source strip and any failure message clear of it. */
    messagePadding: PaddingValues = PaddingValues(),
    coveredNames: List<android.graphics.RectF> = emptyList(),
    creditObstacles: List<ScreenRect> = emptyList(),
    creditArea: MapControlAreas? = null,
    markers: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val trace = LocalDiscoveryTrace.current
    val apiKeys = LocalApiKeys.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnMapReady = rememberUpdatedState(onMapReady)
    val currentOnStyleLoaded = rememberUpdatedState(onStyleLoaded)
    val currentOnUnavailable = rememberUpdatedState(onUnavailable)
    val currentOnSize = rememberUpdatedState(onViewportSizeChanged)
    val sources = rememberSourcesList()
    var attempt by remember { mutableIntStateOf(0) }
    var runtimeFailure by remember(attempt) { mutableStateOf(false) }
    val mapView = remember(attempt) {
        runCatching { createMapView(context) }
            .onSuccess {
                trace.increment(DiscoveryLoadCounter.SDK_VIEW_CREATE_COUNT)
                trace.mark(DiscoveryLoadPhase.SDK_VIEW_CREATED)
            }
            .onFailure { Log.w(LOG_TAG, "CREATE failed (${it.javaClass.name})") }
            .getOrNull()
    }
    val unavailable = mapView == null || runtimeFailure
    LaunchedEffect(unavailable) {
        if (unavailable) {
            trace.mark(DiscoveryLoadPhase.SDK_READY, DiscoveryLoadOutcome.FAILED, DiscoveryLoadError.SDK)
            currentOnUnavailable.value()
        }
    }
    if (unavailable) {
        MapFailedMessage(messagePadding, modifier) { attempt += 1 }
        return
    }
    requireNotNull(mapView)
    var map by remember(mapView) { mutableStateOf<MapLibreMap?>(null) }
    // An empty map is a white sheet, and a map without a place to be shows the whole world. Both stay
    // hidden behind map-coloured paper; the map then fades in, so a screen change never flashes.
    var styleShown by remember(mapView) { mutableStateOf(false) }
    var mapbox by remember(mapView) { mutableStateOf(false) }
    val localStyle = LocalMapStyleJson.current
    val labels = remember(mapView) { arrayOfNulls<StreetNames>(1) }
    val mapAlpha by animateFloatAsState(if (styleShown && isPlaced) 1f else 0f, Motion.screen(), label = "map")

    Box(
        modifier
            .background(LocalAppColors.current.surfaceMuted)
            .onFingers(onTouch = { down -> labels[0]?.onTouch(down) })
            .onSizeChanged { size -> currentOnSize.value(size.width, size.height) },
    ) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = mapAlpha })
        if (styleShown && isPlaced) markers() else MapMessage(messagePadding) {
            Text(MapCopy.LOADING, style = MaterialTheme.typography.bodyLarge, color = LocalAppColors.current.ink)
        }
        if (styleShown && isPlaced && localStyle == null) {
            MapCreditStrip(mapbox, messagePadding, creditObstacles, creditArea) { sources.isOpen = true }
        }
    }

    if (sources.isOpen) {
        val camera = if (mapbox) map?.cameraPosition else null
        val point = camera?.target?.let { cn.anitabi.navigator.core.model.GeoPoint(it.latitude, it.longitude) }
        SourcesDialog(MapCopy.SOURCES, mapSourceLinks(point, camera?.zoom)) { sources.isOpen = false }
    }
    // A map without a style has no tiles to give back.
    if (styleShown) ReleaseMapMemory(mapView)
    val covered = rememberUpdatedState(coveredNames)
    androidx.compose.runtime.SideEffect { labels[0]?.blocked = coveredNames }
    val steps = remember(mapView) { MapViewSteps(mapView) }
    DisposableEffect(steps) {
        var disposed = false
        mapView.getMapAsync { ready ->
            if (disposed) return@getMapAsync
            runCatching {
                ready.uiSettings.setCompassEnabled(false)
                ready.uiSettings.setLogoEnabled(false)
                ready.uiSettings.setAttributionEnabled(true)
                mapView.nameItsSources(ready) { sources.isOpen = true }
                map = ready
                trace.mark(DiscoveryLoadPhase.SDK_READY)
                currentOnMapReady.value(ready)
            }.onFailure {
                Log.w(LOG_TAG, "MAP_READY failed (${it.javaClass.name})")
                runtimeFailure = true
            }
        }
        onDispose {
            disposed = true
            labels[0]?.release()
            labels[0] = null
            runCatching { steps.destroy() }.onFailure { Log.w(LOG_TAG, "DESTROY failed (${it.javaClass.name})") }
            trace.increment(DiscoveryLoadCounter.SDK_VIEW_RELEASE_COUNT)
        }
    }
    // The page can get a new lifecycle while it is open. The map then goes on as it is.
    DisposableEffect(lifecycle, steps) {
        val follow = { event: Lifecycle.Event ->
            runCatching { steps.follow(event) }.onFailure {
                Log.w(LOG_TAG, "LIFECYCLE $event failed (${it.javaClass.name})")
                runtimeFailure = true
            }
        }
        val observer = LifecycleEventObserver { _, event -> follow(event) }
        // Adding the observer replays the events up to the current state.
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(map, darkTheme, apiKeys, localStyle) {
        val ready = map ?: return@LaunchedEffect
        // The first read decrypts the keys, which is too slow for the main thread.
        val tokens = withContext(Dispatchers.IO) { apiKeys.keys }.map { it[KeyService.MAPBOX] }.distinctUntilChanged()
        var styleVersion = 0L
        tokens.combine(context.offlineLibrary.revision) { token, _ -> token }.collect { token ->
            val requested = ++styleVersion
            runCatching {
                val usesMapbox = localStyle == null && (token != null ||
                    cn.anitabi.navigator.BuildConfig.MAPBOX_PUBLIC_TOKEN.isNotBlank()) && !context.offlineLibrary.hasMaps()
                ready.setStyle(Style.Builder().fromJson(localStyle ?: MapLibreRuntime.styleJson(context, darkTheme, token))) { style ->
                    if (!isActive || requested != styleVersion) return@setStyle
                    trace.mark(DiscoveryLoadPhase.BASEMAP_RENDER_OBSERVED)
                    styleShown = true
                    mapbox = usesMapbox
                    // Only a self-contained test style lacks the app's visible source strip.
                    ready.uiSettings.setAttributionEnabled(localStyle != null)
                    labels[0]?.release()
                    labels[0] = if (style.getLayer("road-names") != null) {
                        StreetNames(mapView, ready, darkTheme).also { it.blocked = covered.value }
                    } else null
                    runCatching { currentOnStyleLoaded.value(ready, style) }
                        .onFailure { Log.w(LOG_TAG, "STYLE_CALLBACK failed (${it.javaClass.name})") }
                }
            }.onFailure {
                Log.w(LOG_TAG, "STYLE failed (${it.javaClass.name})")
                runtimeFailure = true
            }
        }
    }
}

private fun createMapView(context: Context): MapView {
    check(MapLibreRuntime.isRendererSupported(context)) { "OpenGL ES 3.0 is required" }
    MapLibreRuntime.ensure(context)
    val options = MapLibreMapOptions.createFromAttributes(context)
        // A texture view composes with the cards and sheets drawn over the map.
        .textureMode(true)
        .localIdeographFontFamilyEnabled(true)
        .localIdeographFontFamily("sans-serif")
        .compassEnabled(false)
        .logoEnabled(false)
        .attributionEnabled(true)
    return MapView(context, options).apply { onCreate(null) }
}

/**
 * The mark in the corner leads to the app's own list, by [onOpen]. MapLibre's own box is headed by its name and lists
 * nothing but links. What it says to screen readers is in the language of the phone, unlike the rest of the app.
 */
internal fun MapView.nameItsSources(map: MapLibreMap, onOpen: () -> Unit) {
    contentDescription = MapCopy.MAP
    findViewWithTag<View>(ATTRIBUTION_TAG)?.contentDescription = MapCopy.SOURCES
    map.uiSettings.setAttributionDialogManager(object : AttributionDialogManager(context, map) {
        override fun onClick(view: View) = onOpen()
    })
}

@Composable
private fun MapFailedMessage(padding: PaddingValues, modifier: Modifier, onRetry: () -> Unit) {
    val c = LocalAppColors.current
    MapMessage(padding, modifier) {
        Text(MapCopy.MAP_DOWN, style = MaterialTheme.typography.titleMedium, color = c.ink, textAlign = TextAlign.Center)
        Text(MapCopy.KEPT, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted, textAlign = TextAlign.Center)
        OutlineButton(CommonCopy.RETRY, onRetry)
    }
}

/** An isolated host can supply a self-contained style for local rendering tests. */
internal val LocalMapStyleJson = androidx.compose.runtime.staticCompositionLocalOf<String?> { null }
