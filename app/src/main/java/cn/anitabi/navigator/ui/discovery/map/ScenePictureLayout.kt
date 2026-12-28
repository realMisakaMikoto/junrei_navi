package cn.anitabi.navigator.ui.discovery.map

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class ScenePicture(val place: DiscoveryMapPoint, val anchor: ScreenPoint)
internal data class ScenePictureRow(
    val pictures: List<ScenePicture>,
    val bounds: ScreenRect,
    val width: Float,
    val gap: Float,
) {
    val height get() = bounds.bottom - bounds.top
    val span get() = bounds.right - bounds.left
}

/**
 * A layout in projected pixels only. The native layer retains every dot and its hit target.
 * A group at the same viewpoint shares a strip. Other shots try positions around their own
 * dot first. If every slot is busy a swipeable strip keeps the rest at this zoom level.
 */
internal fun arrangeScenePictures(
    visible: List<DiscoveryVisibleDot>,
    metadata: Map<String, DiscoveryMapPoint>,
    content: ScreenRect,
    density: Float,
    focused: String? = null,
    chosen: Set<String> = emptySet(),
): List<ScenePictureRow> {
    val inner = content.inset(7 * density)
    val available = inner.right - inner.left
    val height = 54 * density
    if (available < 68 * density || inner.bottom - inner.top < height + 10 * density) return emptyList()
    val gap = 4 * density
    val center = inner.center
    fun distance(a: ScreenPoint, b: ScreenPoint) = max(abs(a.x - b.x), abs(a.y - b.y))
    val anchors = visible.map { it.screen }.filter { content.contains(it) }
    val frames = visible.mapNotNull { dot ->
        val point = metadata[dot.id]?.takeIf { !it.imageUrl.isNullOrBlank() } ?: return@mapNotNull null
        if (content.contains(dot.screen)) ScenePicture(point, dot.screen) else null
    }.sortedWith(compareBy({ it.place.id != focused }, { it.place.id !in chosen }, { distance(it.anchor, center) }, { it.place.id }))
    if (frames.isEmpty()) return emptyList()
    val padding = 11 * density
    val safe = 15 * density
    val taken = mutableListOf(
        ScreenRect(inner.left, inner.top, inner.left + 52 * density, inner.top + 56 * density),
        ScreenRect(inner.right - 52 * density, inner.top, inner.right, inner.top + 112 * density),
        ScreenRect(inner.right - 52 * density, inner.bottom - 112 * density, inner.right, inner.bottom),
    )
    val rows = mutableListOf<ScenePictureRow>()
    val pending = frames.toMutableList()
    val overflow = mutableListOf<ScenePicture>()
    fun rect(x: Float, y: Float, width: Float): ScreenRect {
        val left = x.coerceIn(inner.left, max(inner.left, inner.right - width))
        val top = y.coerceIn(inner.top, max(inner.top, inner.bottom - height))
        return ScreenRect(left, top, left + width, top + height)
    }
    fun clear(bounds: ScreenRect): Boolean {
        val expanded = bounds.expand(gap)
        if (taken.any(expanded::intersects)) return false
        val safety = bounds.expand(padding)
        return anchors.none(safety::contains)
    }
    while (pending.isNotEmpty() && rows.size < 18) {
        val first = pending.removeAt(0)
        val near = pending.filter { distance(it.anchor, first.anchor) <= 29 * density }
        pending.removeAll(near.toSet())
        val batch = listOf(first) + near
        val cells = min(batch.size, (available / (72 * density)).toInt().coerceIn(1, 3))
        val cell = min((if (cells == 1) 96 else 82) * density, (available - (cells - 1) * gap) / cells)
        val width = cells * cell + gap * (cells - 1)
        val left = batch.minOf { it.anchor.x }
        val right = batch.maxOf { it.anchor.x }
        val top = batch.minOf { it.anchor.y }
        val bottom = batch.maxOf { it.anchor.y }
        val x = (left + right - width) / 2
        val y = (top + bottom - height) / 2
        val options = sequence {
            for (step in 0..1) {
                val margin = safe + (height + gap * 2) * step
                for (shift in listOf(0f, -.45f, .45f)) {
                    yield(rect(x + width * shift, top - margin - height, width))
                    yield(rect(x + width * shift, bottom + margin, width))
                }
                yield(rect(left - margin - width, y, width))
                yield(rect(right + margin, y, width))
            }
        }
        val bounds = options.firstOrNull { clear(it) }
        if (bounds != null) {
            taken += bounds
            rows += ScenePictureRow(batch.sortedBy { it.anchor.x }, bounds, cell, gap)
        } else overflow += batch
        if (rows.size + overflow.size > 64) break
    }
    overflow += pending
    if (overflow.isNotEmpty()) {
        // Never draw a second row over an existing hit target. Prefer the edge with fewer points.
        val width = min(available, 268 * density)
        val slots = listOf(inner.bottom - height, inner.top, center.y - height / 2).map { rect(center.x - width / 2, it, width) }
        val strip = slots.minBy { candidate ->
            anchors.count(candidate.expand(padding)::contains) * 5 + rows.count { it.bounds.intersects(candidate.expand(gap)) }
        }
        val displaced = rows.filter { it.bounds.intersects(strip.expand(gap)) }
        rows.removeAll(displaced.toSet())
        val remaining = displaced.flatMap { it.pictures } + overflow
        val cell = min(86 * density, width)
        rows += ScenePictureRow(remaining, strip.copy(right = strip.left + min(width, (cell + gap) * remaining.size - gap)), cell, gap)
    }
    return rows
}

private fun ScreenRect.expand(by: Float) = ScreenRect(left - by, top - by, right + by, bottom + by)
