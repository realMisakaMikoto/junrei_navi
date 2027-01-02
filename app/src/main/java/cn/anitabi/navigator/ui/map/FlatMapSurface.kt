package cn.anitabi.navigator.ui.map

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.Network
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.withRotation
import cn.anitabi.navigator.data.offline.offlineLibrary
import cn.anitabi.navigator.ui.copy.MapCopy
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.map.*
import cn.anitabi.navigator.ui.home.MapControlAreas
import cn.anitabi.navigator.ui.settings.SourcesDialog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

private val readers = Dispatchers.IO.limitedParallelism(3)

/** One screen's transient street cache. No downloaded area, map settings or data are changed by browsing. */
@Composable
internal fun FlatMapSurface(
    camera: FlatCamera,
    modifier: Modifier,
    padding: PaddingValues,
    obstacles: List<ScreenRect>,
    onSize: (IntSize) -> Unit,
    creditArea: MapControlAreas? = null,
    drawOverlay: (Canvas, FlatProjection) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val dark = LocalAppColors.current.isDark
    val sources = rememberSourcesList()
    val cache = remember(camera, dark) { LruCache<StreetTileKey, StreetTile>(18) }
    val vectors = remember(camera) {
        object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
            override fun sizeOf(key: String, value: ByteArray) = value.size.coerceAtLeast(512)
        }
    }
    var redraw by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var missing by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        if (waiting) delay(450)
        loading = waiting
    }
    DisposableEffect(camera) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { retry++ }
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }
        onDispose {
            camera.interrupt()
            runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }
    LaunchedEffect(camera, cache, retry) {
        // Reordering the same visible tiles during a pan must not cancel their in-flight reads.
        snapshotFlow { camera.projection.tiles(camera.viewport.width, camera.viewport.height).toSet() }.collectLatest { visible ->
            if (visible.isEmpty()) return@collectLatest
            delay(90)
            var failed = false
            coroutineScope {
                val missingKeys = visible.filter { cache[it] == null }
                missing = false
                waiting = missingKeys.size == visible.size
                for ((source, keys) in missingKeys.groupBy { it.source }) {
                    launch {
                        val tiles = withContext(readers) {
                            try {
                                val bytes = vectors[source] ?: context.offlineLibrary.maps.visibleTile(source)?.also {
                                    if (keys.first().sourceZoom == 14) vectors.put(source, it)
                                }
                                ensureActive()
                                bytes?.let { paintStreetTiles(it, keys, dark) }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            }
                        }
                        if (tiles == null) failed = true else {
                            for ((key, tile) in tiles) cache.put(key, tile)
                            waiting = false
                            redraw++
                        }
                    }
                }
            }
            waiting = false
            missing = failed
        }
    }
    Box(modifier.onSizeChanged { camera.viewport = it; onSize(it) }.testTag("software_map")) {
        Canvas(Modifier.matchParentSize().semantics { contentDescription = MapCopy.MAP }.flatGestures(camera)) {
            val view = camera.projection
            val canvas = drawContext.canvas.nativeCanvas
            canvas.drawColor(streetPaper(dark))
            if (redraw > 0) canvas.drawStreets(view, camera.viewport, cache, dark, obstacles)
            drawOverlay(canvas, view)
        }
        MapCreditStrip(false, padding, obstacles, creditArea) { sources.isOpen = true }
        if (missing || loading) Surface(
            Modifier.align(Alignment.TopCenter).padding(padding).layout { item, constraints ->
                val child = item.measure(constraints)
                val left = padding.calculateLeftPadding(layoutDirection).toPx() + (constraints.maxWidth - child.width) / 2
                val top = padding.calculateTopPadding().toPx()
                val gap = Space.s.roundToPx()
                var offset = gap
                for (box in obstacles.sortedBy { it.top }) {
                    val y = top + offset
                    if (box.intersects(ScreenRect(left, y, left + child.width, y + child.height))) {
                        offset = (box.bottom - top).toInt() + gap
                    }
                }
                val extra = offset.coerceAtMost(constraints.maxHeight - child.height)
                layout(child.width, child.height + extra) { child.place(0, extra) }
            }.then(if (creditArea != null) Modifier.onGloballyPositioned(creditArea.reserve("retry")) else Modifier),
            shape = Shapes.pill, color = LocalAppColors.current.surface,
        ) {
            if (missing) TextAction("街道未载入，点此重试", { retry++ }, Modifier.testTag("software_map_retry"))
            else Text("正在加载街道…", Modifier.padding(horizontal = Space.m, vertical = Space.s),
                color = LocalAppColors.current.inkMuted)
        }
    }
    if (sources.isOpen) SourcesDialog(MapCopy.SOURCES, mapSourceLinks(null, null)) { sources.isOpen = false }
}

