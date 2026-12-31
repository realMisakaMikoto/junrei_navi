package cn.anitabi.navigator.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.core.graphics.createBitmap
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.WorkColors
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
private const val USER_SOURCE = "route-user"
private const val USER_HALO_SOURCE = "route-user-halo"
private const val USER_HALO_LAYER = "route-user-halo"
private const val STOP_LAYER = "route-stop"
private const val USER_LAYER = "route-user"
private const val STOP_IMAGE_PREFIX = "route-stop:"
private const val PROPERTY_WALK = "walk"
private const val PROPERTY_PART = "part"
private const val PROPERTY_COLOR = "color"
private const val PROPERTY_IMAGE = "image"
private const val PROPERTY_LEVEL = "level"
private const val PROPERTY_HEADING = "heading"

/** The user's dot is looked at from arm's length while moving, so it is larger than on the discovery map. */
private const val USER_SCALE = 1.3f

/** The part of the route a line shows. Without guidance every leg is a plain one. */
internal enum class RoutePart(val key: String, val width: Float, val dotWidth: Float, val opacity: Float, val isQuiet: Boolean = false) {
    PLAIN("plain", 5f, 4.5f, 1f),
    PASSED("passed", 4f, 3.5f, 0.55f, isQuiet = true),

    /** Under way, from the user on. */
    AHEAD("ahead", 7f, 5.5f, 1f),

    /** Behind the leg under way, and still on the way to the next place. */
    NEXT("next", 5f, 4.5f, 1f),

    /** Behind the next place. */
    LATER("later", 2.5f, 2.5f, 0.55f, isQuiet = true);

    companion object {
        /** A style expression that gives every line what [value] says for its part. */
        fun expression(value: (RoutePart) -> Float): Expression = match(
            get(PROPERTY_PART),
            literal(value(PLAIN)),
            *entries.filter { it != PLAIN }.map { stop(it.key, value(it)) }.toTypedArray(),
        )
    }
}

/** How the user's position is drawn: a dot with an arrow where the user faces, a dot alone, or a ring. */
private enum class UserImage(val key: String, val hasArrow: Boolean, val isRing: Boolean) {
    FACING("route-user:facing", hasArrow = true, isRing = false),
    DOT("route-user:dot", hasArrow = false, isRing = false),
    ROUGH("route-user:rough", hasArrow = false, isRing = true),
}

/** Colors for one theme, as ARGB ints the map takes. [way] is where the user goes, and [quiet] what is behind or comes later. */
@Immutable
internal data class RouteColors(val way: Int, val quiet: Int, val stopFill: Int, val stopText: Int, val isDark: Boolean)

@Composable
internal fun routeColors(): RouteColors {
    val c = LocalAppColors.current
    return RouteColors(c.location.toArgb(), c.inkFaint.toArgb(), c.ink.toArgb(), c.onInk.toArgb(), c.isDark)
}

/**
 * The part each leg is. While [legUnderWay] is null nobody is on the way and all are alike. Otherwise
 * the legs up to the next place are what counts, and those behind it are only there to be found.
 */
internal fun RouteMapContent.parts(legUnderWay: Int?): List<RoutePart> {
    if (legUnderWay == null) return legs.map { RoutePart.PLAIN }
    val nextPlace = legs.withIndex().firstOrNull { (index, leg) -> index >= legUnderWay && leg.destinationPointId != null }?.index
        ?: legs.lastIndex
    return legs.indices.map { index ->
        when {
            index < legUnderWay -> RoutePart.PASSED
            index == legUnderWay -> RoutePart.AHEAD
            index <= nextPlace -> RoutePart.NEXT
            else -> RoutePart.LATER
        }
    }
}

/** What a leg is drawn in: a ride as its line, everything else as the way. What is quiet has no colour. */
internal fun RouteMapContent.colorOf(leg: TourLeg, part: RoutePart, colors: RouteColors): Int = when {
    part.isQuiet -> colors.quiet
    else -> leg.transit?.let(paints::of)?.let { WorkColors.legible(it.ground, colors.isDark) } ?: colors.way
}

