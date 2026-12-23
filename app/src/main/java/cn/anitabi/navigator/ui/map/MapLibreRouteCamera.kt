package cn.anitabi.navigator.ui.map

import android.animation.ValueAnimator
import androidx.compose.runtime.State
import cn.anitabi.navigator.core.model.GeoPoint
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/** MapLibre zoom levels: one less than the Google scale the rest of the app was tuned on. */
private const val SINGLE_ZOOM = 14.0

/** Two places across the street from each other still leave the streets around them on the map. */
private const val MAX_ROUTE_ZOOM = 17.0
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
        val (target, zoom) = if (places.distinct().size == 1) {
            LatLng(places.first().latitude, places.first().longitude) to SINGLE_ZOOM
        } else {
            val sides = intArrayOf(clear.left, clear.top, clear.right, clear.bottom)
            val fitted = map.getCameraForLatLngBounds(mapBounds(places), sides, 0.0, 0.0) ?: return
            fitted.target to fitted.zoom.coerceAtMost(MAX_ROUTE_ZOOM)
        }
        // The camera looks at the middle of what the padding leaves, so it takes the sides of the frame.
        val padding = doubleArrayOf(clear.left.toDouble(), clear.top.toDouble(), clear.right.toDouble(), clear.bottom.toDouble())
        val camera = CameraPosition.Builder().target(target).zoom(zoom).bearing(0.0).tilt(0.0).padding(padding).build()
        val update = CameraUpdateFactory.newCameraPosition(camera)
        if (isAnimated && ValueAnimator.areAnimatorsEnabled()) map.easeCamera(update, CAMERA_MILLIS) else map.moveCamera(update)
    }

    override suspend fun follow(
        framing: FollowFraming,
        room: RouteRoom,
        location: State<GeoPoint?>,
        heading: State<Float?>,
        isJump: Boolean,
    ) = followUser(map, framing, room, location, heading, isJump)
}
