package cn.anitabi.navigator.ui.map

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadError
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.MapCopy
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

private const val LOG_TAG = "MapLibreMapView"

/**
 * The app's one base map: MapLibre drawing the app's own style over Mapbox vector tiles, in WGS-84
 * everywhere. [onStyleLoaded] runs after every style load, including a theme change, because a new
 * style drops every source, layer and image added at runtime.
 */
@Composable
internal fun MapLibreMapView(
    darkTheme: Boolean,
    onMapReady: (MapLibreMap) -> Unit,
    onStyleLoaded: (MapLibreMap, Style) -> Unit,
    modifier: Modifier = Modifier,
    onUnavailable: () -> Unit = {},
    onViewportSizeChanged: (width: Int, height: Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val trace = LocalDiscoveryTrace.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnMapReady = rememberUpdatedState(onMapReady)
    val currentOnStyleLoaded = rememberUpdatedState(onStyleLoaded)
    val currentOnUnavailable = rememberUpdatedState(onUnavailable)
    val currentOnSize = rememberUpdatedState(onViewportSizeChanged)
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
        MapUnavailablePanel(modifier) { attempt += 1 }
        return
    }
    requireNotNull(mapView)
    var map by remember(mapView) { mutableStateOf<MapLibreMap?>(null) }

    AndroidView(
        factory = { mapView },
        modifier = modifier.onSizeChanged { size -> currentOnSize.value(size.width, size.height) },
    )

    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        var disposed = false
        val observer = LifecycleEventObserver { _, event ->
            runCatching {
                when (event) {
                    Lifecycle.Event.ON_START -> if (!started) { mapView.onStart(); started = true }
                    Lifecycle.Event.ON_RESUME -> if (!resumed) { mapView.onResume(); resumed = true }
                    Lifecycle.Event.ON_PAUSE -> if (resumed) { mapView.onPause(); resumed = false }
                    Lifecycle.Event.ON_STOP -> if (started) { mapView.onStop(); started = false }
                    else -> Unit
                }
            }.onFailure {
                Log.w(LOG_TAG, "LIFECYCLE $event failed (${it.javaClass.name})")
                runtimeFailure = true
            }
        }
        // Adding the observer replays the events up to the current state.
        lifecycle.addObserver(observer)
        mapView.getMapAsync { ready ->
            if (disposed) return@getMapAsync
            runCatching {
                ready.uiSettings.setCompassEnabled(false)
                ready.uiSettings.setLogoEnabled(false)
                ready.uiSettings.setAttributionEnabled(true)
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
            lifecycle.removeObserver(observer)
            runCatching {
                if (resumed) mapView.onPause()
                if (started) mapView.onStop()
                mapView.onDestroy()
            }.onFailure { Log.w(LOG_TAG, "DESTROY failed (${it.javaClass.name})") }
            trace.increment(DiscoveryLoadCounter.SDK_VIEW_RELEASE_COUNT)
        }
    }

    LaunchedEffect(map, darkTheme) {
        val ready = map ?: return@LaunchedEffect
        runCatching {
            ready.setStyle(Style.Builder().fromJson(MapLibreRuntime.styleJson(context, darkTheme))) { style ->
                trace.mark(DiscoveryLoadPhase.BASEMAP_RENDER_OBSERVED)
                runCatching { currentOnStyleLoaded.value(ready, style) }
                    .onFailure { Log.w(LOG_TAG, "STYLE_CALLBACK failed (${it.javaClass.name})") }
            }
        }.onFailure {
            Log.w(LOG_TAG, "STYLE failed (${it.javaClass.name})")
            runtimeFailure = true
        }
    }
}

private fun createMapView(context: Context): MapView {
    check(MapLibreRuntime.isRendererSupported(context)) { "OpenGL ES 3.0 is required" }
    MapLibreRuntime.ensure(context)
    val options = MapLibreMapOptions.createFromAttributes(context)
        // A texture view composes with the cards and sheets drawn over the map.
        .textureMode(true)
        .compassEnabled(false)
        .logoEnabled(false)
        .attributionEnabled(true)
    return MapView(context, options).apply { onCreate(null) }
}

@Composable
private fun MapUnavailablePanel(modifier: Modifier, onRetry: () -> Unit) {
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(MapCopy.MAP_DOWN, style = MaterialTheme.typography.titleMedium)
            Text(MapCopy.KEPT, modifier = Modifier.padding(top = 8.dp))
            Button(onClick = onRetry, modifier = Modifier.padding(top = 16.dp)) { Text(CommonCopy.RETRY) }
        }
    }
}
