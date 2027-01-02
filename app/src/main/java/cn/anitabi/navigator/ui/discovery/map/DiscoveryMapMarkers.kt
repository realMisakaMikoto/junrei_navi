package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.data.discovery.measure
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.ImageFailureBackoff
import cn.anitabi.navigator.data.images.imageFailure
import cn.anitabi.navigator.data.images.retryVisibleImages
import cn.anitabi.navigator.diagnostics.DiscoveryDiagnostics
import cn.anitabi.navigator.diagnostics.DiscoveryVisualDot
import cn.anitabi.navigator.diagnostics.DiscoveryVisualFrame
import cn.anitabi.navigator.diagnostics.DiscoveryVisualMarker
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.discovery.LocalCoverSheet
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val COVER_CACHE_BYTES = 8 * 1024 * 1024
private const val VISUAL_DOT_SAMPLES = 64
/** Lone dots for a probe sit at least this many dot radii from any other dot. */
private const val VISUAL_DOT_GAP_RADII = 4f

private class DiscoveryCoverCache : LruCache<String, Bitmap>(COVER_CACHE_BYTES) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}

/** Work covers, loaded for the covers in view only, with backoff after failures. */
private class DiscoveryCovers {
    val images = DiscoveryCoverCache()
    val failures = ImageFailureBackoff()
    var revision by mutableIntStateOf(0)
}

