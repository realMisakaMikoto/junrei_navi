package cn.anitabi.navigator.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.discovery.map.DiscoveryUserLocationStyle
import cn.anitabi.navigator.ui.discovery.map.discoveryUserLocationArtwork
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.util.Locale

/** The way that does not matter now; it lies under the one that does. */
private const val QUIET_SOURCE = "route-quiet"

/** What the user has behind them of the leg under way. By itself, since the others are drawn anew less often. */
private const val PASSED_SOURCE = "route-passed"
private const val LINE_SOURCE = "route-lines"
private const val LEG_SOURCE = "route-leg"
private const val STOP_SOURCE = "route-stops"
private const val USER_HALO_SOURCE = "route-user-halo"
private const val USER_HALO_LAYER = "route-user-halo"
private const val STOP_LAYER = "route-stop"
private const val STOP_IMAGE_PREFIX = "route-stop:"
private const val PROPERTY_WALK = "walk"
private const val PROPERTY_PART = "part"
private const val PROPERTY_COLOR = "color"
private const val PROPERTY_IMAGE = "image"
private const val PROPERTY_LEVEL = "level"

/** The user's dot is looked at from arm's length while moving, so it is larger than on the discovery map. */
internal const val USER_SCALE = 1.3f

private fun partExpression(value: (RoutePart) -> Float): Expression = match(
    get(PROPERTY_PART),
    literal(value(RoutePart.PLAIN)),
    *RoutePart.entries.filter { it != RoutePart.PLAIN }.map { stop(it.key, value(it)) }.toTypedArray(),
)

@Composable
internal fun routeColors(): RouteColors {
    val c = LocalAppColors.current
    return RouteColors(c.location.toArgb(), c.inkFaint.toArgb(), c.ink.toArgb(), c.onInk.toArgb(), c.isDark)
}

/** Draws every leg and stop. Under guidance [legUnderWay] is left to [drawLegUnderWay]. */
internal fun drawRoute(style: Style, content: RouteMapContent, colors: RouteColors, stopIcons: List<Bitmap>, legUnderWay: Int?) {
    ensureRouteLayers(style)
    stopIcons.forEachIndexed { index, icon -> style.addImage("$STOP_IMAGE_PREFIX$index", icon) }

    val drawing = content.drawing(colors, legUnderWay)
    val stops = stopIcons.indices.map { index ->
        val stop = drawing.pins[index]
        Feature.fromGeometry(stop.point.point()).apply {
            addStringProperty(PROPERTY_IMAGE, "$STOP_IMAGE_PREFIX$index")
            addNumberProperty(PROPERTY_LEVEL, stop.level)
        }
    }
    style.setFeatures(QUIET_SOURCE, drawing.quiet.mapNotNull(RouteStroke::feature))
    style.setFeatures(LINE_SOURCE, drawing.lines.mapNotNull(RouteStroke::feature))
    style.setFeatures(STOP_SOURCE, stops)
}

/** The leg the user is on: what is behind them is faint, what is ahead is the strongest line on the map. */
internal fun drawLegUnderWay(style: Style, content: RouteMapContent, colors: RouteColors, legIndex: Int, position: RoutePosition?) {
    ensureRouteLayers(style)
    val progress = content.progress(colors, legIndex, position)
    style.setFeatures(PASSED_SOURCE, listOfNotNull(progress.passed?.feature()))
    style.setFeatures(LEG_SOURCE, listOfNotNull(progress.ahead?.feature()))
}

/** Draw on the same projection used for taps. Some OpenGL drivers drop every symbol texture
 * while still displaying the streets and the line. The two renderers share the same marker art. */
@Composable
internal fun rememberRouteMarkers(page: RoutePage): RouteMarkers {
    val density = LocalDensity.current
    val colors = routeColors()
    val stops = remember(page.customStops, page.content, colors, density) {
        if (page.customStops) emptyList() else {
            val levels = page.content.stopLevels()
            val images = page.content.numbers.distinct().associateWith { stopBitmap(it, density, colors) }
            page.content.stops.indices.sortedBy { levels[it] }.map { index ->
                page.content.stops[index].coordinate to images.getValue(page.content.numbers[index])
            }
        }
    }
    val approximate = page.guidance?.isApproximate
    return remember(stops, density, colors.isDark, approximate) {
        fun user(arrow: Boolean) = discoveryUserLocationArtwork(
            DiscoveryUserLocationStyle(density.density * USER_SCALE, colors.isDark, arrow, approximate == true),
        ).bitmap
        RouteMarkers(stops, if (approximate != null) user(false) else null, if (approximate == false) user(true) else null)
    }
}

internal class RouteMarkers(
    private val stops: List<Pair<GeoPoint, Bitmap>>,
    private val dot: Bitmap?,
    private val arrow: Bitmap?,
) {
    fun draw(canvas: Canvas, map: StopProjection, page: RoutePage, bearing: Float) {
        for ((site, icon) in stops) {
            val at = map.project(site) ?: continue
            canvas.drawBitmap(icon, at.x - icon.width / 2f, at.y - icon.height / 2f, null)
        }
        val at = page.location.value?.let(map::project) ?: return
        val heading = page.heading.value
        val icon = arrow?.takeIf { heading != null } ?: dot ?: return
        val angle = if (heading != null && arrow != null) heading - bearing else 0f
        canvas.withRotation(angle, at.x, at.y) {
            drawBitmap(icon, at.x - icon.width / 2f, at.y - icon.height / 2f, null)
        }
    }
}

