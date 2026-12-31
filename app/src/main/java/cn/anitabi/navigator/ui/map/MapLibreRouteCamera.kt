package cn.anitabi.navigator.ui.map

import android.animation.ValueAnimator
import androidx.compose.runtime.State
import cn.anitabi.navigator.core.model.GeoPoint
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap

/** MapLibre zoom levels: one less than the Google scale the rest of the app was tuned on. */
private const val SINGLE_ZOOM = 14.0

private const val CAMERA_MILLIS = 450
private const val ATTRIBUTION_MARGIN = 8

internal class MapLibreRouteCamera(private val map: MapLibreMap) : RouteCamera {
    override fun prepare(room: RouteRoom, isFollowing: Boolean) {
        map.uiSettings.setAttributionMargins(
            room.insets.left + ATTRIBUTION_MARGIN, 0, 0, room.insets.bottom + ATTRIBUTION_MARGIN,
        )
        // A double tap zooms without a drag, which would fight with a camera that keeps moving.
        map.uiSettings.isDoubleTapGesturesEnabled = !isFollowing
    }

    override fun frame(places: List<GeoPoint>, clear: MapInsetsPx, isAnimated: Boolean) {
        val camera = frameCamera(places, clear) { bounds, sides -> map.getCameraForLatLngBounds(bounds, sides, 0.0, 0.0) } ?: return
        val update = CameraUpdateFactory.newCameraPosition(camera)
        if (isAnimated && ValueAnimator.areAnimatorsEnabled()) map.easeCamera(update, CAMERA_MILLIS) else map.moveCamera(update)
    }

    override fun goTo(position: RoutePose, clear: MapInsetsPx) {
        map.moveCamera(CameraUpdateFactory.newCameraPosition(position.builder().build().within(clear)))
    }

    override suspend fun follow(
        framing: FollowFraming,
        room: RouteRoom,
        location: State<GeoPoint?>,
        heading: State<Float?>,
        isJump: Boolean,
    ) {
        val goal = followPadding(framing, room.insets, room.viewport)
        var from = goal
        followUser(framing, location, heading, isJump, current = {
            val camera = map.cameraPosition
            from = camera.padding?.takeIf { it.size == goal.size } ?: goal
            camera.routePose()
        }) { pose, fraction ->
            val padding = DoubleArray(goal.size) { from[it] + (goal[it] - from[it]) * fraction }
            map.moveCamera(CameraUpdateFactory.newCameraPosition(pose.builder().padding(padding).build()))
        }
    }
}

/**
 * The camera that shows all of [places] in what [clear] leaves of the map, north up. [fit] is how
 * the map itself holds bounds within its sides, however close that brings it.
 */
internal fun frameCamera(
    places: List<GeoPoint>,
    clear: MapInsetsPx,
    fit: (bounds: LatLngBounds, sides: IntArray) -> CameraPosition?,
): CameraPosition? {
    val sides = intArrayOf(clear.left, clear.top, clear.right, clear.bottom)
    val (target, zoom) = if (places.distinct().size == 1) {
        LatLng(places.first().latitude, places.first().longitude) to SINGLE_ZOOM
    } else {
        val fitted = fit(mapBounds(places), sides) ?: return null
        fitted.target to fitted.zoom.coerceAtMost(MAX_FRAME_ZOOM)
    }
    return CameraPosition.Builder().target(target).zoom(zoom).bearing(0.0).tilt(0.0).build().within(clear)
}

/** The camera looks at the middle of what its padding leaves of the map, so the padding is all that [clear] changes. */
internal fun CameraPosition.within(clear: MapInsetsPx): CameraPosition = CameraPosition.Builder(this)
    .padding(clear.left.toDouble(), clear.top.toDouble(), clear.right.toDouble(), clear.bottom.toDouble())
    .build()

internal fun CameraPosition.routePose(): RoutePose? = target?.wrap()?.let {
    RoutePose(GeoPoint(it.latitude, it.longitude), zoom, bearing, tilt)
}

private fun RoutePose.builder() = CameraPosition.Builder()
    .target(LatLng(center.latitude, center.longitude))
    .zoom(zoom).bearing(bearing).tilt(tilt)
