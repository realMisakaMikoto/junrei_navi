package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.ui.discovery.FetchedPicture
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
import kotlin.math.roundToInt

@Composable
internal fun BoxScope.ScenePictures(state: DiscoveryMapState, onNeedDetails: (Long) -> Unit, onPoint: (String) -> Unit) {
    var enlarged by remember { mutableStateOf<DiscoveryMapPoint?>(null) }
    enlarged?.let { chosen ->
        chosen.imageUrl?.let { url -> DiscoveryImageViewer(url, chosen.caption) { enlarged = null } }
    }
    val view = state.viewport
    if (state.cameraMoving || view.cameraRevision != state.cameraRevision) return
    LaunchedEffect(view.unfinished) { view.unfinished.forEach(onNeedDetails) }
    for (row in view.pictures) key(row.pictures.first().place.id) {
        PictureStrip(row, { enlarged = it }, onPoint)
    }
}

private val DiscoveryMapPoint.caption get() = listOfNotNull(subjectTitle, title).distinct().joinToString(" · ")

@Composable
private fun BoxScope.PictureStrip(row: ScenePictureRow, onZoom: (DiscoveryMapPoint) -> Unit, onPoint: (String) -> Unit) {
    val scroll = rememberLazyListState()
    val loaded = remember { mutableStateMapOf<String, Boolean>() }
    val colors = LocalAppColors.current
    val bounds = row.bounds
    Canvas(Modifier.matchParentSize()) {
        for (item in scroll.layoutInfo.visibleItemsInfo) {
            val picture = row.pictures.getOrNull(item.index) ?: continue
            if (loaded[picture.place.id] != true) continue
            val x = bounds.left + item.offset + item.size / 2f
            if (x < bounds.left || x > bounds.right) continue
            val anchor = Offset(picture.anchor.x, picture.anchor.y)
            val end = Offset(x, bounds.center.y)
            val vector = end - anchor
            if (vector.getDistance() < 9.dp.toPx()) continue
            val start = anchor + vector / vector.getDistance() * 7.dp.toPx()
            drawLine(colors.surface, start, end, 2.75.dp.toPx())
            drawLine(Color(picture.place.colorArgb), start, end, 1.35.dp.toPx())
        }
    }
    val density = LocalDensity.current
    val height = with(density) { row.height.toDp() }
    val width = with(density) { row.width.toDp() }
    val shape = RoundedCornerShape(9.dp)
    LazyRow(
        modifier = Modifier.offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
            .size(with(density) { row.span.toDp() }, height).testTag("map_scene_strip"),
        state = scroll,
        horizontalArrangement = Arrangement.spacedBy(with(density) { row.gap.toDp() }),
    ) {
        items(row.pictures, key = { it.place.id }) { picture ->
            val point = picture.place
            val request = remember(point.imageUrl) { AnitabiImageReference.request(point.imageUrl, AnitabiImageVariant.THUMBNAIL) }
            val available = loaded[point.id] == true
            val open = if (!available) Modifier else Modifier.combinedClickable(
                onClickLabel = "放大截图", onLongClickLabel = "查看地点",
                onClick = { onZoom(point) }, onLongClick = { onPoint(point.id) },
            )
            Box(
                Modifier.size(width, height).graphicsLayer { alpha = if (available) 1f else 0f }
                    .shadow(3.dp, shape).background(colors.surface, shape)
                    .border(1.5.dp, Color(point.colorArgb), shape).clip(shape)
                    .then(open)
                    .testTag("map_scene_${point.id}").padding(3.dp),
            ) {
                if (request != null) key(request) {
                    FetchedPicture(request, point.caption.takeIf { available }, ContentScale.Crop,
                        Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)),
                        onArrived = { loaded[point.id] = true },
                        onFailed = { loaded.remove(point.id) },
                    )
                }
            }
        }
    }
}