/** The ground-scale accuracy disc stays underneath the route. */
internal fun drawUserAccuracy(style: Style, point: GeoPoint?, meters: Float, color: Int) {
    ensureRouteLayers(style)
    style.getLayerAs<FillLayer>(USER_HALO_LAYER)?.setProperties(PropertyFactory.fillColor(color))
    style.getSourceAs<GeoJsonSource>(USER_HALO_SOURCE)?.setGeoJson(accuracyHalo(point, meters))
}

private fun Style.setFeatures(source: String, features: List<Feature>) {
    getSourceAs<GeoJsonSource>(source)?.setGeoJson(FeatureCollection.fromFeatures(features))
}

private fun RouteStroke.feature(): Feature? = if (requiresBaiduTiles) null else
    Feature.fromGeometry(LineString.fromLngLats(points.map { it.point() })).apply {
        addBooleanProperty(PROPERTY_WALK, dotted)
        addStringProperty(PROPERTY_PART, part.key)
        addStringProperty(PROPERTY_COLOR, hexOf(color))
    }

/** As the map reads it. The colours of a route are never see-through; [RoutePart.opacity] is. */
private fun hexOf(argb: Int): String = "#%06x".format(Locale.ROOT, argb and 0xFFFFFF)

private fun solidLayer(source: String) = "$source-solid"

private fun dottedLayer(source: String) = "$source-dotted"

private fun ensureRouteLayers(style: Style) {
    if (style.getSource(LINE_SOURCE) != null) return
    listOf(QUIET_SOURCE, PASSED_SOURCE, LINE_SOURCE, LEG_SOURCE, STOP_SOURCE, USER_HALO_SOURCE)
        .forEach { style.addSource(GeoJsonSource(it)) }
    // First, so the disc lies under the route, the stops and the user's dot.
    style.addLayer(FillLayer(USER_HALO_LAYER, USER_HALO_SOURCE).withProperties(PropertyFactory.fillOpacity(ACCURACY_HALO_OPACITY)))
    // What still lies ahead is on top of what does not, also on a street or a track used twice.
    listOf(QUIET_SOURCE, PASSED_SOURCE, LINE_SOURCE, LEG_SOURCE).forEach { addLineLayers(style, it) }
    style.addLayer(
        SymbolLayer(STOP_LAYER, STOP_SOURCE).withProperties(
            PropertyFactory.iconImage(get(PROPERTY_IMAGE)),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            // Icons with a higher key are drawn over the others.
            PropertyFactory.symbolSortKey(get(PROPERTY_LEVEL)),
        ),
    )
}

private fun addLineLayers(style: Style, source: String) {
    style.addLayer(
        LineLayer(solidLayer(source), source).withFilter(eq(get(PROPERTY_WALK), literal(false))).withProperties(
            PropertyFactory.lineColor(toColor(get(PROPERTY_COLOR))),
            PropertyFactory.lineWidth(partExpression(RoutePart::width)),
            PropertyFactory.lineOpacity(partExpression(RoutePart::opacity)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    // Round caps on zero-length dashes draw the walking legs as dots.
    style.addLayer(
        LineLayer(dottedLayer(source), source).withFilter(eq(get(PROPERTY_WALK), literal(true))).withProperties(
            PropertyFactory.lineColor(toColor(get(PROPERTY_COLOR))),
            PropertyFactory.lineWidth(partExpression(RoutePart::dotWidth)),
            PropertyFactory.lineOpacity(partExpression(RoutePart::opacity)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineDasharray(arrayOf(0f, 2f)),
        ),
    )
}

private fun GeoPoint.point(): Point = Point.fromLngLat(longitude, latitude)

/** Round marker with the stop number (at least 14sp, follows the font size), or a small dot without one. */
internal fun stopBitmap(number: Int?, density: Density, colors: RouteColors): Bitmap {
    val ring = 2f * density.density
    if (number == null) {
        val size = (14f * density.density + ring * 2).toInt()
        return createBitmap(size, size).also { bitmap ->
            val canvas = Canvas(bitmap)
            val center = size / 2f
            canvas.drawCircle(center, center, center, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopText })
            canvas.drawCircle(center, center, center - ring, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopFill })
        }
    }
    val textPx = 14f * density.density * density.fontScale
    val text = number.toString()
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.stopText
        textSize = textPx
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val diameter = maxOf(28f * density.density, textPaint.measureText(text) + 14f * density.density, textPx * 1.8f)
    val size = (diameter + ring * 2).toInt()
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    canvas.drawCircle(center, center, center, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopText })
    canvas.drawCircle(center, center, center - ring, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.stopFill })
    val baseline = center - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(text, center, baseline, textPaint)
    return bitmap
}