@Composable
internal fun DiscoveryMarkersEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    imageRetryRevision: Int,
    events: State<DiscoveryMapEvents>,
) {
    val context = LocalContext.current
    val trace = LocalDiscoveryTrace.current
    val diagnostics = if (BuildConfig.DISCOVERY_MEASUREMENT)
        (context.applicationContext as? AnitabiApplication)?.discoveryDiagnostics else null
    val covers = remember { DiscoveryCovers() }
    DiscoveryCoverLoader(covers, state.viewport, scene, imageRetryRevision)
    val view = state.viewport
    if (view.clusters.isNotEmpty() && !state.cameraMoving && view.cameraRevision == state.cameraRevision) {
        for (placement in view.avatars) {
            val look = remember(placement, covers.revision, scene.imagesEnabled, scene.fontDensity, scene.darkTheme) {
                placement.look(covers.images, scene)
            }
            val image = remember(look) {
                discoveryAvatarArtwork(look.title, look.color, look.cover, scene.fontDensity, look.dark).bitmap.asImageBitmap()
            }
            val box = placement.bounds
            Image(image, look.title, Modifier.offset { IntOffset(box.left.roundToInt(), box.top.roundToInt()) }
                .size((image.width / scene.density).dp, (image.height / scene.density).dp)
                .semantics { onClick("查看作品") { events.value.onSubjectClick(placement.avatar.subjectId); true } })
        }
    }
    val visual = remember(session) { if (diagnostics != null) mutableMapOf<String, DiscoveryVisualMarker>() else null }
    LaunchedEffect(session, state.viewport, scene.focusedPointId, scene.selectedIds, state.displayPoints, scene.points,
        covers.revision, scene.darkTheme, scene.imagesEnabled, scene.fontDensity) {
        val active = session ?: return@LaunchedEffect
        val viewport = state.viewport
        val specs = withContext(Dispatchers.Default) { markerSpecs(viewport, state.displayPoints, covers.images, scene) }
        try {
            trace.measure(DiscoveryLoadPhase.MARKER_UPDATE, specs.size.toLong()) {
                // Counted views draw both covers and highlights above the map. Do not leave a second
                // native hit target behind when a cover moves or the view returns to street level.
                val native = if (viewport.clusters.isEmpty()) specs else emptyList()
                native.forEachCooperatively(trace) { spec ->
                    val artwork = active.markers.upsert(spec) ?: return@forEachCooperatively
                    trace.increment(DiscoveryLoadCounter.MARKER_UPDATE_COUNT)
                    visual?.set(spec.id, DiscoveryVisualMarker(spec.coordinate, artwork, 1, (spec.look as? AvatarLook)?.cover != null))
                }
                active.markers.retain(native.mapTo(HashSet()) { it.id }).forEach { visual?.remove(it) }
            }
            if (viewport.inputs == null || viewport.inputs !== state.currentInputs) return@LaunchedEffect
            markCommitted(trace, viewport, specs)
            if (diagnostics != null && visual != null) publishFrame(diagnostics, active, state, scene, viewport, visual.values.toList())
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { events.value.onUnavailable() }
    }
}

@Composable
private fun DiscoveryCoverLoader(covers: DiscoveryCovers, viewport: DiscoveryViewportDots, scene: DiscoveryMapScene, retryRevision: Int) {
    val context = LocalContext.current
    val wanted = remember(viewport, scene.imagesEnabled) {
        if (!scene.imagesEnabled) emptySet()
        else viewport.avatars.mapNotNull { AnitabiImageReference.request(it.coverUrl, AnitabiImageVariant.THUMBNAIL) }.toSet()
    }
    var appliedRetry by remember { mutableIntStateOf(retryRevision) }
    val sheet = LocalCoverSheet.current
    LaunchedEffect(wanted, retryRevision, scene.imagesEnabled, sheet) {
        if (!scene.imagesEnabled) return@LaunchedEffect covers.failures.retain(emptySet())
        if (sheet != null) {
            var changed = false
            for (url in wanted) {
                if (covers.images.get(url) != null) continue
                val icon = sheet.icon(url) ?: continue
                covers.images.put(url, icon)
                changed = true
            }
            if (changed) covers.revision++
        }
        if (appliedRetry != retryRevision) {
            covers.failures.retry(wanted)
            appliedRetry = retryRevision
        }
        val size = discoveryAvatarCoverPx(scene.density)
        retryVisibleImages(wanted, covers.failures, cached = { covers.images.get(it) != null }, now = SystemClock::elapsedRealtime) { url ->
            val result = SingletonImageLoader.get(context).execute(
                ImageRequest.Builder(context).data(url).size(size, size).allowHardware(false).build(),
            )
            ensureActive()
            when (result) {
                is SuccessResult -> {
                    covers.images.put(url, result.image.toBitmap())
                    covers.revision++
                    null
                }
                is ErrorResult -> {
                    if (result.throwable is CancellationException) throw result.throwable
                    imageFailure(result.throwable)
                }
            }
        }
    }
}

/** Everything an avatar's artwork depends on; the cover compares by identity. */
private data class AvatarLook(val title: String, val color: Int, val cover: Bitmap?, val dark: Boolean, val density: Float, val fontScale: Float)
private data class HighlightLook(val color: Int, val selected: Boolean, val dark: Boolean, val density: Float)

private fun DiscoveryAvatarPlacement.look(images: DiscoveryCoverCache, scene: DiscoveryMapScene): AvatarLook {
    val cover = if (!scene.imagesEnabled) null
    else AnitabiImageReference.request(coverUrl, AnitabiImageVariant.THUMBNAIL)?.let(images::get)
    return AvatarLook(title, colorArgb, cover, scene.darkTheme, scene.density, scene.fontDensity.fontScale)
}

private fun markerSpecs(
    viewport: DiscoveryViewportDots,
    displayPoints: Map<String, GeoPoint>,
    images: DiscoveryCoverCache,
    scene: DiscoveryMapScene,
): List<DiscoveryMarkerSpec> {
    val avatars = viewport.avatars.mapNotNull { placement ->
        val coordinate = displayPoints[placement.avatar.anchorId] ?: return@mapNotNull null
        val look = placement.look(images, scene)
        DiscoveryMarkerSpec(placement.avatar.markerId, coordinate, placement.title, onTop = false, look) {
            discoveryAvatarArtwork(placement.title, placement.colorArgb, look.cover, scene.fontDensity, scene.darkTheme)
        }
    }
    if (viewport.clusters.isNotEmpty()) return avatars
    val highlightIds = discoveryHighlightIds(scene.focusedPointId, scene.selectedIds, viewport.ids)
    val byId = if (highlightIds.isEmpty()) emptyMap()
    else HashSet(highlightIds).let { wanted -> scene.points.filter { it.id in wanted }.associateBy { it.id } }
    val highlights = highlightIds.mapNotNull { id ->
        val point = byId[id] ?: return@mapNotNull null
        val coordinate = displayPoints[id] ?: return@mapNotNull null
        val selected = id in scene.selectedIds
        DiscoveryMarkerSpec(pointMarkerId(id), coordinate, point.title, onTop = true,
            HighlightLook(point.colorArgb, selected, scene.darkTheme, scene.density)) {
            discoveryHighlightArtwork(point.colorArgb, selected, scene.density, scene.darkTheme)
        }
    }
    return avatars + highlights
}

private fun markCommitted(trace: DiscoveryLoadTrace, viewport: DiscoveryViewportDots, specs: List<DiscoveryMarkerSpec>) {
    trace.mark(DiscoveryLoadPhase.VIEWPORT_MARKERS_COMMITTED,
        if (viewport.visible.isEmpty()) DiscoveryLoadOutcome.EMPTY else DiscoveryLoadOutcome.OBSERVED,
        itemCount = viewport.visible.size.toLong())
    val imageCount = specs.count { (it.look as? AvatarLook)?.cover != null }
    trace.mark(DiscoveryLoadPhase.IMAGE_MARKERS_COMMITTED,
        if (imageCount == 0) DiscoveryLoadOutcome.EMPTY else DiscoveryLoadOutcome.OBSERVED,
        itemCount = imageCount.toLong())
}

/** Measurement builds only: what is on screen now, for pixel probes. */
private fun publishFrame(
    diagnostics: DiscoveryDiagnostics,
    session: DiscoveryMapSession,
    state: DiscoveryMapState,
    scene: DiscoveryMapScene,
    viewport: DiscoveryViewportDots,
    markers: List<DiscoveryVisualMarker>,
) {
    val map = session.map
    val style = discoveryDotStyle(map.camera().zoom, scene.density)
    val project = map.projector()
    val blocked = markers.map { marker ->
        val at = project(marker.displayCoordinate)
        val icon = marker.icon
        val left = at.x - icon.anchorX * icon.bitmap.width
        val top = at.y - icon.anchorY * icon.bitmap.height
        ScreenRect(left, top, left + icon.bitmap.width, top + icon.bitmap.height)
    }
    val snapshot = session.dots.snapshot
    val dots = isolatedDiscoveryDots(viewport.visible, style.outerRadiusPx * VISUAL_DOT_GAP_RADII, blocked, VISUAL_DOT_SAMPLES)
        .mapNotNull { dot ->
            val coordinate = state.displayPoints[dot.id] ?: return@mapNotNull null
            val color = snapshot.indexOf(dot.id)?.let(snapshot::colorAt) ?: return@mapNotNull null
            DiscoveryVisualDot(coordinate, color, style.radiusPx, style.strokePx, discoveryDotStrokeColor(scene.darkTheme))
        }
    diagnostics.publishVisualFrame(DiscoveryVisualFrame(map, scene.viewportToken, scene.padding.content(state.width, state.height),
        state.width, state.height, markers,
        isCurrent = { state.viewport === viewport && viewport.inputs === state.currentInputs && !state.cameraMoving },
        dots = dots))
}
