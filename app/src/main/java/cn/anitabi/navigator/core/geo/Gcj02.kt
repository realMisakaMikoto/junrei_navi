package cn.anitabi.navigator.core.geo

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The datum shift mainland China's maps and the AMap location SDK use. The map of this app is
 * WGS-84 everywhere, so an AMap position is turned back before it is shown or measured against.
 * The caller decides whether a position is GCJ-02 at all; nothing here guesses from the place.
 */
object Gcj02 {
    private const val SEMI_MAJOR_AXIS = 6_378_245.0
    private const val ECCENTRICITY_SQUARED = 0.00669342162296594323

    /** Further iterations change the answer by less than a centimetre. */
    private const val MAX_ITERATIONS = 8
    private const val CONVERGED_DEGREES = 1e-9

    fun fromWgs84(point: GeoPoint): GeoPoint {
        val (dLat, dLon) = shift(point.latitude, point.longitude)
        return point(point.latitude + dLat, point.longitude + dLon)
    }

    /** The shift has no closed inverse; this closes in on the point that shifts onto [point]. */
    fun toWgs84(point: GeoPoint): GeoPoint {
        var latitude = point.latitude
        var longitude = point.longitude
        repeat(MAX_ITERATIONS) {
            val (dLat, dLon) = shift(latitude, longitude)
            val nextLatitude = point.latitude - dLat
            val nextLongitude = point.longitude - dLon
            val settled = abs(nextLatitude - latitude) < CONVERGED_DEGREES && abs(nextLongitude - longitude) < CONVERGED_DEGREES
            latitude = nextLatitude
            longitude = nextLongitude
            if (settled) return point(latitude, longitude)
        }
        return point(latitude, longitude)
    }

    private fun point(latitude: Double, longitude: Double) =
        GeoPoint(latitude.coerceIn(-90.0, 90.0), longitude.coerceIn(-180.0, 180.0))

    private fun shift(latitude: Double, longitude: Double): Pair<Double, Double> {
        val x = longitude - 105.0
        val y = latitude - 35.0
        val radLat = latitude / 180.0 * PI
        val magic = 1 - ECCENTRICITY_SQUARED * sin(radLat) * sin(radLat)
        val sqrtMagic = sqrt(magic)
        val dLat = latitudeTerm(x, y) * 180.0 /
            (SEMI_MAJOR_AXIS * (1 - ECCENTRICITY_SQUARED) / (magic * sqrtMagic) * PI)
        val dLon = longitudeTerm(x, y) * 180.0 / (SEMI_MAJOR_AXIS / sqrtMagic * cos(radLat) * PI)
        return dLat to dLon
    }

    private fun latitudeTerm(x: Double, y: Double): Double {
        var term = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        term += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        term += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        term += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return term
    }

    private fun longitudeTerm(x: Double, y: Double): Double {
        var term = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        term += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        term += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        term += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return term
    }
}