/** Draws every leg and stop. Under guidance [legUnderWay] is left to [drawLegUnderWay]. */
internal fun drawRoute(style: Style, content: RouteMapContent, colors: RouteColors, stopIcons: List<Bitmap>, legUnderWay: Int?) {
    ensureRouteLayers(style)
    stopIcons.forEachIndexed { index, icon -> style.addImage("$STOP_IMAGE_PREFIX$index", icon) }

    val (quiet, lines) = content.legs.zip(content.parts(legUnderWay)).filter { (_, part) -> part != RoutePart.AHEAD }
        .partition { (_, part) -> part.isQuiet }
    val featureOf = { (leg, part): Pair<TourLeg, RoutePart> -> content.lineFeature(leg, leg.drawnPoints(), part, colors) }
    val levels = content.stopLevels()
    val stops = content.stops.mapIndexed { index, stop ->
        Feature.fromGeometry(stop.coordinate.point()).apply {
            addStringProperty(PROPERTY_IMAGE, "$STOP_IMAGE_PREFIX$index")
            addNumberProperty(PROPERTY_LEVEL, levels[index])
        }
    }
    style.setFeatures(QUIET_SOURCE, quiet.mapNotNull(featureOf))
    style.setFeatures(LINE_SOURCE, lines.mapNotNull(featureOf))
    style.setFeatures(STOP_SOURCE, stops)
}

/**
 * How high each stop lies where several overlap: the next one on top, the later ones under it in the
 * order they come, and the ones already reached at the bottom.
 */
internal fun RouteMapContent.stopLevels(): List<Int> =
    stops.mapIndexed { index, stop -> if (stop.id in reachedIds) index - stops.size else stops.size - index }

/** The leg the user is on: what is behind them is faint, what is ahead is the strongest line on the map. */
internal fun drawLegUnderWay(style: Style, content: RouteMapContent, colors: RouteColors, legIndex: Int, position: RoutePosition?) {
    ensureRouteLayers(style)
    val leg = content.legs.getOrNull(legIndex)
    if (leg == null) {
        listOf(PASSED_SOURCE, LEG_SOURCE).forEach { style.setFeatures(it, emptyList()) }
        return
    }
    val (passed, ahead) = leg.drawnParts(position)
    style.setFeatures(PASSED_SOURCE, listOfNotNull(content.lineFeature(leg, passed, RoutePart.PASSED, colors)))
    style.setFeatures(LEG_SOURCE, listOfNotNull(content.lineFeature(leg, ahead, RoutePart.AHEAD, colors)))
}

/** Puts the pictures of the user's position into the style, once for each theme. */
internal fun addUserImages(style: Style, density: Float, dark: Boolean) {
    UserImage.entries.forEach { image ->
        val artwork = discoveryUserLocationArtwork(
            DiscoveryUserLocationStyle(density * USER_SCALE, dark, headingAvailable = image.hasArrow, approximate = image.isRing),
        )
        style.addImage(image.key, artwork.bitmap)
    }
}

/**
 * The user's position: a dot, with an arrow on the side the user faces as long as [heading] is
 * known. A rough position is a ring, because it has no direction worth showing.
 */
internal fun drawUser(style: Style, location: GeoPoint?, heading: Float?, isApproximate: Boolean, haloMeters: Float, haloColor: Int) {
    ensureRouteLayers(style)
    val image = when {
        isApproximate -> UserImage.ROUGH
        heading == null -> UserImage.DOT
        else -> UserImage.FACING
    }
    style.getLayerAs<FillLayer>(USER_HALO_LAYER)?.setProperties(PropertyFactory.fillColor(haloColor))
    style.getSourceAs<GeoJsonSource>(USER_HALO_SOURCE)?.setGeoJson(accuracyHalo(location, haloMeters))
    val user = location?.let {
        Feature.fromGeometry(it.point()).apply {
            addStringProperty(PROPERTY_IMAGE, image.key)
            addNumberProperty(PROPERTY_HEADING, heading?.mod(360f) ?: 0f)
        }
    }
    style.setFeatures(USER_SOURCE, listOfNotNull(user))
}

