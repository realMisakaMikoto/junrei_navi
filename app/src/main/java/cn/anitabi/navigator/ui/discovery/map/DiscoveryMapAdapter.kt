package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider

internal data class DiscoveryMarkerBitmap(val bitmap: Bitmap, val anchorX: Float = .5f, val anchorY: Float = .5f)

/** Every method is called on Main; this interface never exposes SDK objects to workers. */
internal interface DiscoveryMapAdapter {
    val provider: MapProvider
    val maxZoom: Float
    fun displayCoordinate(id: String, source: GeoPoint): GeoPoint
    fun trimCoordinates(ids: Set<String>)
    fun project(displayCoordinate: GeoPoint): ScreenPoint
    fun projector(): (GeoPoint) -> ScreenPoint
    fun bounds(): DiscoveryGeoBounds
    fun camera(): DiscoveryCameraPosition
    fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int)
    fun listen(onIdle: () -> Unit, onMove: () -> Unit, onGesture: () -> Unit, onMarker: (String) -> Unit)
    fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean)
    fun remove(id: String)
    fun setUserLocation(displayCoordinate: GeoPoint?, headingDegrees: Float?, density: Float, dark: Boolean)
    fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit = {})
    fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean = false, onSettled: () -> Unit = {})
    fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit = {})
    fun resetBearing(onSettled: () -> Unit = {})
    fun stop()
    fun close()
}
