package cn.anitabi.navigator.ui.map

import android.util.Log
import android.view.View
import android.os.Bundle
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadError
import com.amap.api.maps.AMap
import com.amap.api.maps.MapView
import cn.anitabi.navigator.ui.copy.MapCopy
import cn.anitabi.navigator.ui.copy.CommonCopy

private const val AMAP_LOG_TAG = "AmapMapView"

@Composable
internal fun AmapMapView(
    privacyReady: Boolean,
    onMapReady: (AMap) -> Unit,
    modifier: Modifier = Modifier,
    onUnavailable: () -> Unit = {},
    onViewportSizeChanged: (width: Int, height: Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val trace = LocalDiscoveryTrace.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnMapReady = rememberUpdatedState(onMapReady)
    val currentOnUnavailable = rememberUpdatedState(onUnavailable)
    val currentOnViewportSizeChanged = rememberUpdatedState(onViewportSizeChanged)
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < .5f
    var attempt by remember { mutableIntStateOf(0) }
    var runtimeFailure by remember(attempt) { mutableStateOf(false) }
    var savedMapState by rememberSaveable { mutableStateOf<Bundle?>(null) }
    val readiness = remember(privacyReady, attempt) { AmapMapReadiness() }
    val releaseRecorded = remember(privacyReady, attempt) { java.util.concurrent.atomic.AtomicBoolean(false) }
    fun recordRelease() {
        if (trace.enabled && releaseRecorded.compareAndSet(false, true)) trace.increment(DiscoveryLoadCounter.SDK_VIEW_RELEASE_COUNT)
    }
    val creation: Result<SingleLiveMapLease<MapView>> = remember(privacyReady, attempt) {
        runCatching {
            createAmapMapIfReady(privacyReady, { isAmapNativeMapLibraryAvailable(context) }) {
                processMapCoordinator.acquire(MapProvider.AMAP) {
                    val view = MapView(context)
                    trace.increment(DiscoveryLoadCounter.SDK_VIEW_CREATE_COUNT)
                    trace.mark(DiscoveryLoadPhase.SDK_VIEW_CREATED)
                    trace.mark(DiscoveryLoadPhase.BASEMAP_RENDER_OBSERVED, DiscoveryLoadOutcome.NOT_OBSERVED)
                    try {
                        view.onCreate(savedMapState)
                        // Register before AndroidView can attach/start the native surface.
                        // The event is retained even if it precedes our lifecycle effect.
                        view.map.setOnMapLoadedListener {
                            view.post {
                                if (!readiness.isClosed) {
                                    trace.mark(DiscoveryLoadPhase.BASEMAP_RENDER_OBSERVED)
                                    readiness.onMapLoaded()
                                }
                            }
                        }
                        view
                    } catch (error: Throwable) {
                        recordRelease()
                        runCatching(view::onDestroy)
                            .onFailure { destroyError ->
                                logAmapFailure("ON_DESTROY_AFTER_CREATE_FAILURE", destroyError)
                            }
                        throw error
                    }
                }.also { lease ->
                    // A provider switch can retire this lease before its DisposableEffect runs.
                    // Still release the constructed SDK view in that narrow lifecycle window.
                    lease.installDestroyAction {
                        recordRelease()
                        readiness.close()
                        runCatching { lease.value.map.setOnMapLoadedListener(null) }
                        runCatching(lease.value::onDestroy)
                            .onFailure { error -> logAmapFailure("ON_DESTROY_BEFORE_ATTACH", error) }
                    }
                }
            }
        }.onFailure { error -> logAmapFailure("CONSTRUCTOR", error) }
    }
    val lease = creation.getOrNull()
    val mapView = lease?.value
    val unavailable = mapView == null || runtimeFailure

    LaunchedEffect(unavailable) {
        if (unavailable) {
            trace.mark(DiscoveryLoadPhase.SDK_READY, DiscoveryLoadOutcome.FAILED, DiscoveryLoadError.SDK)
            currentOnUnavailable.value()
        }
    }

    if (unavailable) {
        AmapUnavailablePanel(
            modifier = modifier,
            privacyReady = privacyReady,
            onRetry = {
                runtimeFailure = false
                attempt += 1
            },
        )
        return
    }
    requireNotNull(lease)
    requireNotNull(mapView)
    var readyMap by remember(mapView) { mutableStateOf<AMap?>(null) }

    LaunchedEffect(readyMap, darkTheme) {
        val map = readyMap ?: return@LaunchedEffect
        if (lease.isDestroyed) return@LaunchedEffect
        runCatching {
            map.mapType = if (darkTheme) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL
        }.onFailure { error ->
            logAmapFailure("THEME", error)
            runtimeFailure = true
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier.onSizeChanged { size ->
            currentOnViewportSizeChanged.value(size.width, size.height)
        },
    )

    DisposableEffect(lifecycleOwner, mapView, lease) {
        if (lease.isDestroyed) {
            return@DisposableEffect onDispose {}
        }
        var resumed = false
        var mapDelivered = false
        var disposed = false

        fun failSafely(stage: String, block: () -> Unit): Boolean = try {
            block()
            true
        } catch (error: RuntimeException) {
            logAmapFailure(stage, error)
            runtimeFailure = true
            false
        }

        fun pause() {
            if (!resumed) return
            runCatching(mapView::onPause)
                .onFailure { error -> logAmapFailure("ON_PAUSE", error) }
            resumed = false
        }

        fun activate() {
            if (disposed || lease.isDestroyed) return
            if (!mapView.isAttachedToWindow) return
            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
            if (!resumed) resumed = failSafely("ON_RESUME", mapView::onResume)
            if (!resumed || mapDelivered || !readiness.loaded) return
            mapDelivered = failSafely("GET_MAP") {
                if (!disposed) {
                    checkNotNull(mapView.map.projection) { "AMap projection is not ready after map loading" }
                    readyMap = mapView.map
                    trace.mark(DiscoveryLoadPhase.SDK_READY)
                    currentOnMapReady.value(mapView.map)
                }
            }
        }

        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = activate()

            override fun onViewDetachedFromWindow(view: View) = pause()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> activate()
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                -> pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        mapView.addOnAttachStateChangeListener(attachListener)
        lease.installDestroyAction {
            recordRelease()
            disposed = true
            readiness.close()
            runCatching { mapView.map.setOnMapLoadedListener(null) }
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.removeOnAttachStateChangeListener(attachListener)
            pause()
            runCatching(mapView::onDestroy)
                .onFailure { error -> logAmapFailure("ON_DESTROY", error) }
        }
        readiness.listen(::activate)
        activate()

        onDispose {
            if (!lease.isDestroyed) {
                runCatching {
                    Bundle().also { state ->
                        mapView.onSaveInstanceState(state)
                        savedMapState = state
                    }
                }.onFailure { error -> logAmapFailure("ON_SAVE_INSTANCE_STATE", error) }
            }
            lease.close()
        }
    }
}

private fun logAmapFailure(stage: String, error: Throwable) {
    Log.w(AMAP_LOG_TAG, "$stage failed (${error.javaClass.name})")
}

@Composable
private fun AmapUnavailablePanel(
    modifier: Modifier,
    privacyReady: Boolean,
    onRetry: () -> Unit,
) {
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(MapCopy.AMAP_DOWN, style = MaterialTheme.typography.titleMedium)
            Text(
                if (privacyReady) {
                    MapCopy.KEPT
                } else {
                    MapCopy.AMAP_NOT_READY
                },
                modifier = Modifier.padding(top = 8.dp),
            )
            Button(onClick = onRetry, modifier = Modifier.padding(top = 16.dp)) {
                Text(CommonCopy.RETRY)
            }
        }
    }
}
