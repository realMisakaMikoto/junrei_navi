package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Only at building scale do individual dots leave enough room for a street. */
internal const val INDIVIDUAL_DOT_ZOOM = 18f

/** One screen marker with all its original IDs. The anchor is a real point, never a synthetic stop. */
internal class DiscoveryCluster(val anchor: DiscoveryVisibleDot, val street: Boolean) {
    val ids = arrayListOf(anchor.id)
    val listLimit = if (street) 160 else 32
    fun distance(point: ScreenPoint) = hypot(anchor.screen.x - point.x, anchor.screen.y - point.y)
}

/** Built with the viewport on a worker. Only the surrounding nine cells can contain a nearer marker. */
internal fun groupDiscoveryDots(
    visible: List<DiscoveryVisibleDot>, density: Float, zoom: Float, focused: String?, selected: Set<String>,
): List<DiscoveryCluster> {
    if (zoom >= INDIVIDUAL_DOT_ZOOM || visible.isEmpty()) return emptyList()
    val street = zoom >= DISCOVERY_AVATAR_MAX_ZOOM
    val gap = when {
        street -> 36f
        zoom < 9f -> 58f
        else -> 44f
    } * density
    val cells = HashMap<Long, MutableList<DiscoveryCluster>>()
    val groups = ArrayList<DiscoveryCluster>()
    fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
    fun add(dot: DiscoveryVisibleDot) {
        val x = (dot.screen.x / gap).toInt()
        val y = (dot.screen.y / gap).toInt()
        var neighbor: DiscoveryCluster? = null
        var nearest = gap
        for (column in x - 1..x + 1) for (row in y - 1..y + 1) {
            val candidates = cells[key(column, row)] ?: continue
            for (candidate in candidates) {
                val distance = candidate.distance(dot.screen)
                if (distance < nearest) {
                    nearest = distance
                    neighbor = candidate
                }
            }
        }
        if (neighbor != null) neighbor.ids.add(dot.id) else {
            val group = DiscoveryCluster(dot, street)
            cells.getOrPut(key(x, y)) { ArrayList() }.add(group)
            groups.add(group)
        }
    }
    if (focused != null) visible.firstOrNull { it.id == focused }?.let { add(it) }
    if (selected.isNotEmpty()) visible.forEach { if (it.id != focused && it.id in selected) add(it) }
    // Pick a real point in the densest part first. An outlying island must not pull the whole
    // metropolitan group (and the camera on tapping it) away from the city.
    val bins = HashMap<Long, MutableList<DiscoveryVisibleDot>>()
    val step = gap / 4
    for (dot in visible) {
        if (dot.id == focused || dot.id in selected) continue
        val bin = key((dot.screen.x / step).toInt(), (dot.screen.y / step).toInt())
        bins.getOrPut(bin) { ArrayList() }.add(dot)
    }
    for (bin in bins.values.sortedByDescending { it.size }) for (dot in bin) add(dot)
    return groups
}

private data class ClusterLook(
    val count: Int, val selected: Boolean, val focused: Boolean, val dark: Boolean,
    val density: Float, val color: Int, val street: Boolean,
)

/** Keep counts legible at an edge. Hide a covered marker instead of moving it to a different street. */
internal fun badgeCenter(
    anchor: ScreenPoint, radius: Float, free: ScreenRect, obstacles: List<ScreenRect>,
): ScreenPoint? {
    if (free.right - free.left < 2 * radius || free.bottom - free.top < 2 * radius || !free.contains(anchor)) return null
    var x = anchor.x.coerceIn(free.left + radius, free.right - radius)
    var y = anchor.y.coerceIn(free.top + radius, free.bottom - radius)
    for (box in obstacles) {
        if (x + radius <= box.left || x - radius >= box.right || y + radius <= box.top || y - radius >= box.bottom) continue
        if (box.contains(anchor)) return null
        val horizontal = if (x < box.center.x) box.left - radius else box.right + radius
        val vertical = if (y < box.center.y) box.top - radius else box.bottom + radius
        if (kotlin.math.abs(horizontal - x) < kotlin.math.abs(vertical - y)) x = horizontal else y = vertical
    }
    val bounds = ScreenRect(x - radius, y - radius, x + radius, y + radius)
    if (bounds.left < free.left || bounds.top < free.top || bounds.right > free.right || bounds.bottom > free.bottom ||
        obstacles.any(bounds::intersects) || hypot(x - anchor.x, y - anchor.y) > radius * 1.5f) return null
    return ScreenPoint(x, y)
}

