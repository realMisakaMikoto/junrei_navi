package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.prep.PreparedGeometryFactory
import org.locationtech.jts.index.strtree.STRtree
import org.locationtech.jts.operation.union.UnaryUnionOp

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
    val entry: Coverage,
    val keep: Coverage,
    /** A wide zoom can be blocked while the already displayed, independently checked view stays still. */
    val permittedPrevious: ViewVersion? = null,
) {
    fun forEngine(engine: Engine?) = if (engine == Engine.MAINLAND) keep else entry
}

/**
 * No routing classifier, coastal expansion or point sampling. The index is immutable after construction.
 * A caller with no approved request geometry must use unavailable, including for an existing routing asset.
 */
internal class ViewportCoverage private constructor(private val index: STRtree?) {
    private class Piece(val kind: AreaKind, val polygon: Polygon) {
        val prepared = PreparedGeometryFactory.prepare(polygon)
    }
    val available get() = index != null

    fun classify(bounds: RequestBounds?): Coverage {
        if (bounds == null || !bounds.valid || index == null) return Coverage.UNKNOWN
        return try {
            val envelope = Envelope(bounds.west, bounds.east, bounds.south, bounds.north)
            val view = factory.toGeometry(envelope)
            val pieces = index.query(envelope).filterIsInstance<Piece>().filter { it.prepared.intersects(view) }
            when {
                pieces.any { it.kind == AreaKind.SPECIAL } -> Coverage.SPECIAL
                pieces.none { it.kind == AreaKind.MAINLAND } -> Coverage.EXCLUDED
                pieces.any { it.kind == AreaKind.EXCLUDED } -> Coverage.MIXED
                pieces.any { it.prepared.containsProperly(view) } -> Coverage.INSIDE
                else -> Coverage.MIXED
            }
        } catch (_: RuntimeException) {
            Coverage.UNKNOWN
        }
    }

    /** Include the swept area of a pan. A flight with an unbounded path must use the global engine. */
    suspend fun check(camera: BusinessCamera, margins: Margins, previous: BusinessCamera? = null): CoverageResult =
        withContext(Dispatchers.Default) {
            fun covered(reserve: Float): Coverage {
                val end = camera.footprint(reserve) ?: return Coverage.UNKNOWN
                if (previous == null) return classify(end)
                val start = previous.footprint(reserve) ?: return Coverage.UNKNOWN
                return classify(start.including(end))
            }
            val keep = covered(margins.keepPx)
            val stillPermitted = previous?.takeIf {
                keep == Coverage.MIXED && it.layout == camera.layout && camera.position.zoom < it.position.zoom &&
                    classify(it.footprint(margins.keepPx)) == Coverage.INSIDE
            }
            CoverageResult(camera.version, covered(margins.enterPx), keep, stillPermitted?.version)
        }

    companion object {
        private val factory = GeometryFactory()
        val unavailable = ViewportCoverage(null)

        fun testOnly(areas: List<Area>) = index(areas)

        /** Dissolve provincial seams once, not on every camera update. A hole or a boundary
         * touch still rejects the entire expanded view. Only verified assets feed a live trial. */
        internal fun index(areas: List<Area>): ViewportCoverage {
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
                ViewportCoverage(tree)
            } catch (_: RuntimeException) {
                unavailable
            }
        }
    }
}
