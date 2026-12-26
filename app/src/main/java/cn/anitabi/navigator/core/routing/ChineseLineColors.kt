package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The colours that metro lines in China have on their signs. AMap names the lines without a colour, so
 * the app brings them along, from OpenStreetMap. "2 号线" is a line in dozens of cities: where the ride
 * goes tells which of them it is.
 */
class ChineseLineColors internal constructor(private val lines: List<Line>) {
    /** One line with the box it runs in. */
    internal data class Line(
        val key: String,
        val city: String,
        val color: String,
        val south: Double,
        val west: Double,
        val north: Double,
        val east: Double,
    ) {
        /** How far outside the box [place] lies, in degrees. */
        fun distanceTo(place: GeoPoint): Double = hypot(
            maxOf(south - place.latitude, place.latitude - north, 0.0),
            maxOf(west - place.longitude, place.longitude - east, 0.0),
        )

        fun offCenter(place: GeoPoint): Double =
            abs(place.latitude - (south + north) / 2) + abs(place.longitude - (west + east) / 2)
    }

    private val byKey = lines.groupBy(Line::key)

    /** The colour of the line AMap calls [name], for a ride between these places; null where it is not known. */
    internal fun colorOf(name: String, from: GeoPoint, to: GeoPoint): String? {
        val near = byKey[lineKey(name)].orEmpty().filter { maxOf(it.distanceTo(from), it.distanceTo(to)) <= MAX_DEGREES_OUTSIDE }
        // A line that crosses into the next city carries the name of its own one there.
        val named = near.filter { it.city.isNotEmpty() && it.city in name }.ifEmpty { near }
        return named.minWithOrNull(
            compareBy({ it.distanceTo(from) + it.distanceTo(to) }, { it.offCenter(from) + it.offCenter(to) }),
        )?.color
    }

    companion object {
        const val ASSET_PATH = "transit/line_colors_cn.tsv"
        val NONE = ChineseLineColors(emptyList())

        /** Lines get longer, and the edges of the boxes are rounded: about 5 km. */
        private const val MAX_DEGREES_OUTSIDE = 0.05
        private const val COLUMNS = 7

        /** Without the table rides get colours of the app's own, so one that cannot be read is no reason to stop. */
        fun load(openAsset: (String) -> InputStream): ChineseLineColors = runCatching {
            openAsset(ASSET_PATH).bufferedReader().useLines { rows -> ChineseLineColors(rows.mapNotNull(::lineOrNull).toList()) }
        }.getOrDefault(NONE)

        private fun lineOrNull(row: String): Line? {
            val cells = row.split('\t')
            if (row.startsWith("#") || cells.size != COLUMNS) return null
            val (south, west, north, east) = cells.drop(COLUMNS - 4).map { it.toDoubleOrNull() ?: return null }
            val color = lineColorsOf(cells[2], null)?.ground ?: return null
            return Line(cells[0], cells[1], color, south, west, north, east)
        }
    }
}

private val OPERATOR = Regex("^.*?(?:地铁|轨道交通|市郊铁路|市域铁路|城际铁路|有轨电车|云巴|轻轨|轻铁|磁悬浮|港铁)\\s*")
private val NUMBER_FIRST = Regex("^([A-Z]{0,3}\\d{1,3})(?![\\d路])")
private val NUMBERED = Regex("([A-Z]{0,3}\\d{1,3}|[A-Z]{2,4})\\s*号?线")
private val NAMED = Regex("^([^线：:（(]{1,8})线")
private val TRAM = Regex("电车|云巴")

/**
 * What AMap and the table both call a line: "2" for "地铁2号线", "昌平" for "地铁昌平线". The table is made
 * with the same rules, by `lineKey` in backend/tools/build-line-colors.mjs.
 */
internal fun lineKey(name: String): String? {
    val own = name.replaceFirst(OPERATOR, "")
    val key = (NUMBER_FIRST.find(own) ?: NUMBERED.find(own) ?: NAMED.find(own))?.groupValues?.get(1)?.trim()
    return key?.takeIf(String::isNotEmpty)?.let { if (TRAM.containsMatchIn(name)) "电车$it" else it }
}
