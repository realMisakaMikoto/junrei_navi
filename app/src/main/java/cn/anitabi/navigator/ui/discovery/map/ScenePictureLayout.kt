package cn.anitabi.navigator.ui.discovery.map

import kotlin.math.abs
import kotlin.math.roundToInt

/** A single screen-space marker. The dot itself always keeps its geographic coordinate. */
internal data class ScenePicture(val place: DiscoveryMapPoint, val anchor: ScreenPoint, val bounds: ScreenRect)

/** Back to front, so drawing and hit testing agree even when pictures overlap. */
internal fun arrangeScenePictures(
    visible: List<DiscoveryVisibleDot>,
    metadata: Map<String, DiscoveryMapPoint>,
    content: ScreenRect,
    density: Float,
    focused: String? = null,
    chosen: Set<String> = emptySet(),
    controls: List<ScreenRect> = emptyList(),
): List<ScenePicture> {
    val area = content.inset(5 * density)
    val width = 52 * density
    val height = 40 * density
    val gap = 8 * density
    if (area.right - area.left < width || area.bottom - area.top < height) return emptyList()

    // Attribution belongs to the native map. Compose supplies the actual pill / button rectangles.
    val blocked = controls.map { it.expand(5 * density) } +
        ScreenRect(area.left, area.bottom - 33 * density, area.left + 36 * density, area.bottom)
    fun box(x: Float, y: Float): ScreenRect {
        val left = x.coerceIn(area.left, area.right - width)
        val top = y.coerceIn(area.top, area.bottom - height)
        return ScreenRect(left, top, left + width, top + height)
    }
    fun safe(rect: ScreenRect) = blocked.none(rect::intersects)
    fun beside(point: ScreenPoint): ScreenRect? {
        val x = point.x - width / 2
        val above = point.y - height - gap
        val below = point.y + gap
        val base = box(x, above)
        if (above >= area.top && safe(base)) return base
        val under = box(x, below)
        if (below + height <= area.bottom && safe(under)) return under
        // If a control obscures the preferred location, use its nearest free edge. Include
        // intersections of those edges, for two stacked pills or a small landscape window.
        val xs = listOf(x, point.x - width - gap, point.x + gap) + blocked.flatMap { listOf(it.left - width, it.right) }
        val ys = listOf(above, below, point.y - height / 2) + blocked.flatMap { listOf(it.top - height, it.bottom) }
        var nearest: ScreenRect? = null
        var best = Float.POSITIVE_INFINITY
        for (left in xs) for (top in ys) {
            val candidate = box(left, top)
            if (!safe(candidate)) continue
            val cost = abs(candidate.center.x - point.x) + abs(candidate.center.y - point.y) +
                if (candidate.contains(point)) height else 0f
            if (cost < best) {
                nearest = candidate
                best = cost
            }
        }
        return nearest
    }

    val active = visible.filter { content.contains(it.screen) && !metadata[it.id]?.imageUrl.isNullOrBlank() }
        .sortedWith(compareBy({ it.id != focused }, { it.id !in chosen }, { -it.screen.y }, { it.id }))
    // Only near-identical centres need a small stagger. Keep the selected shot closest to its pin.
    val occupied = HashSet<Long>()
    fun claim(rect: ScreenRect): Boolean {
        val x = (rect.left / (10 * density)).roundToInt()
        val y = (rect.top / (8 * density)).roundToInt()
        return occupied.add((x.toLong() shl 32) or (y.toLong() and 0xffffffffL))
    }
    return active.mapNotNull { dot ->
        val preferred = beside(dot.screen) ?: return@mapNotNull null
        val bounds = if (claim(preferred)) preferred else {
            STAGGER.firstNotNullOfOrNull { (dx, dy) ->
                val offset = box(preferred.left + dx * density, preferred.top + dy * density)
                offset.takeIf { safe(it) && claim(it) }
            } ?: preferred
        }
        ScenePicture(metadata.getValue(dot.id), dot.screen, bounds)
    }.asReversed()
}

private val STAGGER = listOf(
    -11 to 0, 11 to 0, 0 to -9, -11 to -9, 11 to -9, -22 to 0, 22 to 0, -22 to -9, 22 to -9,
    0 to -18, -11 to -18, 11 to -18, -22 to -18, 22 to -18,
)

private fun ScreenRect.expand(by: Float) = ScreenRect(left - by, top - by, right + by, bottom + by)

/** Keep only complete thumbnails. Every overlapping alternative is still in the viewer. */
internal fun exposedPictures(pictures: List<ScenePicture>, density: Float): List<ScenePicture> {
    require(density > 0f)
    val visible = ArrayList<ScenePicture>()
    for (picture in pictures.asReversed()) {
        if (visible.none { it.bounds.intersects(picture.bounds) }) visible += picture
    }
    return visible
}

/** Leave the street readable. The full set stays available through the dots and the image viewer. */
internal fun streetPictures(
    pictures: List<ScenePicture>, density: Float, focused: String?, chosen: Set<String>,
): List<ScenePicture> {
    if (focused != null) return listOfNotNull(pictures.lastOrNull { it.place.id == focused })
    val selected = pictures.filter { it.place.id in chosen }
    return exposedPictures(selected.ifEmpty { pictures }, density).take(4)
}

/** Every partly covered frame, including exactly coincident pins, is reachable from the open image. */
internal fun ScenePicture.neighbors(pictures: List<ScenePicture>): List<DiscoveryMapPoint> = buildList {
    add(place)
    for (item in pictures.asReversed()) {
        if (item.place.id != place.id && bounds.intersects(item.bounds)) add(item.place)
    }
}
