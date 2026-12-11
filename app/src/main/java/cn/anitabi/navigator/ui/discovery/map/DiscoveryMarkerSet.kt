package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint

data class DiscoveryMarkerDelta(val added: Set<String>, val removed: Set<String>, val retained: Set<String>)

fun discoveryMarkerDelta(previousIds: Set<String>, nextIds: Set<String>): DiscoveryMarkerDelta =
    DiscoveryMarkerDelta(nextIds - previousIds, previousIds - nextIds, previousIds intersect nextIds)

/** One native marker as it should be; [look] holds everything its artwork depends on. */
internal class DiscoveryMarkerSpec(
    val id: String,
    val coordinate: GeoPoint,
    val title: String,
    val onTop: Boolean,
    val look: Any,
    val artwork: () -> DiscoveryMarkerBitmap,
)

/**
 * The bounded native markers of one map: work covers and highlighted places. Markers are added
 * or updated before stale ones are removed, so a cover never blinks out while it moves.
 */
internal class DiscoveryMarkerSet(private val map: DiscoveryMapAdapter) {
    private val applied = HashMap<String, Pair<GeoPoint, Any>>()

    val ids: Set<String> get() = applied.keys

    /** Returns the artwork when the marker changed, `null` when it was already as specified. */
    fun upsert(spec: DiscoveryMarkerSpec): DiscoveryMarkerBitmap? {
        val wanted = spec.coordinate to spec.look
        if (applied[spec.id] == wanted) return null
        val artwork = spec.artwork()
        map.upsert(spec.id, spec.coordinate, spec.title, artwork, spec.onTop)
        applied[spec.id] = wanted
        return artwork
    }

    /** Removes every marker not in [ids]; returns the removed ids. */
    fun retain(ids: Set<String>): Set<String> {
        val removed = discoveryMarkerDelta(applied.keys, ids).removed
        removed.forEach { id ->
            map.remove(id)
            applied.remove(id)
        }
        return removed
    }
}