private data class Badge(val group: DiscoveryCluster, val position: ScreenPoint, val title: String, val look: ClusterLook)

internal class DiscoveryGroupTargets(val cameraRevision: Int, val at: (ScreenPoint) -> DiscoveryCluster?)

/** Touch still belongs to the map, so a drag or pinch can begin on a count. */
@Composable
internal fun DiscoveryGroups(state: DiscoveryMapState, scene: DiscoveryMapScene, open: (DiscoveryCluster) -> Unit) {
    val view = state.viewport
    if (view.clusters.isEmpty() || state.cameraMoving || view.cameraRevision != state.cameraRevision) return
    val controls = scene.controlAreas + state.credits.onMap()
    val free = scene.padding.free(state.width, state.height)
    val byId = state.metadata?.byId ?: return
    val badges = remember(view, controls, free, scene.density, scene.focusedPointId, scene.selectedIds, scene.darkTheme) {
        val blocked = controls + view.avatars.map { it.bounds } + view.exposed.map { it.bounds }
        view.clusters.mapNotNull { group ->
            val point = byId[group.anchor.id] ?: return@mapNotNull null
            val focused = point.id == scene.focusedPointId
            val selected = point.id in scene.selectedIds || focused && group.ids.any { it in scene.selectedIds }
            val look = ClusterLook(group.ids.size, selected, focused, scene.darkTheme, scene.density, point.colorArgb, group.street)
            val covered = view.avatars.any { it.avatar.anchorId == point.id }
            val obstacles = if (covered && (selected || focused)) controls else blocked
            val center = badgeCenter(group.anchor.screen, (look.diameter / 2 + 1) * scene.density, free, obstacles)
            center?.let { Badge(group, it, point.title, look) }
        }
    }
    DisposableEffect(state, badges, view.cameraRevision) {
        val reach = DISCOVERY_TAP_RADIUS_DP * scene.density
        state.groupTargets = DiscoveryGroupTargets(view.cameraRevision) { tap ->
            fun Badge.distance() = hypot(position.x - tap.x, position.y - tap.y)
            badges.minByOrNull { it.distance() }?.takeIf { it.distance() <= reach }?.group
        }
        onDispose { state.groupTargets = null }
    }
    for ((group, position, title, look) in badges) {
        val count = group.ids.size
        val image = remember(look) { look.bitmap().bitmap.asImageBitmap() }
        val size = (image.width / scene.density).dp
        val action = when {
            count > group.listLimit -> "放大这一区域"
            count > 1 -> "查看候选镜头"
            else -> "查看镜头"
        }
        Image(image, if (count > 1) "$count 个镜头" else title,
            Modifier.offset {
                IntOffset((position.x - image.width / 2f).roundToInt(), (position.y - image.height / 2f).roundToInt())
            }.size(size).semantics {
                if (look.selected) stateDescription = if (count == 1) "已选" else "含已选镜头"
                onClick(action) { open(group); true }
            })
    }
}

private val ClusterLook.diameter: Float
    get() = when {
        count == 1 && selected -> 30f
        count == 1 && focused -> 24f
        count == 1 -> if (street) 8f else 11f
        street && count < 100 -> 21f
        street -> 26f
        count < 10 -> 26f
        count < 100 -> 30f
        else -> 36f
    }

private fun ClusterLook.bitmap(): DiscoveryMarkerBitmap {
    if (count == 1 && (selected || focused)) return discoveryHighlightArtwork(color, selected, density, dark)
    val pixels = (diameter * density).roundToInt().coerceAtLeast(1)
    val bitmap = createBitmap(pixels, pixels)
    val canvas = Canvas(bitmap)
    val center = pixels / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = discoveryDotStrokeColor(dark)
    canvas.drawCircle(center, center, center, paint)
    paint.color = when {
        count == 1 -> color
        selected -> 0xffb35416.toInt()
        dark -> 0xff99d2d7.toInt()
        street -> 0xff496774.toInt()
        else -> 0xff255467.toInt()
    }
    canvas.drawCircle(center, center, center - 1.5f * density, paint)
    if (count > 1) {
        val text = if (count < 10_000) count.toString() else "${count / 1000}k+"
        paint.color = if (dark && !selected) 0xff142831.toInt() else android.graphics.Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = (if (street) 10.5f else 12f) * density
        paint.textSize *= minOf(1f, (pixels - 8f * density) / paint.measureText(text))
        canvas.drawText(text, center, center - (paint.ascent() + paint.descent()) / 2, paint)
    }
    return DiscoveryMarkerBitmap(bitmap)
}
