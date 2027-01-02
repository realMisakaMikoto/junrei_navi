package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
import cn.anitabi.navigator.ui.discovery.FetchedPicture
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.ViewerActions
import kotlin.math.roundToInt

private val DiscoveryMapPoint.caption get() = listOfNotNull(subjectTitle, title).distinct().joinToString(" · ")

@Composable
internal fun BoxScope.ScenePictures(
    state: DiscoveryMapState,
    controls: List<ScreenRect>,
    onNeedDetails: (Long) -> Unit,
    onPoint: (String) -> Unit,
) {
    val view = state.viewport
    val settled = !state.cameraMoving && view.cameraRevision == state.cameraRevision
    val ready = remember { mutableSetOf<String>() }
    var opened by remember { mutableStateOf<List<DiscoveryMapPoint>>(emptyList()) }
    if (opened.isNotEmpty()) {
        var index by remember(opened) { mutableIntStateOf(0) }
        val current = opened[index]
        val book = LocalBook.current
        val scene = remember(current, book) {
            val data = book?.discovery?.state?.value
            val work = data?.data?.snapshot?.subjects?.find { it.id == current.subjectId }
            data?.pointsById?.get(current.id)?.asScene(work)
                ?: book?.app?.offlineLibrary?.checks?.value?.firstNotNullOfOrNull { check ->
                    check.bundle.scenes.find { it.id == current.id }
                } ?: Scene(
                    PilgrimagePoint(current.id, current.title, current.coordinate, current.imageUrl),
                    work?.anime ?: current.subjectTitle?.let { Anime(current.subjectId, it) },
                    detailsLoaded = current.detailsLoaded, personal = current.subjectId < 0,
                )
        }
        val close = { opened = emptyList<DiscoveryMapPoint>() }
        val details = { close(); onPoint(current.id) }
        DiscoveryImageViewer(
            current.imageUrl.orEmpty(), current.caption, index = index, count = opened.size,
            onSelect = { index = it }, actions = { ViewerActions(scene, details) },
            onClose = { if (index == 0) close() else details() },
        )
    }
    // If the image in front fails, let its neighbours show through.
    var failed by remember(view) { mutableStateOf(emptySet<String>()) }
    val density = LocalDensity.current.density
    val frontFirst = remember(view, controls, failed, density) {
        val exposed = if (failed.isEmpty()) view.exposed else
            streetPictures(view.pictures.filterNot { it.place.imageUrl in failed }, density, null,
                view.exposed.mapTo(hashSetOf()) { it.place.id })
        exposed.filterNot { picture -> controls.any(picture.bounds::intersects) }
    }
    // Physical taps come from MapLibre after gesture recognition. A swipe or pinch starting on
    // a picture still belongs to the map, even when thumbnails fill most of the screen.
    val hit by rememberUpdatedState<(ScreenPoint, Boolean) -> Boolean> { point, long ->
        val picture = if (state.cameraMoving || view.cameraRevision != state.cameraRevision) null
            else frontFirst.firstOrNull { it.place.id in ready && it.bounds.contains(point) }
        if (picture == null) false else {
            if (long) onPoint(picture.place.id) else opened = picture.neighbors(view.pictures)
            true
        }
    }
    DisposableEffect(state) {
        state.pictureTap = { point, long -> hit(point, long) }
        onDispose { state.pictureTap = null }
    }
    LaunchedEffect(settled, view.unfinished) {
        if (settled) view.unfinished.forEach(onNeedDetails)
    }
    // Keep the previous requests alive across a drag, but never draw or expose stale coordinates.
    frontFirst.forEachIndexed { index, picture ->
        val point = picture.place
        key(point.id, point.imageUrl) {
            val request = remember { AnitabiImageReference.request(point.imageUrl, AnitabiImageVariant.THUMBNAIL) }
            if (request != null) {
                DisposableEffect(Unit) { onDispose { ready.remove(point.id) } }
                SceneMarker(
                    picture, request, settled, frontFirst.size - index,
                    overlapping = remember(picture, view.pictures) {
                        view.pictures.count { picture.bounds.intersects(it.bounds) }
                    },
                    onVisible = { visible ->
                        if (visible) ready.add(point.id) else {
                            ready.remove(point.id)
                            failed = failed + point.imageUrl.orEmpty()
                        }
                    },
                    zoom = { opened = picture.neighbors(view.pictures) },
                    details = { onPoint(point.id) },
                )
            }
        }
    }
}

@Composable
private fun SceneMarker(
    picture: ScenePicture,
    request: String,
    settled: Boolean,
    order: Int,
    overlapping: Int,
    onVisible: (Boolean) -> Unit,
    zoom: () -> Unit,
    details: () -> Unit,
) {
    val frame = picture.bounds
    val point = picture.place
    var available by remember { mutableStateOf(false) }
    val shown = settled && available
    val density = LocalDensity.current
    val shape = RoundedCornerShape(3.dp)
    val tint = Color(point.colorArgb)
    val target = Offset(picture.anchor.x - frame.left, picture.anchor.y - frame.top)
    val actions = if (!shown) Modifier else Modifier.semantics {
        role = Role.Button
        contentDescription = if (overlapping > 1) "${point.caption}，可翻看 $overlapping 张参考图" else point.caption
        onClick("放大截图") { zoom(); true }
        onLongClick("查看地点") { details(); true }
    }
    Box(
        Modifier.zIndex(order.toFloat())
            .offset { IntOffset(frame.left.roundToInt(), frame.top.roundToInt()) }
            .size(with(density) { (frame.right - frame.left).toDp() }, with(density) { (frame.bottom - frame.top).toDp() })
            .graphicsLayer { alpha = if (shown) 1f else 0f }
            .then(actions)
            .testTag("map_scene_${point.id}")
            .drawBehind {
                // A short pointer stays at the edge. Never route a line through another photograph.
                val base = 5.dp.toPx()
                val x = target.x.coerceIn(base, size.width - base)
                val down = target.y > size.height
                if ((down || target.y < 0) && target.x in 0f..size.width) {
                    val y = if (down) size.height else 0f
                    drawPath(Path().apply {
                        moveTo(x - base, y)
                        lineTo(x + base, y)
                        lineTo(x, y + if (down) base else -base)
                        close()
                    }, tint)
                }
            }
            .shadow(1.dp, shape).background(LocalAppColors.current.surface, shape)
            .clip(shape).border(1.25.dp, tint, shape),
    ) {
        FetchedPicture(request, null, ContentScale.Crop, Modifier.fillMaxSize(),
            onArrived = { available = true; onVisible(true) },
            onFailed = { available = false; onVisible(false) },
        )
        if (overlapping > 1) Text(
            if (overlapping > 99) "99+" else overlapping.toString(), color = Color.White,
            fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.BottomEnd).padding(1.dp).clearAndSetSemantics {}
                .background(Color.Black.copy(alpha = .8f), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
        )
    }
}
