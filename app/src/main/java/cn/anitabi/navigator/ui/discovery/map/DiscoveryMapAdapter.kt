package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.map.RingVertex

internal data class DiscoveryMarkerBitmap(val bitmap: Bitmap, val anchorX: Float = .5f, val anchorY: Float = .5f)

/** Every method is called on Main; this interface never exposes SDK objects to workers. */
internal interface DiscoveryMapAdapter {
    val maxZoom: Float
    val minZoom: Float
    /** True when camera padding already centres the camera target in the visible content. */
    val centresOnContent: Boolean
    /** Vector maps leave this null. A pending batch has no selectable coordinates. */
    val screenDots: DiscoveryDotFrame? get() = null
    /** Locations remain in WGS-84. All SDK-specific conversion lives behind this boundary. */
    fun displayCoordinate(id: String, source: GeoPoint): GeoPoint
    fun trimCoordinates(ids: Set<String>)
    fun project(displayCoordinate: GeoPoint): ScreenPoint
    fun projector(): (GeoPoint) -> ScreenPoint
    fun bounds(): DiscoveryGeoBounds
    fun camera(): DiscoveryCameraPosition
    fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int)
    /** [onMapTap] gets the screen point of a tap that hit no marker, POI taps included. */
    fun listen(onIdle: () -> Unit, onMove: () -> Unit, onGesture: () -> Unit, onMarker: (String) -> Unit, onMapTap: (ScreenPoint) -> Unit)
    fun fromScreen(point: ScreenPoint): GeoPoint?
    /** Installs a snapshot. Vector maps invoke [onTile] per tile, batch maps when their frame is ready. */
    fun addDotOverlay(source: DiscoveryDotSource, zIndex: Float, onTile: () -> Unit): DiscoveryDotOverlay
    fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean)
    fun remove(id: String)
    /** [approximate] draws a position that only says roughly where the user is, without a heading. */
    fun setUserLocation(
        displayCoordinate: GeoPoint?,
        headingDegrees: Float?,
        density: Float,
        dark: Boolean,
        approximate: Boolean = false,
    )
    /** The disc that says how exact the user's position is; a radius under one metre draws none. */
    fun setUserAccuracy(displayCoordinate: GeoPoint?, radiusMeters: Float, dark: Boolean) = Unit
    /** Draws the [rings] under every place and fades the map outside them; a null colour takes both away. */
    fun setOutline(rings: List<List<RingVertex>>, colorArgb: Int?, dark: Boolean) = Unit
    fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit = {})
    fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean = false, onSettled: () -> Unit = {})
    fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit = {})
    fun resetBearing(onSettled: () -> Unit = {})
    /** Animates to [center] and [zoom], keeping bearing and tilt; exactly one callback runs. */
    fun animate(center: GeoPoint, zoom: Float, durationMillis: Int, onFinish: () -> Unit, onCancel: () -> Unit)
    /** Pans without zooming so [coordinate] sits at the centre of [content]. */
    fun nudge(coordinate: GeoPoint, content: ScreenRect, onSettled: () -> Unit = {})
    /** Captures what the map shows; [onReady] runs once, on Main, with null when the SDK cannot. */
    fun snapshot(onReady: (Bitmap?) -> Unit)
    fun stop()
    fun close()
}
