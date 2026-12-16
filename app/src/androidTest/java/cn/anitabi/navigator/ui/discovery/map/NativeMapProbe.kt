package cn.anitabi.navigator.ui.discovery.map

import android.view.View
import android.view.ViewGroup
import cn.anitabi.navigator.core.model.GeoPoint
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/**
 * The attached MapLibre view, read through its own projection. Stored WGS84 coordinates are
 * drawn as they are, so [display] is the identity. Use it on the main thread.
 */
internal data class NativeMap(
    val view: View,
    val display: (GeoPoint) -> GeoPoint,
    val project: (GeoPoint) -> ScreenPoint,
    val camera: () -> DiscoveryCameraPosition,
) {
    companion object {
        /** [map] must already be resolved for the [MapView]. */
        fun of(view: View, map: MapLibreMap?): NativeMap {
            check(view is MapView) { "Expected the MapLibre map view" }
            val sdk = requireNotNull(map) { "Resolve the MapLibre map before probing it" }
            return NativeMap(view, { it }, { point ->
                sdk.projection.toScreenLocation(LatLng(point.latitude, point.longitude)).let { ScreenPoint(it.x, it.y) }
            }, {
                sdk.cameraPosition.let {
                    val target = requireNotNull(it.target)
                    // The app speaks Google-scale zoom; MapLibre's world is one level larger.
                    DiscoveryCameraPosition(GeoPoint(target.latitude, target.longitude),
                        it.zoom.toFloat() + MapLibreDiscoveryMapAdapter.ZOOM_OFFSET)
                }
            })
        }

        /** Every attached MapLibre view under [root]. */
        fun attached(root: View): List<View> = buildList {
            if (root is MapView) add(root)
            else if (root is ViewGroup) repeat(root.childCount) { addAll(attached(root.getChildAt(it))) }
        }
    }
}
