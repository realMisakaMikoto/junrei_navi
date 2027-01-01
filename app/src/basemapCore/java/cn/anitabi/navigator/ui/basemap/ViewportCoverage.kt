package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.prep.PreparedGeometry
import org.locationtech.jts.geom.prep.PreparedGeometryFactory
import org.locationtech.jts.index.strtree.STRtree
import org.locationtech.jts.operation.union.UnaryUnionOp
import kotlin.math.pow

internal data class RequestBounds(val west: Double, val south: Double, val east: Double, val north: Double) {
    val valid get() = west < east && east - west < 180 && west > -180 && east < 180 &&
        south < north && south > -90 && north < 90
    fun including(other: RequestBounds) = RequestBounds(minOf(west, other.west), minOf(south, other.south),
        maxOf(east, other.east), maxOf(north, other.north))
}

internal enum class AreaKind { MAINLAND, EXCLUDED, SPECIAL }
internal data class Area(
    val kind: AreaKind,
    val shell: List<GeoPoint>,
    val holes: List<List<GeoPoint>> = emptyList(),
)

internal data class Margins(val enterPx: Float, val keepPx: Float) {
    init { require(enterPx.isFinite() && enterPx > keepPx && keepPx > 0f) }
}

internal data class CoverageResult(
    val version: ViewVersion,
    /** A fresh surface opens directly at the destination and never sees a previous camera. */
    val entry: Coverage,
    /** Moving an existing surface must also cover the whole path to the destination. */
    val keep: Coverage,
    /** Only the independently checked previous camera may stay visible while its replacement loads. */
    val permittedPrevious: ViewVersion? = null,
) {
    fun forEngine(engine: Engine?) = if (engine == Engine.MAINLAND) keep else entry
}

/**
 * No routing classifier, coastal expansion or point sampling. The index is immutable after construction.
 * A caller with no approved request geometry must use unavailable, including for an existing routing asset.
 */
