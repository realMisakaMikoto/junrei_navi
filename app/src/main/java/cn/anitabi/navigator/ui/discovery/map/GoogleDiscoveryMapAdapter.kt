package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.navigation.normalizePhoneHeading
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Tile
import com.google.android.gms.maps.model.TileOverlayOptions
import com.google.android.gms.maps.model.TileProvider

/** [lastTouchRelease] is where the finger last lifted on the map view, in its pixels. */
internal class GoogleDiscoveryMapAdapter(
    private val map: GoogleMap,
    private val lastTouchRelease: () -> ScreenPoint? = { null },
) : DiscoveryMapAdapter {
    private val markers = mutableMapOf<String, Marker>()
    private var userLocation: Marker? = null
    private var userLocationStyle: DiscoveryUserLocationStyle? = null
    override val provider = MapProvider.GOOGLE
    override val maxZoom: Float get() = map.maxZoomLevel
    override val minZoom: Float get() = map.minZoomLevel
    override val centresOnContent = true
    override fun displayCoordinate(id: String, source: GeoPoint): GeoPoint = source
    override fun sourceCoordinate(display: GeoPoint): GeoPoint = display
    override fun trimCoordinates(ids: Set<String>) = Unit
    override fun project(displayCoordinate: GeoPoint): ScreenPoint = map.projection.toScreenLocation(displayCoordinate.google()).let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }
    override fun projector(): (GeoPoint) -> ScreenPoint {
        val projection = map.projection
        return { coordinate -> projection.toScreenLocation(coordinate.google()).let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) } }
    }
    override fun bounds(): DiscoveryGeoBounds = map.projection.visibleRegion.latLngBounds.let {
        DiscoveryGeoBounds(it.southwest.latitude, it.southwest.longitude, it.northeast.latitude, it.northeast.longitude)
    }
    override fun camera(): DiscoveryCameraPosition = map.cameraPosition.let {
        DiscoveryCameraPosition(GeoPoint(it.target.latitude, it.target.longitude), it.zoom, it.bearing, it.tilt, provider)
    }
    override fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int) {
        map.mapType = GoogleMap.MAP_TYPE_NORMAL
        map.setMapColorScheme(if (dark) MapColorScheme.DARK else MapColorScheme.LIGHT)
        map.uiSettings.isMapToolbarEnabled = false
        map.uiSettings.isZoomControlsEnabled = false
        // Discovery owns these controls; navigation owns its own separate session UI.
        map.uiSettings.isCompassEnabled = false
        val content = padding.content(width, height)
        map.setPadding(content.left.toInt(), content.top.toInt(), width - content.right.toInt(), height - content.bottom.toInt())
    }
    override fun listen(onIdle: () -> Unit, onMove: () -> Unit, onGesture: () -> Unit, onMarker: (String) -> Unit, onMapTap: (ScreenPoint) -> Unit) {
        map.setOnCameraIdleListener(onIdle)
        map.setOnCameraMoveStartedListener { reason ->
            onMove()
            if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) onGesture()
        }
        map.setOnCameraMoveListener(onMove)
        map.setOnMarkerClickListener { marker -> (marker.tag as? String)?.let(onMarker); true }
        map.setOnMapClickListener { onMapTap(project(GeoPoint(it.latitude, it.longitude))) }
        // A POI tap is not a map click; the dot under the finger still counts, not the POI's centre.
        map.setOnPoiClickListener { onMapTap(lastTouchRelease() ?: project(GeoPoint(it.latLng.latitude, it.latLng.longitude))) }
    }
    override fun fromScreen(point: ScreenPoint): GeoPoint? =
        map.projection.fromScreenLocation(android.graphics.Point(point.x.toInt(), point.y.toInt()))?.let { GeoPoint(it.latitude, it.longitude) }
    override fun addDotOverlay(source: DiscoveryDotSource, zIndex: Float, onTile: () -> Unit): DiscoveryDotOverlay {
        val overlay = map.addTileOverlay(TileOverlayOptions().tileProvider(GoogleDotTiles(source, onTile)).zIndex(zIndex).fadeIn(true))
        return DiscoveryDotOverlay { overlay?.remove() }
    }
    override fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean) {
        val descriptor = BitmapDescriptorFactory.fromBitmap(icon.bitmap)
        val marker = markers[id]
        if (marker == null) {
            map.addMarker(MarkerOptions().position(coordinate.google()).title(title).icon(descriptor)
                .anchor(icon.anchorX, icon.anchorY).zIndex(if (selected) 2f else 1f))?.let {
                it.tag = id
                markers[id] = it
            }
        } else {
            marker.position = coordinate.google()
            marker.title = title
            marker.setIcon(descriptor)
            marker.setAnchor(icon.anchorX, icon.anchorY)
            marker.zIndex = if (selected) 2f else 1f
        }
    }
    override fun remove(id: String) { markers.remove(id)?.remove() }
    override fun setUserLocation(displayCoordinate: GeoPoint?, headingDegrees: Float?, density: Float, dark: Boolean) {
        if (displayCoordinate == null) {
            userLocation?.remove()
            userLocation = null
            userLocationStyle = null
            return
        }
        val heading = headingDegrees?.let(::normalizePhoneHeading)
        val style = DiscoveryUserLocationStyle(density, dark, heading != null)
        val position = displayCoordinate.google()
        val marker = userLocation
        if (marker == null) {
            val icon = discoveryUserLocationArtwork(style)
            userLocation = map.addMarker(MarkerOptions().position(position)
                .icon(BitmapDescriptorFactory.fromBitmap(icon.bitmap)).anchor(.5f, .5f)
                .flat(true).rotation(heading ?: 0f).zIndex(3f))
        } else {
            if (marker.position != position) marker.position = position
            marker.rotation = heading ?: 0f
            if (style != userLocationStyle) {
                marker.setIcon(BitmapDescriptorFactory.fromBitmap(discoveryUserLocationArtwork(style).bitmap))
            }
        }
        userLocationStyle = style
    }
    override fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit) {
        if (position.provider == provider) map.moveCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition(position.center.google(), position.zoom, position.tilt, position.bearing),
        ))
        onSettled()
    }
    override fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean, onSettled: () -> Unit) {
        if (!minimallyPan) map.moveCamera(CameraUpdateFactory.newLatLngZoom(coordinate.google(), zoom))
        val offset = focusPan(project(coordinate), content, minimallyPan)
        if (offset.x != 0f || offset.y != 0f) map.moveCamera(CameraUpdateFactory.scrollBy(offset.x, offset.y))
        onSettled()
    }
    override fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit) {
        if (coordinates.isEmpty() || width <= 0 || height <= 0) return onSettled()
        if (coordinates.distinct().size == 1) {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(coordinates.first().google(), 16f.coerceAtMost(maxZoom)))
            return onSettled()
        }
        val bounds = LatLngBounds.builder().also { builder -> coordinates.forEach { builder.include(it.google()) } }.build()
        val content = padding.content(width, height)
        // Both the SDK callback and measured layout have completed before this method.
        // This overload uses the map's padded viewport, including the measured sheet.
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds,
            (minOf(content.right - content.left, content.bottom - content.top) * .08f).toInt()))
        onSettled()
    }
    override fun resetBearing(onSettled: () -> Unit) {
        map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.builder(map.cameraPosition).bearing(0f).tilt(0f).build()))
        onSettled()
    }
    override fun animate(center: GeoPoint, zoom: Float, durationMillis: Int, onFinish: () -> Unit, onCancel: () -> Unit) {
        val position = CameraPosition.builder(map.cameraPosition).target(center.google()).zoom(zoom).build()
        // Named apart from the callback's own members, which would otherwise shadow them.
        val finished = onFinish
        val cancelled = onCancel
        map.animateCamera(CameraUpdateFactory.newCameraPosition(position), durationMillis, object : GoogleMap.CancelableCallback {
            override fun onFinish() = finished()
            override fun onCancel() = cancelled()
        })
    }
    override fun nudge(coordinate: GeoPoint, content: ScreenRect, onSettled: () -> Unit) {
        val offset = focusPan(project(coordinate), content, minimallyPan = false)
        if (offset.x != 0f || offset.y != 0f) map.moveCamera(CameraUpdateFactory.scrollBy(offset.x, offset.y))
        onSettled()
    }
    override fun stop() { map.stopAnimation() }
    override fun snapshot(onReady: (Bitmap?) -> Unit) = map.snapshot { onReady(it) }
    override fun close() {
        map.setOnCameraIdleListener(null)
        map.setOnCameraMoveStartedListener(null)
        map.setOnCameraMoveListener(null)
        map.setOnMarkerClickListener(null)
        map.setOnMapClickListener(null)
        map.setOnPoiClickListener(null)
        markers.values.forEach { it.remove() }
        markers.clear()
        userLocation?.remove()
        userLocation = null
        userLocationStyle = null
    }
}

private fun GeoPoint.google() = LatLng(latitude, longitude)

/** Draws on the SDK's tile threads from an immutable source. */
private class GoogleDotTiles(private val source: DiscoveryDotSource, private val onTile: () -> Unit) : TileProvider {
    override fun getTile(x: Int, y: Int, zoom: Int): Tile? {
        onTile()
        // null asks the SDK to retry later; NO_TILE means this tile is empty for good.
        val bytes = try { source.tile(x, y, zoom) } catch (_: RuntimeException) { return null }
        return bytes?.let { Tile(source.bitmapPx, source.bitmapPx, it) } ?: TileProvider.NO_TILE
    }
}
