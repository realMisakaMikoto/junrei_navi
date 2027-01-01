package cn.anitabi.navigator.ui.basemap

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.prep.PreparedGeometry
import org.locationtech.jts.geom.prep.PreparedGeometryFactory

/**
 * Additional proof for mainland views that cross the lower Yangtze or Hangzhou Bay.
 * The approved provincial polygons follow the banks. They omit water between the banks.
 * This is a provider-policy check only, never a tile, administrative layer or routing input.
 *
 * Consecutive mainland base points 8–17, 15 May 1996, degrees and decimal minutes.
 * Source and conservative limits in docs/BASEMAP_LIVE.md. No extrapolation along the coast.
 */
internal object EstuaryCoverage {
    private fun point(lat: Int, minutesN: Double, lon: Int, minutesE: Double) =
        Coordinate(lon + minutesE / 60.0, lat + minutesN / 60.0)

    fun build(land: Geometry): PreparedGeometry? {
        val line = listOf(
            point(35, 0.2, 119, 54.2),
            point(33, 21.8, 121, 20.8),
            point(33, 0.9, 121, 38.4),
            point(31, 25.3, 122, 14.6),
            point(30, 44.1, 123, 9.4),
            point(30, 43.5, 123, 9.7),
            point(30, 10.1, 122, 56.7),
            point(28, 53.3, 122, 16.5),
            point(28, 23.9, 121, 55.0),
            point(28, 23.5, 121, 54.7),
        )
        // This closing segment must itself be strictly inside the verified mainland union.
        // It can restrict the supplemental check, never grant a missing land asset.
        val north = Coordinate(119.0, line.first().y)
        val south = Coordinate(119.0, line.last().y)
        val factory = land.factory
        val join = factory.createLineString(arrayOf(south, north))
        if (!PreparedGeometryFactory.prepare(land).containsProperly(join)) return null
        val closed = factory.createPolygon((listOf(north) + line + south + north).toTypedArray())
        // Stay well inside the published segments and both end cuts. Allow for rounding
        // and straight geographic interpolation. Never add a seaward territorial buffer.
        val inner = closed.buffer(-0.03)
        if (inner.isEmpty || !inner.isValid) return null
        val prepared = PreparedGeometryFactory.prepare(inner)
        for (i in 0 until land.numGeometries) {
            val polygon = land.getGeometryN(i) as? Polygon ?: return null
            for (j in 0 until polygon.numInteriorRing) {
                if (prepared.intersects(factory.createPolygon(polygon.getInteriorRingN(j).coordinates))) return null
            }
        }
        return prepared
    }
}
