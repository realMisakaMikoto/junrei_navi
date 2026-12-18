package cn.anitabi.navigator.ui.map

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/** How see-through the disc is: enough to read the streets under it. */
internal const val ACCURACY_HALO_OPACITY = 0.14f

/** A disc smaller than this hides under the dot, so it is not drawn. */
private const val MIN_HALO_METERS = 10.0
private const val HALO_VERTICES = 48
private const val HALO_CHANGE_MILLIS = 600
private const val METERS_PER_DEGREE = 111_320.0

/** Mercator stops short of the poles; this keeps the ring's width finite there. */
private const val MAX_RING_LATITUDE = 85.0

/**
 * The radius to draw around the user's dot, in metres on the ground: it follows [accuracyMeters]
 * smoothly and is zero when the accuracy is unknown or finer than the dot.
 */
@Composable
internal fun rememberAccuracyHaloMeters(accuracyMeters: Double?): State<Float> = animateFloatAsState(
    targetValue = accuracyMeters?.takeIf { it.isFinite() && it >= MIN_HALO_METERS }?.toFloat() ?: 0f,
    animationSpec = tween(HALO_CHANGE_MILLIS),
    label = "accuracy halo",
)

/** The disc as map data: nothing without a centre or below one metre. */
internal fun accuracyHalo(center: GeoPoint?, radiusMeters: Float): FeatureCollection {
    if (center == null || radiusMeters < 1f) return FeatureCollection.fromFeatures(emptyList())
    val ring = accuracyRing(center, radiusMeters.toDouble()).map { Point.fromLngLat(it.longitude, it.latitude) }
    return FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring)))))
}

/** A corner of the disc. Not a [GeoPoint]: its longitude may run past 180 degrees. */
internal data class RingVertex(val latitude: Double, val longitude: Double)

/**
 * A closed ring [radiusMeters] around [center]. Longitudes are left past 180 degrees where the
 * ring crosses the date line, so the ring stays in one piece.
 */
internal fun accuracyRing(center: GeoPoint, radiusMeters: Double, vertices: Int = HALO_VERTICES): List<RingVertex> {
    val latitudeSpan = radiusMeters / METERS_PER_DEGREE
    val narrowing = cos(Math.toRadians(center.latitude.coerceIn(-MAX_RING_LATITUDE, MAX_RING_LATITUDE)))
    val longitudeSpan = latitudeSpan / narrowing
    val ring = List(vertices) { index ->
        val angle = 2 * PI * index / vertices
        RingVertex(
            latitude = (center.latitude + latitudeSpan * cos(angle)).coerceIn(-90.0, 90.0),
            longitude = center.longitude + longitudeSpan * sin(angle),
        )
    }
    return ring + ring.first()
}
