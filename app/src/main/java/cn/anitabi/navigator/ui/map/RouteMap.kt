package cn.anitabi.navigator.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.search.resolveSearchMapContent
import com.amap.api.maps.AMap
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.Dot
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.PolylineOptions
import com.amap.api.maps.CameraUpdateFactory as AmapCameraUpdateFactory
import com.amap.api.maps.model.BitmapDescriptorFactory as AmapBitmapDescriptorFactory
import com.amap.api.maps.model.LatLng as AmapLatLng
import com.amap.api.maps.model.LatLngBounds as AmapLatLngBounds
import com.amap.api.maps.model.MarkerOptions as AmapMarkerOptions
import com.amap.api.maps.model.PolylineOptions as AmapPolylineOptions
import com.google.android.gms.maps.model.MarkerOptions as GoogleMarkerOptions

private const val LOG_TAG = "RouteMap"

/**
 * What a route map draws: numbered stops in order and, once a route exists, its legs.
 * Built only through [routeMapContent] or [stopsMapContent], which refuse content whose
 * map, legs or coordinates do not line up; such content is never drawn on either map.
 */
@Immutable
internal data class RouteMapContent(
    val provider: MapProvider,
    val stops: List<PilgrimagePoint>,
    val legs: List<TourLeg> = emptyList(),
    val transit: Boolean = false,
    /** Stops carry their visiting order only once a route exists; before that they are plain dots. */
    val numbered: Boolean = true,
)

/** A planned route, or null when its map, legs or coordinate system do not match. */
internal fun routeMapContent(plan: TourPlan): RouteMapContent? =
    if (mapContentMismatch(plan.mapProvider, plan) != null) {
        null
    } else {
        RouteMapContent(plan.mapProvider, plan.orderedPoints, plan.legs, plan.mode == TravelMode.TRANSIT)
    }

/** Stops before a route exists; null unless every stop belongs to the same map. */
internal fun stopsMapContent(
    points: List<PilgrimagePoint>,
    classifyTerritory: (GeoPoint) -> TerritoryRegion?,
): RouteMapContent? {
    if (points.isEmpty()) return null
    val resolved = resolveSearchMapContent(points, classifyTerritory, null)
    val provider = resolved.provider ?: return null
    if (resolved.points.size != points.size) return null
    return RouteMapContent(provider, points, numbered = false)
}

/** Map padding in pixels: the card on top of the map. */
@Immutable
private data class MapInsetsPx(val left: Int, val top: Int, val right: Int, val bottom: Int)

private fun PaddingValues.toPx(density: Density, direction: LayoutDirection) = with(density) {
    MapInsetsPx(
        left = calculateLeftPadding(direction).roundToPx(),
        top = calculateTopPadding().roundToPx(),
        right = calculateRightPadding(direction).roundToPx(),
        bottom = calculateBottomPadding().roundToPx(),
    )
}

/** Colors for one theme, as ARGB ints the map SDKs take. */
@Immutable
private data class RouteColors(val line: Int, val walk: Int, val stopFill: Int, val stopText: Int)

@Composable
private fun routeColors(): RouteColors {
    val c = LocalAppColors.current
    return RouteColors(c.ink.toArgb(), c.inkMuted.toArgb(), c.ink.toArgb(), c.onInk.toArgb())
}

/**
 * One route map for planning, previews, saved trips and transit navigation.
 *
 * [padding] is the area covered by the card. Google maps apply it with GoogleMap.setPadding,
 * so the camera, the visible region and the Google logo and legal text all stay above the
 * card (required by the Maps Platform terms). AMap fits into the same padded rectangle and
 * lifts its logo by the same margins. The map fits its content again when the content or
 * the settled padding changes.
 */
@Composable
internal fun RouteMap(
    content: RouteMapContent?,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    currentLocation: GeoPoint? = null,
    followCurrentLocation: Boolean = false,
) {
    if (content == null) {
        RouteMapUnavailable(modifier)
        return
    }
    val density = LocalDensity.current
    // The map runs under the status bar; keep the fitted route below it.
    val statusTop = WindowInsets.statusBars.getTop(density)
    val insets = padding.toPx(density, LocalLayoutDirection.current).let { it.copy(top = maxOf(it.top, statusTop)) }
    val colors = routeColors()
    val stopIcons = remember(content.stops.size, content.numbered, colors, density) {
        List(content.stops.size) { index -> stopBitmap((index + 1).takeIf { content.numbered }, density, colors) }
    }
    when (content.provider) {
        MapProvider.GOOGLE -> GoogleRouteMap(content, modifier, insets, colors, stopIcons, currentLocation, followCurrentLocation)
        MapProvider.AMAP -> AmapRouteMap(content, modifier, insets, colors, stopIcons, currentLocation, followCurrentLocation)
    }
}

