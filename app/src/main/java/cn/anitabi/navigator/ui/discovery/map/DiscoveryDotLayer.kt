package cn.anitabi.navigator.ui.discovery.map

/** A dot tile overlay the SDK owns; removing it is the only thing the map does with it. */
internal fun interface DiscoveryDotOverlay {
    fun remove()
}

/** When tiles were last requested, written by SDK tile threads and read on Main. */
internal class DiscoveryTileActivity {
    @Volatile var firstTileAt: Long? = null
        private set
    @Volatile var lastTileAt: Long? = null
        private set

    fun record(now: Long) {
        if (firstTileAt == null) firstTileAt = now
        lastTileAt = now
    }
}

/**
 * An old dot layer stays until its replacement has drawn, so a data or theme change never shows
 * an empty map. The replacement counts as drawn once its tile requests have gone quiet.
 */
internal object DotLayerSwapPolicy {
    const val QUIET_MILLIS = 250L
    const val MAX_OVERLAP_MILLIS = 1_500L

    fun canRetireOld(addedAt: Long, firstTileAt: Long?, lastTileAt: Long?, now: Long): Boolean = when {
        now - addedAt >= MAX_OVERLAP_MILLIS -> true
        firstTileAt == null || lastTileAt == null -> false
        else -> now - lastTileAt >= QUIET_MILLIS
    }
}

/** What a dot layer was drawn for; any change needs new tiles. */
internal data class DiscoveryDotLayerKey(val signature: Long, val dark: Boolean, val density: Float, val tileScreenPx: Int)

/**
 * Owns the dot overlays of one map on Main. The tile cache is never cleared in place: a change adds
 * a new layer above and removes the old one once the new one has drawn.
 */
internal class DiscoveryDotLayer(private val map: DiscoveryMapAdapter, private val clock: () -> Long) {
    private class Shown(val overlay: DiscoveryDotOverlay, val activity: DiscoveryTileActivity, val addedAt: Long, val key: DiscoveryDotLayerKey)

    private var newest: Shown? = null
    private val retiring = ArrayList<Shown>()
    private var layers = 0

    /** The dots of the newest layer: what a tap is tested against. */
    var snapshot: DiscoveryDotSnapshot = DiscoveryDotSnapshot.EMPTY
        private set
    val key: DiscoveryDotLayerKey? get() = newest?.key

    fun show(source: DiscoveryDotSource, key: DiscoveryDotLayerKey) {
        val activity = DiscoveryTileActivity()
        val overlay = map.addDotOverlay(source, zIndex = (++layers).toFloat()) { activity.record(clock()) }
        newest?.let(retiring::add)
        newest = Shown(overlay, activity, clock(), key)
        snapshot = source.snapshot
    }

    /** Removes replaced layers once the newest has drawn; true while any still wait. */
    fun sweep(): Boolean {
        val current = newest ?: return false
        if (retiring.isEmpty()) return false
        val activity = current.activity
        if (!DotLayerSwapPolicy.canRetireOld(current.addedAt, activity.firstTileAt, activity.lastTileAt, clock())) return true
        retiring.forEach { it.overlay.remove() }
        retiring.clear()
        return false
    }

    fun clear() {
        retiring.forEach { it.overlay.remove() }
        retiring.clear()
        newest?.overlay?.remove()
        newest = null
        snapshot = DiscoveryDotSnapshot.EMPTY
    }
}