private fun Style.setFeatures(source: String, features: List<Feature>) {
    getSourceAs<GeoJsonSource>(source)?.setGeoJson(FeatureCollection.fromFeatures(features))
}

private fun RouteMapContent.lineFeature(leg: TourLeg, points: List<GeoPoint>, part: RoutePart, colors: RouteColors): Feature? {
    val distinct = points.withoutConsecutiveDuplicates()
    if (distinct.size < 2) return null
    return Feature.fromGeometry(LineString.fromLngLats(distinct.map { it.point() })).apply {
        addBooleanProperty(PROPERTY_WALK, isDotted(leg))
        addStringProperty(PROPERTY_PART, part.key)
        addStringProperty(PROPERTY_COLOR, hexOf(colorOf(leg, part, colors)))
    }
}

/** As the map reads it. The colours of a route are never see-through; [RoutePart.opacity] is. */
private fun hexOf(argb: Int): String = "#%06x".format(Locale.ROOT, argb and 0xFFFFFF)

/** Dots also where only the order is known, so that a straight line never passes for a route. */
internal fun RouteMapContent.isDotted(leg: TourLeg): Boolean = leg.geometry.isEmpty() || transit && leg.mode == TravelMode.WALK

internal fun TourLeg.drawnPoints(): List<GeoPoint> = geometry.ifEmpty { listOf(from, to) }

internal fun TourLeg.drawnParts(position: RoutePosition?): Pair<List<GeoPoint>, List<GeoPoint>> =
    if (position == null) emptyList<GeoPoint>() to drawnPoints() else RouteLine(drawnPoints()).splitAt(position)

private fun solidLayer(source: String) = "$source-solid"

private fun dottedLayer(source: String) = "$source-dotted"

private fun ensureRouteLayers(style: Style) {
    if (style.getSource(LINE_SOURCE) != null) return
    listOf(QUIET_SOURCE, PASSED_SOURCE, LINE_SOURCE, LEG_SOURCE, STOP_SOURCE, USER_SOURCE, USER_HALO_SOURCE)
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
    // The arrow turns with the map; the dot stays round when the map is tilted.
    style.addLayer(
        SymbolLayer(USER_LAYER, USER_SOURCE).withProperties(
            PropertyFactory.iconImage(get(PROPERTY_IMAGE)),
            PropertyFactory.iconRotate(get(PROPERTY_HEADING)),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ),
    )
}

private fun addLineLayers(style: Style, source: String) {
    style.addLayer(
        LineLayer(solidLayer(source), source).withFilter(eq(get(PROPERTY_WALK), literal(false))).withProperties(
            PropertyFactory.lineColor(toColor(get(PROPERTY_COLOR))),
            PropertyFactory.lineWidth(RoutePart.expression(RoutePart::width)),
            PropertyFactory.lineOpacity(RoutePart.expression(RoutePart::opacity)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    // Round caps on zero-length dashes draw the walking legs as dots.
    style.addLayer(
        LineLayer(dottedLayer(source), source).withFilter(eq(get(PROPERTY_WALK), literal(true))).withProperties(
            PropertyFactory.lineColor(toColor(get(PROPERTY_COLOR))),
            PropertyFactory.lineWidth(RoutePart.expression(RoutePart::dotWidth)),
            PropertyFactory.lineOpacity(RoutePart.expression(RoutePart::opacity)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineDasharray(arrayOf(0f, 2f)),
        ),
    )
}

internal fun <T> List<T>.withoutConsecutiveDuplicates(): List<T> =
    fold(ArrayList<T>(size)) { out, item -> if (out.lastOrNull() != item) out += item; out }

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
