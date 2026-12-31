package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryDotFrame
import cn.anitabi.navigator.ui.discovery.map.DiscoveryDotSnapshot
import cn.anitabi.navigator.ui.discovery.map.DiscoveryGeoBounds
import cn.anitabi.navigator.ui.discovery.map.DiscoverySpatialIndex
import cn.anitabi.navigator.ui.discovery.map.DiscoveryTapCandidate
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.round

/** Run the WGS-84 range query, ranking and frame assembly off the UI thread. The simulator is
 * integer-pixel 2D. A real renderer supplies its own projection on Main in cancellable batches.
 */
internal suspend fun streetDots(
    camera: BusinessCamera,
    index: DiscoverySpatialIndex,
    dots: DiscoveryDotSnapshot,
    native: (suspend (List<GeoPoint>) -> List<ScreenPoint?>)? = null,
): DiscoveryDotFrame = withContext(Dispatchers.Default) {
    val margin = 48f * camera.layout.density
    val bounds = requireNotNull(camera.footprint(margin))
    val worker = coroutineContext
    val rows = index.query(DiscoveryGeoBounds(bounds.south, bounds.west, bounds.north, bounds.east)) {
        worker.ensureActive()
    }
    val projected = ArrayList<DiscoveryTapCandidate>(rows.size)
    for (batch in rows.chunked(256)) {
        worker.ensureActive()
        val screens = native?.invoke(batch.map { it.coordinate })
        if (screens != null) require(screens.size == batch.size)
        for ((i, place) in batch.withIndex()) {
            val at = if (screens != null) requireNotNull(screens[i]) else camera.project(place.coordinate).let {
                ScreenPoint(round(it.x), round(it.y))
            }
            require(at.x.isFinite() && at.y.isFinite())
            if (at.x !in -margin..camera.layout.width + margin || at.y !in -margin..camera.layout.height + margin) continue
            val row = requireNotNull(dots.indexOf(place.id))
            projected += DiscoveryTapCandidate(place.id, at, dots.rankAt(row), place.coordinate)
        }
    }
    projected.sortBy { it.rank }
    worker.ensureActive()
    DiscoveryDotFrame(dots, projected)
}