private fun Modifier.flatGestures(camera: FlatCamera) = pointerInput(camera) {
    detectTapGestures(
        onTap = { camera.tap(ScreenPoint(it.x, it.y), false) },
        onLongPress = { camera.tap(ScreenPoint(it.x, it.y), true) },
        onDoubleTap = {
            camera.interrupt()
            camera.onGesture()
            val view = camera.projection
            camera.fly(view.transform(ScreenPoint(it.x, it.y), 0f, 0f, minOf(view.pose.zoom + 1.5f, camera.maxZoom)),
                230, {}, {})
        },
    )
}.pointerInput(camera) {
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false)
        var moving = false
        try {
            do {
                val event = awaitPointerEvent()
                val pan = event.calculatePan()
                val zoom = event.calculateZoom()
                val center = event.calculateCentroid(useCurrent = false)
                if (event.changes.none { it.pressed }) break
                if (!moving && (zoom != 1f || (center - first.position).getDistance() >= viewConfiguration.touchSlop)) {
                    camera.interrupt()
                    camera.onGesture()
                    moving = true
                }
                if (moving) {
                    event.changes.forEach { it.consume() }
                    camera.drag(ScreenPoint(center.x, center.y), pan.x, pan.y, zoom)
                }
            } while (true)
        } finally {
            if (moving) camera.onRest()
        }
    }
}

private fun Canvas.drawStreets(
    view: FlatProjection, viewport: IntSize, cache: LruCache<StreetTileKey, StreetTile>,
    dark: Boolean, obstacles: List<ScreenRect>,
) {
    val tiles = view.tiles(viewport.width, viewport.height)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val labels = ArrayList<Pair<StreetName, ScreenPoint>>()
    val pivot = view.pivot
    withRotation(-view.pose.bearing, pivot.x, pivot.y) {
        for (key in tiles) {
            val count = 1 shl key.zoom
            val side = (view.scale / count).toFloat()
            val left = pivot.x + ((key.x.toDouble() / count - view.origin.x) * view.scale).toFloat()
            val top = pivot.y + ((key.y.toDouble() / count - view.origin.y) * view.scale).toFloat()
            val target = RectF(left, top, left + side + .5f, top + side + .5f)
            val tile = cache[key]
            if (tile == null) {
                // During a pinch show only the matching portion of the last wider view, without old labels.
                var parent = key.parent()
                while (parent != null && key.zoom - parent.zoom <= 2) {
                    val image = cache[parent]?.image
                    if (image != null) {
                        val pieces = 1 shl (key.zoom - parent.zoom)
                        val span = image.width / pieces
                        val x = key.x.mod(pieces) * span
                        val y = key.y.mod(pieces) * span
                        drawBitmap(image, Rect(x, y, x + span, y + span), target, paint)
                        break
                    }
                    parent = parent.parent()
                }
                continue
            }
            drawBitmap(tile.image, null, target, paint)
            for (label in tile.labels) {
                val point = WorldPoint((key.x + label.x.toDouble()) / count, (key.y + label.y.toDouble()) / count)
                val screen = view.project(point.toGeo())
                if (screen.x in 0f..viewport.width.toFloat() && screen.y in 0f..viewport.height.toFloat()) labels += label to screen
            }
        }
    }
    paint.textAlign = Paint.Align.CENTER
    val d = view.density
    val placed = obstacles.toMutableList()
    val used = HashSet<String>()
    for ((label, at) in labels.sortedByDescending { it.first.priority }) {
        if (used.size >= 60) break
        if (label.name in used) continue
        paint.textSize = (if (label.priority >= 4) 14 else 11) * d
        val half = paint.measureText(label.name) / 2 + 5 * d
        val box = ScreenRect(at.x - half, at.y - 14 * d, at.x + half, at.y + 6 * d)
        if (box.left < 0 || box.right > viewport.width || placed.any(box::intersects)) continue
        placed.add(box)
        used.add(label.name)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * d
        paint.color = streetPaper(dark)
        drawText(label.name, at.x, at.y, paint)
        paint.style = Paint.Style.FILL
        paint.color = when {
            dark -> 0xffe0e4e5.toInt()
            label.priority >= 4 -> 0xff26507f.toInt()
            else -> 0xff58616a.toInt()
        }
        drawText(label.name, at.x, at.y, paint)
    }
}