internal class ViewportCoverage private constructor(
    private val index: STRtree?,
    private val estuaries: PreparedGeometry? = null,
) {
    private class Piece(val kind: AreaKind, val polygon: Polygon) {
        val prepared = PreparedGeometryFactory.prepare(polygon)
    }
    val available get() = index != null

    fun classify(bounds: RequestBounds?): Coverage = classify(bounds, overview = null)

    private fun classify(
        bounds: RequestBounds?,
        overview: GeoPoint?,
        visible: RequestBounds? = bounds,
    ): Coverage {
        if (bounds == null || !bounds.valid || index == null) return Coverage.UNKNOWN
        return try {
            val envelope = Envelope(bounds.west, bounds.east, bounds.south, bounds.north)
            val view = factory.toGeometry(envelope)
            val pieces = index.query(envelope).filterIsInstance<Piece>().filter { it.prepared.intersects(view) }
            val mainland = pieces.any { it.kind == AreaKind.MAINLAND }
            val excluded = pieces.any { it.kind == AreaKind.EXCLUDED }
            val restricted = pieces.filter { it.kind == AreaKind.SPECIAL }
            when {
                restricted.isNotEmpty() -> {
                    // The existing East Asia overview spans mainland and other territories.
                    // It remains global-only. A restricted target or an interior exclusion
                    // never inherits permission from the surrounding overview.
                    if (overview == null || !mainland || !excluded) return Coverage.SPECIAL
                    val focus = factory.createPoint(Coordinate(overview.longitude, overview.latitude))
                    if (restricted.any { it.prepared.intersects(focus) }) Coverage.SPECIAL else Coverage.MIXED
                }
                !mainland -> Coverage.EXCLUDED
                excluded -> Coverage.MIXED
                pieces.any { it.prepared.containsProperly(view) } -> Coverage.INSIDE
                // A river mouth is not an international boundary. The whole swept and
                // padded view must fit the verified interior, and the screen itself must
                // include mainland land. A margin extending to land cannot qualify open water.
                estuaries?.containsProperly(view) == true && visible != null && visible.valid -> {
                    val screen = factory.toGeometry(Envelope(visible.west, visible.east, visible.south, visible.north))
                    val landOnScreen = pieces.any {
                        it.kind == AreaKind.MAINLAND && it.prepared.intersects(screen) && !it.polygon.touches(screen)
                    }
                    if (landOnScreen) Coverage.INSIDE else Coverage.MIXED
                }
                else -> Coverage.MIXED
            }
        } catch (_: RuntimeException) {
            Coverage.UNKNOWN
        }
    }

    // A closing search sheet changes the content inset, not the bounds of the old texture.
    // Its unchanged camera was issued with the OLD padding. Check that whole footprint below.
    // A resize, density change or unrelated layout invalidation still retires the old view.
    private fun MapLayout.canStayBehind(next: MapLayout) =
        this == next || (padding != next.padding && width == next.width && height == next.height && density == next.density)

    /** Include the swept area of a pan. A flight with an unbounded path must use the global engine. */
    suspend fun check(
        camera: BusinessCamera,
        previous: BusinessCamera? = null,
        margins: (BusinessCamera) -> Margins = MainlandCoverage::margins,
    ): CoverageResult = withContext(Dispatchers.Default) {
        // The ground allowance has a different pixel width at each end of a zoom. Applying
        // the close-up's wide pixel margin to the overview can falsely push it across a coast.
        val endMargin = margins(camera)
        val startMargin = previous?.let(margins)
        val visible = camera.footprint(0f)
        val entry = classify(camera.footprint(endMargin.enterPx), camera.position.center, visible)
        val end = camera.footprint(endMargin.keepPx)
        val start = if (previous != null && startMargin != null) previous.footprint(startMargin.keepPx) else null
        val keep = when {
            previous == null -> classify(end, camera.position.center, visible)
            start == null || end == null -> Coverage.UNKNOWN
            else -> classify(start.including(end), null, visible)
        }
        val stillPermitted = previous?.takeIf {
            (keep == Coverage.INSIDE || keep == Coverage.MIXED) && it.layout.canStayBehind(camera.layout) &&
                classify(start, null, it.footprint(0f)) == Coverage.INSIDE
        }
        CoverageResult(camera.version, entry, keep, stillPermitted?.version)
    }

    /** A one-leg locate only pans and zooms in. Bound the linear latitude/longitude path
     * at the widest scale, reserving the larger ground margin at both ends. A bridge, a
     * wrap or a gap anywhere in this envelope requires the global map before takeoff.
     * This is for choosing the animator only. Each actual street frame still needs check(). */
    suspend fun coversLocate(
        start: BusinessCamera, end: BusinessCamera, margins: (BusinessCamera) -> Margins = MainlandCoverage::margins,
    ): Boolean = withContext(Dispatchers.Default) {
        if (start.layout != end.layout || start.position.bearing != 0f || end.position.bearing != 0f ||
            !start.flat || !end.flat || end.position.zoom < start.position.zoom) return@withContext false
        val wide = end.copy(position = end.position.copy(zoom = start.position.zoom))
        val padding = maxOf(margins(start).enterPx, margins(wide).enterPx)
        val first = start.footprint(padding) ?: return@withContext false
        val last = wide.footprint(padding) ?: return@withContext false
        classify(first.including(last)) == Coverage.INSIDE
    }

    /** Only for a direct navigation zoom-out from an already eligible view. Never crop a
     * requested route overview, a pan or a search. The caller checks the result again before use. */
    suspend fun limitZoomOut(
        previous: BusinessCamera, requested: BusinessCamera, margins: (BusinessCamera) -> Margins,
    ): BusinessCamera = withContext(Dispatchers.Default) {
        if (previous.layout != requested.layout || !previous.flat || !requested.flat ||
            previous.position.bearing != 0f || requested.position.bearing != 0f ||
            requested.position.zoom >= previous.position.zoom) return@withContext requested
        val old = previous.footprint(margins(previous).keepPx) ?: return@withContext requested
        val end = requested.footprint(margins(requested).keepPx) ?: return@withContext requested
        if (classify(old.including(end), null, requested.footprint(0f)) != Coverage.MIXED ||
            classify(old, null, previous.footprint(0f)) != Coverage.INSIDE) {
            return@withContext requested
        }
        // Recover the fixed screen point of the pinch from the two WGS-84 cameras. A shift
        // with its fixed point outside the view is a pan and must follow normal area policy.
        val centre = previous.layout.content.center
        val moved = requested.project(previous.position.center)
        val fraction = 1f - 2f.pow(requested.position.zoom - previous.position.zoom)
        val focus = ScreenPoint(centre.x + (moved.x - centre.x) / fraction, centre.y + (moved.y - centre.y) / fraction)
        if (focus.x !in 0f..previous.layout.width.toFloat() || focus.y !in 0f..previous.layout.height.toFloat()) {
            return@withContext requested
        }
        var safe = previous
        var outside = requested.position.zoom
        repeat(11) {
            ensureActive()
            val level = (safe.position.zoom + outside) * .5f
            val probe = previous.move(focus, focus, level - previous.position.zoom)
            val bounds = probe.footprint(margins(probe).keepPx) ?: return@withContext requested
            if (classify(old.including(bounds), null, probe.footprint(0f)) == Coverage.INSIDE) safe = probe
            else outside = level
        }
        safe.copy(revision = requested.revision)
    }

    companion object {
        private val factory = GeometryFactory()
        val unavailable = ViewportCoverage(null)

        fun testOnly(areas: List<Area>) = index(areas)

        /** Dissolve provincial seams once, not on every camera update. A hole or a boundary
         * touch still rejects the entire expanded view. Only verified assets feed a live trial. */
        internal fun index(areas: List<Area>, includeEstuaries: Boolean = false): ViewportCoverage {
            if (areas.none { it.kind == AreaKind.MAINLAND }) return unavailable
            return try {
                val tree = STRtree()
                val mainland = mutableListOf<Polygon>()
                fun add(kind: AreaKind, polygon: Polygon) {
                    tree.insert(polygon.envelopeInternal, Piece(kind, polygon))
                }
                fun ring(points: List<GeoPoint>) = factory.createLinearRing(points.map {
                    require(it.longitude in -180.0..180.0 && it.latitude in -90.0..90.0)
                    Coordinate(it.longitude, it.latitude)
                }.toTypedArray())
                for (area in areas) {
                    val polygon = factory.createPolygon(ring(area.shell), area.holes.map(::ring).toTypedArray())
                    if (polygon.isEmpty || !polygon.isValid || polygon.envelopeInternal.width >= 180) return unavailable
                    if (area.kind == AreaKind.MAINLAND) mainland += polygon else add(area.kind, polygon)
                }
                val land = UnaryUnionOp.union(mainland)
                if (!land.isValid || land.isEmpty) return unavailable
                for (i in 0 until land.numGeometries) {
                    add(AreaKind.MAINLAND, land.getGeometryN(i) as? Polygon ?: return unavailable)
                }
                tree.build()
                val estuaries = if (includeEstuaries) EstuaryCoverage.build(land) else null
                ViewportCoverage(tree, estuaries)
            } catch (_: RuntimeException) {
                unavailable
            }
        }
    }
}
