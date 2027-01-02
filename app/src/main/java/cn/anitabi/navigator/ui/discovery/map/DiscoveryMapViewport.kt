package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Coalesce adjacent camera-idle callbacks without delaying a settled thumbnail by a third of a second. */
private const val PREVIEW_SETTLE_MILLIS = 48L
private const val VIEWPORT_SETTLE_MILLIS = 300L
/** Dot tiles are rebuilt once their inputs have rested this long. */
private const val DOT_LAYER_SETTLE_MILLIS = 250L
private const val DOT_SWEEP_INTERVAL_MILLIS = 100L

/**
 * Keeps one dot tile layer in step with the points, their colours and the theme. Detail-only
 * refreshes produce the same signature and redraw nothing.
 */
@Composable
internal fun DiscoveryDotsEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    events: State<DiscoveryMapEvents>,
) {
    val indexReady = state.index?.key == scene.indexKey
    val points = rememberUpdatedState(scene.points)
    LaunchedEffect(session, indexReady, state.displayPoints, scene.darkTheme) {
        val active = session ?: return@LaunchedEffect
        if (!indexReady) return@LaunchedEffect
        val display = state.displayPoints
        // Conflated, never restarted: a list republished faster than the settle delay still draws.
        snapshotFlow { points.value }.conflate().collect { latest ->
            if (state.wholeDots?.areOf(latest, display) != true) delay(DOT_LAYER_SETTLE_MILLIS)
            try { showDots(state, active, scene, display, latest) }
            catch (error: CancellationException) { throw error }
            catch (_: RuntimeException) { events.value.onUnavailable() }
        }
    }
    LaunchedEffect(session, session?.dotRevision) {
        val active = session ?: return@LaunchedEffect
        try {
            while (active.dots.sweep()) delay(DOT_SWEEP_INTERVAL_MILLIS)
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { events.value.onUnavailable() }
    }
}

/** Shows a new dot layer when the drawn points, colours or theme changed; otherwise nothing. */
private suspend fun showDots(
    state: DiscoveryMapState,
    session: DiscoveryMapSession,
    scene: DiscoveryMapScene,
    display: Map<String, GeoPoint>,
    points: List<DiscoveryMapPoint>,
) {
    val known = listOfNotNull(session.dots.snapshot, state.wholeDots?.snapshot)
    val snapshot = state.wholeDots?.takeIf { it.areOf(points, display) }?.snapshot
        ?: withContext(Dispatchers.Default) { dotSnapshot(points, display, known) }
    if (scene.showsEveryWork) state.wholeDots = DiscoveryWholeDots(points, display, snapshot)
    val key = DiscoveryDotLayerKey(snapshot.signature, scene.darkTheme)
    if (key == session.dots.key) return
    session.dots.show(DiscoveryDotSource(snapshot, discoveryDotStrokeColor(scene.darkTheme)), key)
    session.dotRevision++
}

/** The dots of [points]: one of the [known] sets if it is the same, as after a change of details only. */
private suspend fun dotSnapshot(
    points: List<DiscoveryMapPoint>,
    display: Map<String, GeoPoint>,
    known: List<DiscoveryDotSnapshot>,
): DiscoveryDotSnapshot {
    val inputs = points.mapNotNull { point ->
        display[point.id]?.let { DiscoveryDotInput(point.id, point.subjectId, it, point.colorArgb) }
    }
    val signature = DiscoveryDotSnapshot.signatureOf(inputs)
    val worker = coroutineContext
    return known.find { it.signature == signature } ?: DiscoveryDotSnapshot.build(inputs) { worker.ensureActive() }
}

/** Reads the settled view: the dots inside the visible content area and the covers to show. */
@Composable
internal fun DiscoveryViewportEffect(
    state: DiscoveryMapState,
    session: DiscoveryMapSession?,
    scene: DiscoveryMapScene,
    command: DiscoveryCameraCommand?,
    events: State<DiscoveryMapEvents>,
) {
    val trace = LocalDiscoveryTrace.current
    val inputs = remember(session, scene.dataVersion, state.cameraRevision, session?.dotRevision, scene.points, scene.selectedIds,
        scene.focusedPointId, scene.padding, scene.imagesEnabled, scene.scenePreviews, state.width, state.height, scene.fontDensity,
        scene.viewportToken, scene.controlAreas) { Any() }
    SideEffect { state.currentInputs = inputs }
    LaunchedEffect(state.index, inputs, state.cameraMoving, session?.pendingCommand) {
        val active = session ?: return@LaunchedEffect
        val index = state.index ?: return@LaunchedEffect
        if (index.key != scene.indexKey || state.width <= 0 || state.height <= 0) return@LaunchedEffect
        if (state.cameraMoving || active.pendingCommand != null) return@LaunchedEffect
        if (command != null && state.consumedCommand != command.sequence) return@LaunchedEffect
        ViewportRead(active, state, scene, index, trace, events.value, inputs).run()
    }
}

private class ViewportRead(
    private val session: DiscoveryMapSession,
    private val state: DiscoveryMapState,
    private val scene: DiscoveryMapScene,
    private val index: DiscoverySpatialIndex,
    private val trace: DiscoveryLoadTrace,
    private val events: DiscoveryMapEvents,
    private val inputs: Any,
) {
    private val token = state.generation.next(index.key)
    private val previewDelay = if (state.viewport.cameraRevision != state.cameraRevision) 0L else PREVIEW_SETTLE_MILLIS
    private val current: Boolean get() = state.generation.accepts(token) && state.currentInputs === inputs

    suspend fun run() {
        val selectionToken = scene.viewportToken
        val span = if (selectionToken != null) trace.begin(DiscoveryLoadPhase.READY_VIEWPORT_SELECTION) else null
        var outcome = DiscoveryLoadOutcome.CANCELLED
        var count: Long? = null
        try {
            val read = read() ?: return
            state.viewport = read
            // Artwork can start early. A list or a selection must still wait for a stable camera.
            delay(VIEWPORT_SETTLE_MILLIS - previewDelay)
            if (!current) return
            events.onVisibleIdsChanged(read.ids)
            if (selectionToken != null && events.onViewportCalculated(selectionToken, read.ids)) {
                outcome = if (read.ids.isEmpty()) DiscoveryLoadOutcome.EMPTY else DiscoveryLoadOutcome.OBSERVED
                count = read.ids.size.toLong()
            }
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { outcome = DiscoveryLoadOutcome.FAILED; events.onUnavailable() }
        finally { trace.end(span, outcome, itemCount = count) }
    }

    /** `null` when the view changed underneath; the next settled view reads again. */
    private suspend fun read(): DiscoveryViewportDots? {
        val bounds = session.map.bounds()
        val zoom = session.map.camera().zoom
        val revision = state.cameraRevision
        val free = scene.padding.free(state.width, state.height)
        val content = scene.padding.content(state.width, state.height)
        val frame = session.map.screenDots
        if (frame != null && frame.snapshot !== session.dots.snapshot) return null
        val project = if (frame == null) session.flatProjector(scene.density) else null
        // Do not defer the first set of tappable dots while their titles are still arriving.
        delay(previewDelay)
        if (!current) return null
        // Metadata can change without the coordinate index changing. Rebuild for a new list only.
        val lookup = state.metadata?.takeIf { it.items === scene.points }
            ?: withContext(Dispatchers.Default) { DiscoveryPointLookup(scene.points) }.also { state.metadata = it }
        val dots = withContext(Dispatchers.Default) {
            val worker = coroutineContext
            val metadata = lookup.byId
            val visible = frame?.visible(content, metadata) ?: index.query(bounds) { worker.ensureActive() }.mapNotNull { place ->
                val point = metadata[place.id] ?: return@mapNotNull null
                val screen = requireNotNull(project)(place.coordinate)
                if (content.contains(screen)) DiscoveryVisibleDot(point.id, point.subjectId, screen) else null
            }
            worker.ensureActive()
            val previews = scene.scenePreviews && zoom >= DISCOVERY_AVATAR_MAX_ZOOM
            val pictures = if (previews) arrangeScenePictures(
                visible, metadata, free, scene.density, scene.focusedPointId, scene.selectedIds, scene.controlAreas,
            ) else emptyList()
            val load = if (previews) visible.asSequence().filter { metadata[it.id]?.detailsLoaded == false }
                .map { it.subjectId }.distinct().take(8).toSet() else emptySet()
            val exposed = streetPictures(pictures, scene.density, scene.focusedPointId, scene.selectedIds)
            val clusters = if (frame == null) groupDiscoveryDots(
                visible, scene.density, zoom, scene.focusedPointId, scene.selectedIds,
            ) else emptyList()
            worker.ensureActive()
            val avatars = if (clusters.any { it.ids.size > 1 } || visible.size > 24 || zoom >= DISCOVERY_AVATAR_MAX_ZOOM) emptyList()
                else chooseAvatars(zoom, visible, metadata, content).take(4)
            DiscoveryViewportDots(visible, avatars, inputs, pictures, load, revision, exposed, clusters)
        }
        return dots.takeIf { current && session.map.screenDots === frame }
    }

    private fun chooseAvatars(
        zoom: Float,
        visible: List<DiscoveryVisibleDot>,
        metadata: Map<String, DiscoveryMapPoint>,
        content: ScreenRect,
    ): List<DiscoveryAvatarPlacement> {
        val snapshot = session.dots.snapshot
        val bySubject = HashMap<Long, DiscoveryMapPoint>()
        visible.forEach { dot -> bySubject.getOrPut(dot.subjectId) { metadata.getValue(dot.id) } }
        val extents = HashMap<Long, ScreenRect>()
        val chosen = chooseDiscoveryWorkAvatars(DiscoveryAvatarRequest(
            zoom = zoom,
            visible = visible,
            representatives = snapshot.representatives,
            world = { id -> snapshot.indexOf(id)?.let(snapshot::worldAt) },
            preferred = (scene.selectedIds + listOfNotNull(scene.focusedPointId)).mapNotNullTo(HashSet()) { metadata[it]?.subjectId },
            previous = state.viewport.avatars.mapTo(HashSet()) { it.avatar.subjectId },
            extent = { subjectId -> extents.getOrPut(subjectId) {
                discoveryAvatarLayout(bySubject.getValue(subjectId).workTitle, scene.fontDensity, scene.darkTheme).bounds
            } },
            content = content,
            controls = scene.controlAreas,
        ))
        return chosen.map { avatar ->
            val point = bySubject.getValue(avatar.subjectId)
            DiscoveryAvatarPlacement(avatar, point.workTitle, point.colorArgb, point.subjectImageUrl,
                extents.getValue(avatar.subjectId).at(avatar.screen))
        }
    }
}

/** The work's name, or the place's when the work has none yet. */
internal val DiscoveryMapPoint.workTitle: String get() = subjectTitle?.takeIf { it.isNotBlank() } ?: title
