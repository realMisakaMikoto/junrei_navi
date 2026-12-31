package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/** A page owns selection and the gallery. Only the current map can project and confirm a tap. */
internal interface StopProjection {
    /** Observable in a draw block. A different engine, viewport or camera invalidates the old pixels. */
    val revision: Long
    fun project(point: GeoPoint): ScreenPoint?
    fun listen(onTap: (ScreenPoint) -> Boolean): () -> Unit
}

internal class MapLibreStops(private val map: MapLibreMap) : StopProjection {
    override var revision by mutableLongStateOf(0L)
        private set

    override fun project(point: GeoPoint): ScreenPoint =
        map.projection.toScreenLocation(LatLng(point.latitude, point.longitude)).let { ScreenPoint(it.x, it.y) }

    override fun listen(onTap: (ScreenPoint) -> Boolean): () -> Unit {
        var active = true
        val move = MapLibreMap.OnCameraMoveListener { revision++ }
        val idle = MapLibreMap.OnCameraIdleListener { revision++ }
        val click = MapLibreMap.OnMapClickListener { tap ->
            active && map.projection.toScreenLocation(tap).let { onTap(ScreenPoint(it.x, it.y)) }
        }
        map.addOnCameraMoveListener(move)
        map.addOnCameraIdleListener(idle)
        map.addOnMapClickListener(click)
        return {
            active = false
            map.removeOnCameraMoveListener(move)
            map.removeOnCameraIdleListener(idle)
            map.removeOnMapClickListener(click)
        }
    }
}
