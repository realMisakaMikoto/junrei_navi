package cn.anitabi.navigator.ui.discovery.map

import android.content.Context
import android.view.View
import android.view.ViewGroup
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.map.OfficialAmapCoordinateConverter
import com.amap.api.maps.MapView as AmapNativeView
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.libraries.navigation.NavigationView

/**
 * One attached provider SDK view, read through that SDK's own projection. [display] turns a stored
 * WGS84 coordinate into the SDK's display coordinate. Use it on the main thread.
 */
internal data class NativeMap(
    val view: View,
    val display: (GeoPoint) -> GeoPoint,
    val project: (GeoPoint) -> ScreenPoint,
    val camera: () -> DiscoveryCameraPosition,
) {
    companion object {
        /** [googleMap] must already be resolved for a [NavigationView]. */
        fun of(view: View, googleMap: GoogleMap?, context: Context): NativeMap = when (view) {
            is NavigationView -> {
                val map = requireNotNull(googleMap) { "Resolve the Google map before probing it" }
                NativeMap(view, { it }, { point ->
                    map.projection.toScreenLocation(LatLng(point.latitude, point.longitude)).let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }
                }, { map.cameraPosition.let { DiscoveryCameraPosition(GeoPoint(it.target.latitude, it.target.longitude), it.zoom) } })
            }
            is AmapNativeView -> {
                val converter = OfficialAmapCoordinateConverter(context)
                NativeMap(view, { converter.convert(it).let { GeoPoint(it.latitude, it.longitude) } }, { point ->
                    view.map.projection.toScreenLocation(com.amap.api.maps.model.LatLng(point.latitude, point.longitude))
                        .let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }
                }, { view.map.cameraPosition.let { DiscoveryCameraPosition(GeoPoint(it.target.latitude, it.target.longitude), it.zoom) } })
            }
            else -> error("Expected an actual provider SDK view")
        }

        /** Every attached Google or AMap SDK view under [root]. */
        fun attached(root: View): List<View> = buildList {
            if (root is NavigationView || root is AmapNativeView) add(root)
            else if (root is ViewGroup) repeat(root.childCount) { addAll(attached(root.getChildAt(it))) }
        }
    }
}
