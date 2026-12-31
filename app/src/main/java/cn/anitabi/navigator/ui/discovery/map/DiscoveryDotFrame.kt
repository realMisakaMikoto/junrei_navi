package cn.anitabi.navigator.ui.discovery.map

/** Immutable screen positions returned by an engine which draws points in a batch. The same result
 * is used for painting, covers, picture collisions, selection and hit testing, including coincident IDs.
 * Null from the adapter means the engine uses its own vector layer. An empty frame has no hits.
 */
internal class DiscoveryDotFrame(
    val snapshot: DiscoveryDotSnapshot,
    val points: List<DiscoveryTapCandidate>,
) {
    val byId = points.associateBy { it.id }

    fun visible(content: ScreenRect, metadata: Map<String, DiscoveryMapPoint>): List<DiscoveryVisibleDot> =
        points.mapNotNull { dot ->
            val place = metadata[dot.id] ?: return@mapNotNull null
            if (content.contains(dot.screen)) DiscoveryVisibleDot(place.id, place.subjectId, dot.screen) else null
        }

    companion object {
        val EMPTY = DiscoveryDotFrame(DiscoveryDotSnapshot.EMPTY, emptyList())
    }
}
