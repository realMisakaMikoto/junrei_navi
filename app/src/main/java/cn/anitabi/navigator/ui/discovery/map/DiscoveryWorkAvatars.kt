package cn.anitabi.navigator.ui.discovery.map

/** A dot whose screen position lies inside the visible content area. */
internal data class DiscoveryVisibleDot(val id: String, val subjectId: Long, val screen: ScreenPoint)

/** One work's cover on the map, standing on one of its own points. */
internal data class DiscoveryWorkAvatar(val subjectId: Long, val anchorId: String, val screen: ScreenPoint) {
    val markerId: String get() = workMarkerId(subjectId)
}

private const val WORK_MARKER_PREFIX = "work:"
private const val POINT_MARKER_PREFIX = "point:"

internal fun workMarkerId(subjectId: Long) = "$WORK_MARKER_PREFIX$subjectId"
internal fun pointMarkerId(pointId: String) = "$POINT_MARKER_PREFIX$pointId"

/** What a tapped native marker opens. */
internal sealed interface DiscoveryMarkerTarget {
    data class Work(val subjectId: Long) : DiscoveryMarkerTarget
    data class Place(val pointId: String) : DiscoveryMarkerTarget
}

internal fun discoveryMarkerTarget(markerId: String): DiscoveryMarkerTarget? = when {
    markerId.startsWith(WORK_MARKER_PREFIX) ->
        markerId.removePrefix(WORK_MARKER_PREFIX).toLongOrNull()?.let { DiscoveryMarkerTarget.Work(it) }
    markerId.startsWith(POINT_MARKER_PREFIX) ->
        markerId.removePrefix(POINT_MARKER_PREFIX).takeIf { it.isNotEmpty() }?.let { DiscoveryMarkerTarget.Place(it) }
    else -> null
}

/** Picked places can be many; only this many get a highlight marker, the open one and visible ones first. */
internal const val DISCOVERY_HIGHLIGHT_LIMIT = 64

internal fun discoveryHighlightIds(focusedId: String?, selectedIds: Set<String>, visibleIds: Set<String>): List<String> =
    (selectedIds + listOfNotNull(focusedId)).sortedWith(compareBy<String>(
        { it != focusedId },
        { it !in visibleIds },
        { it },
    )).take(DISCOVERY_HIGHLIGHT_LIMIT)

/**
 * Up to [limit] visible dots with no neighbour within [minGapPx] and clear of [blocked] areas:
 * the dots a pixel probe can sample without another dot or a cover in the way.
 */
internal fun isolatedDiscoveryDots(
    visible: List<DiscoveryVisibleDot>,
    minGapPx: Float,
    blocked: List<ScreenRect>,
    limit: Int,
): List<DiscoveryVisibleDot> {
    if (minGapPx <= 0f) return emptyList()
    val cells = HashMap<Long, MutableList<DiscoveryVisibleDot>>()
    fun cell(x: Int, y: Int) = (x.toLong() shl 32) xor (y.toLong() and 0xffffffffL)
    fun cellOf(dot: DiscoveryVisibleDot) = Pair((dot.screen.x / minGapPx).toInt(), (dot.screen.y / minGapPx).toInt())
    visible.forEach { dot -> cellOf(dot).let { (x, y) -> cells.getOrPut(cell(x, y)) { ArrayList() } += dot } }
    fun crowded(dot: DiscoveryVisibleDot): Boolean {
        val (x, y) = cellOf(dot)
        for (dx in -1..1) for (dy in -1..1) {
            val near = cells[cell(x + dx, y + dy)] ?: continue
            if (near.any { it !== dot && kotlin.math.hypot(it.screen.x - dot.screen.x, it.screen.y - dot.screen.y) < minGapPx }) return true
        }
        return false
    }
    return visible.asSequence()
        .filter { dot -> blocked.none { it.contains(dot.screen) } && !crowded(dot) }
        .sortedBy { it.id }
        .take(limit)
        .toList()
}

/** Covers appear between a region and a street: a country shows only dots, a street its places. */
internal const val DISCOVERY_AVATAR_MIN_ZOOM = 7f
internal const val DISCOVERY_AVATAR_MAX_ZOOM = 14f
internal const val DISCOVERY_AVATAR_LIMIT = 24

internal data class DiscoveryAvatarRequest(
    val zoom: Float,
    val visible: List<DiscoveryVisibleDot>,
    /** Each work's representative point, from the dot snapshot. */
    val representatives: Map<Long, String>,
    /** World position of any point, for picking a stand-in when the representative is off screen. */
    val world: (String) -> WorldPoint?,
    /** Works of the open or selected places: always first. */
    val preferred: Set<Long>,
    /** Works shown last time keep their place, so a small pan does not shuffle covers. */
    val previous: Set<Long>,
    /** Artwork extent around its anchor, for collision checks. */
    val extent: (Long) -> ScreenRect,
    val content: ScreenRect,
    val controls: List<ScreenRect> = emptyList(),
)

internal fun ScreenRect.at(anchor: ScreenPoint) =
    ScreenRect(anchor.x + left, anchor.y + top, anchor.x + right, anchor.y + bottom)

internal fun chooseDiscoveryWorkAvatars(request: DiscoveryAvatarRequest): List<DiscoveryWorkAvatar> {
    if (request.zoom < DISCOVERY_AVATAR_MIN_ZOOM || request.zoom >= DISCOVERY_AVATAR_MAX_ZOOM) return emptyList()
    val bySubject = request.visible.groupBy { it.subjectId }
    val ordered = bySubject.entries.sortedWith(compareBy<Map.Entry<Long, List<DiscoveryVisibleDot>>>(
        { it.key !in request.preferred },
        { it.key !in request.previous },
        { -it.value.size },
        { it.key },
    ))
    val placed = ArrayList<ScreenRect>()
    val chosen = ArrayList<DiscoveryWorkAvatar>()
    for ((subjectId, members) in ordered) {
        if (chosen.size == DISCOVERY_AVATAR_LIMIT) break
        val anchor = anchorFor(subjectId, members, request)
        val box = request.extent(subjectId).at(anchor.screen)
        if (!request.content.containsRect(box) || request.controls.any(box::intersects) || placed.any(box::intersects)) continue
        placed += box
        chosen += DiscoveryWorkAvatar(subjectId, anchor.id, anchor.screen)
    }
    return chosen
}

/** The representative when visible; else the visible member nearest to it, so panning rarely moves it. */
private fun anchorFor(subjectId: Long, members: List<DiscoveryVisibleDot>, request: DiscoveryAvatarRequest): DiscoveryVisibleDot {
    val representative = request.representatives[subjectId]
    members.firstOrNull { it.id == representative }?.let { return it }
    val target = representative?.let(request.world) ?: return members.minBy { it.id }
    return members.minWith(compareBy<DiscoveryVisibleDot>({ member ->
        request.world(member.id)?.let { (it.x - target.x) * (it.x - target.x) + (it.y - target.y) * (it.y - target.y) }
            ?: Double.MAX_VALUE
    }, { it.id }))
}

private fun ScreenRect.containsRect(other: ScreenRect): Boolean =
    other.left >= left && other.right <= right && other.top >= top && other.bottom <= bottom