@Composable
private fun RouteMapUnavailable(modifier: Modifier) {
    val c = LocalAppColors.current
    Box(modifier.background(c.surfaceMuted), contentAlignment = Alignment.Center) {
        Text(
            RouteMapCopy.UNAVAILABLE,
            style = MaterialTheme.typography.bodyLarge,
            color = c.inkMuted,
            modifier = Modifier.padding(Space.xl),
        )
    }
}

@Composable
private fun GoogleRouteMap(
    content: RouteMapContent,
    modifier: Modifier,
    insets: MapInsetsPx,
    colors: RouteColors,
    stopIcons: List<Bitmap>,
    currentLocation: GeoPoint?,
    follow: Boolean,
) {
    var map by remember { mutableStateOf<GoogleMap?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val fitMargin = with(LocalDensity.current) { 48.dp.roundToPx() }

    NavigationMapView(
        modifier = modifier,
        onViewportSizeChanged = { width, height -> viewport = IntSize(width, height) },
        onUnavailable = { map = null },
        onMapReady = { ready ->
            ready.uiSettings.isMapToolbarEnabled = false
            ready.uiSettings.isZoomControlsEnabled = false
            map = ready
        },
    )

    LaunchedEffect(map, content, currentLocation, colors, stopIcons) {
        val ready = map ?: return@LaunchedEffect
        runCatching {
            ready.clear()
            content.legs.forEach { leg ->
                val geometry = leg.geometry.ifEmpty { listOf(leg.from, leg.to) }.withoutConsecutiveDuplicates()
                if (geometry.size < 2) return@forEach
                val walking = content.transit && leg.mode == TravelMode.WALK
                val options = PolylineOptions()
                    .addAll(geometry.map(GeoPoint::toGoogleLatLng))
                    .color(if (walking) colors.walk else colors.line)
                    .width(if (walking) 8f else 10f)
                if (walking) options.pattern(listOf(Dot(), Gap(14f)))
                ready.addPolyline(options)
            }
            content.stops.forEachIndexed { index, stop ->
                ready.addMarker(
                    GoogleMarkerOptions().position(stop.coordinate.toGoogleLatLng()).title(stop.name)
                        .icon(BitmapDescriptorFactory.fromBitmap(stopIcons[index])).anchor(0.5f, 0.5f).zIndex(1f),
                )
            }
            currentLocation?.let { ready.addMarker(currentLocationMarkerOptions(it, RouteMapCopy.CURRENT_LOCATION)) }
        }.onFailure { Log.w(LOG_TAG, "GOOGLE_DRAW failed (${it.javaClass.name})") }
    }

    // Padding first, then the camera, so every camera update is computed against the padded region.
    // Only a followed location moves the camera; a plain location update just redraws its marker.
    val followTarget = currentLocation.takeIf { follow }
    LaunchedEffect(map, insets, viewport, content.stops, content.legs, followTarget) {
        val ready = map ?: return@LaunchedEffect
        if (viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        runCatching {
            // Always padded, so the Google logo and legal text stay above the card even when it covers most of the map.
            ready.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            val area = paddedArea(viewport, insets, fitMargin) ?: return@runCatching
            val update = if (followTarget != null) {
                CameraUpdateFactory.newLatLngZoom(followTarget.toGoogleLatLng(), 16f)
            } else {
                val coordinates = content.cameraCoordinates()
                when (coordinates.size) {
                    0 -> null
                    1 -> CameraUpdateFactory.newLatLngZoom(coordinates.single().toGoogleLatLng(), 15f)
                    // Explicit size: valid even before the map's own layout pass has finished.
                    else -> CameraUpdateFactory.newLatLngBounds(
                        LatLngBounds.Builder().also { b -> coordinates.forEach { b.include(it.toGoogleLatLng()) } }.build(),
                        area.width, area.height, fitMargin,
                    )
                }
            }
            update?.let(ready::animateCameraRespectingMotion)
        }.onFailure { Log.w(LOG_TAG, "GOOGLE_CAMERA failed (${it.javaClass.name})") }
    }
}

@Composable
private fun AmapRouteMap(
    content: RouteMapContent,
    modifier: Modifier,
    insets: MapInsetsPx,
    colors: RouteColors,
    stopIcons: List<Bitmap>,
    currentLocation: GeoPoint?,
    follow: Boolean,
) {
    val context = LocalContext.current
    val privacyReady = isAmapMapCreationReady(context)
    // The converter is part of the AMap SDK, so it only exists after the privacy agreement.
    val converter = remember(context, privacyReady) { if (privacyReady) OfficialAmapCoordinateConverter(context) else null }
    var map by remember { mutableStateOf<AMap?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val fitMargin = with(LocalDensity.current) { 48.dp.roundToPx() }

    AmapMapView(
        privacyReady = privacyReady,
        modifier = modifier,
        onViewportSizeChanged = { width, height -> viewport = IntSize(width, height) },
        onUnavailable = { map = null },
        onMapReady = { ready ->
            ready.uiSettings.isZoomControlsEnabled = false
            map = ready
        },
    )

    LaunchedEffect(map, converter, content, currentLocation, colors, stopIcons) {
        val ready = map ?: return@LaunchedEffect
        val convert = converter ?: return@LaunchedEffect
        runCatching {
            ready.clear()
            content.legs.filter { it.geometry.isNotEmpty() }.forEach { leg ->
                val geometry = amapRouteGeometryForDisplay(leg).withoutConsecutiveDuplicates()
                if (geometry.size < 2) return@forEach
                val walking = content.transit && leg.mode == TravelMode.WALK
                ready.addPolyline(
                    AmapPolylineOptions().addAll(geometry.map(AmapDisplayCoordinate::toLatLng))
                        .color(if (walking) colors.walk else colors.line)
                        .width(if (walking) 8f else 10f)
                        .setDottedLine(walking),
                )
            }
            content.stops.forEachIndexed { index, stop ->
                ready.addMarker(
                    AmapMarkerOptions().position(convert.convert(stop.coordinate).toLatLng()).title(stop.name)
                        .icon(AmapBitmapDescriptorFactory.fromBitmap(stopIcons[index])).anchor(0.5f, 0.5f).zIndex(1f),
                )
            }
            currentLocation?.let { location ->
                ready.addMarker(
                    AmapMarkerOptions().position(convert.convert(location).toLatLng()).title(RouteMapCopy.CURRENT_LOCATION)
                        .icon(AmapBitmapDescriptorFactory.defaultMarker(AmapBitmapDescriptorFactory.HUE_AZURE)),
                )
            }
        }.onFailure {
            Log.w(LOG_TAG, "AMAP_DRAW failed (${it.javaClass.name})")
            map = null
        }
    }

    val followTarget = currentLocation.takeIf { follow }
    LaunchedEffect(map, converter, insets, viewport, content.stops, content.legs, followTarget) {
        val ready = map ?: return@LaunchedEffect
        val convert = converter ?: return@LaunchedEffect
        if (viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        runCatching {
            ready.uiSettings.setLogoBottomMargin(insets.bottom.coerceIn(0, viewport.height))
            ready.uiSettings.setLogoLeftMargin(insets.left.coerceIn(0, viewport.width))
            if (paddedArea(viewport, insets, fitMargin) == null) return@runCatching
            val coordinates = if (followTarget != null) {
                listOf(convert.convert(followTarget))
            } else {
                content.legs.filter { it.geometry.isNotEmpty() }.flatMap(::amapRouteGeometryForDisplay)
                    .ifEmpty { content.stops.map { convert.convert(it.coordinate) } }
                    .withoutConsecutiveDuplicates()
            }
            if (coordinates.isEmpty()) return@runCatching
            // A single coordinate gets a small box so it still lands inside the padded rectangle.
            val bounds = if (coordinates.distinct().size == 1) {
                val only = coordinates.first()
                AmapLatLngBounds(AmapLatLng(only.latitude - SINGLE_SPAN, only.longitude - SINGLE_SPAN),
                    AmapLatLng(only.latitude + SINGLE_SPAN, only.longitude + SINGLE_SPAN))
            } else {
                AmapLatLngBounds.Builder().also { b -> coordinates.forEach { b.include(it.toLatLng()) } }.build()
            }
            ready.animateCameraRespectingMotion(
                AmapCameraUpdateFactory.newLatLngBoundsRect(
                    bounds,
                    insets.left + fitMargin, insets.right + fitMargin,
                    insets.top + fitMargin, insets.bottom + fitMargin,
                ),
            )
        }.onFailure { Log.w(LOG_TAG, "AMAP_CAMERA failed (${it.javaClass.name})") }
    }
}

/** The part of the map the card leaves free, or null when it is too small to fit a route into. */
private fun paddedArea(viewport: IntSize, insets: MapInsetsPx, margin: Int): IntSize? {
    val width = viewport.width - insets.left - insets.right
    val height = viewport.height - insets.top - insets.bottom
    return if (width > margin * 3 && height > margin * 3) IntSize(width, height) else null
}

/** Half the side of the box used to frame a single AMap coordinate, in degrees (about 200 m). */
private const val SINGLE_SPAN = 0.002

private fun RouteMapContent.cameraCoordinates(): List<GeoPoint> =
    legs.flatMap { it.geometry.ifEmpty { listOf(it.from, it.to) } }
        .ifEmpty { stops.map { it.coordinate } }
        .withoutConsecutiveDuplicates()

private fun <T> List<T>.withoutConsecutiveDuplicates(): List<T> =
    fold(ArrayList<T>(size)) { out, item -> if (out.lastOrNull() != item) out += item; out }

/** Round marker with the stop number (at least 14sp, follows the font size), or a small dot without one. */
private fun stopBitmap(number: Int?, density: Density, colors: RouteColors): Bitmap {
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
