package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import cn.anitabi.navigator.core.model.GeoPoint

/**
 * A map without an SDK, seen flat from above with north up. It keeps a camera, projects places
 * through it and writes down what it is told. Its flights end when the test says so.
 */
internal class FakeDiscoveryMap(
    var view: DiscoveryCameraPosition = DiscoveryCameraPosition(GeoPoint(0.0, 0.0), 1f),
) : DiscoveryMapAdapter {
    class Leg(val center: GeoPoint, val zoom: Float, val finish: () -> Unit, val cancel: () -> Unit)
    class Frame(val places: List<GeoPoint>, val content: ScreenRect)

    val layouts = mutableListOf<DiscoveryMapLayout>()
    val restored = mutableListOf<DiscoveryCameraPosition>()
    /** The room the map had each time a view was [restored]: that is where its middle was put. */
    val roomsRestoredIn = mutableListOf<DiscoveryMapPadding>()
    val focused = mutableListOf<GeoPoint>()
    val frames = mutableListOf<Frame>()
    val legs = mutableListOf<Leg>()
    var stops = 0
        private set
    private val content: ScreenRect
        get() = layouts.lastOrNull()?.let { it.padding.content(it.width, it.height) } ?: ScreenRect(0f, 0f, 1000f, 2000f)

    /** Ends the last leg where it was going, as the SDK does. */
    fun land() {
        val leg = legs.last()
        view = view.copy(center = leg.center, zoom = leg.zoom)
        leg.finish()
    }

    /** Ends the legs of a flight, of which there are two at most, until it [isOver]. */
    fun landUntil(isOver: () -> Boolean) {
        repeat(2) { if (!isOver()) land() }
        check(isOver()) { "The flight did not arrive" }
    }

    override val maxZoom = 21f
    override val minZoom = 1f
    override val centresOnContent = true
    override fun displayCoordinate(id: String, source: GeoPoint) = source
    override fun sourceCoordinate(display: GeoPoint) = display
    override fun trimCoordinates(ids: Set<String>) = Unit
    override fun project(displayCoordinate: GeoPoint) = projector()(displayCoordinate)
    override fun projector(): (GeoPoint) -> ScreenPoint {
        val origin = view.center.toWorld()
        val scale = worldPixels(WORLD_PIXELS, view.zoom)
        return { place ->
            val world = place.toWorld()
            ScreenPoint(
                content.center.x + ((world.x - origin.x) * scale).toFloat(),
                content.center.y + ((world.y - origin.y) * scale).toFloat(),
            )
        }
    }
    override fun fromScreen(point: ScreenPoint): GeoPoint {
        val origin = view.center.toWorld()
        val scale = worldPixels(WORLD_PIXELS, view.zoom)
        return WorldPoint(
            origin.x + (point.x - content.center.x) / scale, origin.y + (point.y - content.center.y) / scale,
        ).toGeo()
    }
    override fun bounds() = DiscoveryGeoBounds(-85.0, -180.0, 85.0, 180.0)
    override fun camera() = view
    override fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int) {
        layouts += DiscoveryMapLayout(padding, width, height)
    }
    override fun listen(
        onIdle: () -> Unit, onMove: () -> Unit, onGesture: () -> Unit, onMarker: (String) -> Unit, onMapTap: (ScreenPoint) -> Unit,
    ) = Unit
    override fun addDotOverlay(source: DiscoveryDotSource, zIndex: Float, onTile: () -> Unit) = DiscoveryDotOverlay { }
    override fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean) = Unit
    override fun remove(id: String) = Unit
    override fun setUserLocation(
        displayCoordinate: GeoPoint?, headingDegrees: Float?, density: Float, dark: Boolean, approximate: Boolean,
    ) = Unit
    override fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit) {
        restored += position
        roomsRestoredIn += layouts.lastOrNull()?.padding ?: DiscoveryMapPadding()
        view = position
        onSettled()
    }
    override fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean, onSettled: () -> Unit) {
        focused += coordinate
        view = view.copy(center = coordinate, zoom = zoom)
        onSettled()
    }
    override fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit) {
        frames += Frame(coordinates, padding.content(width, height))
        onSettled()
    }
    override fun resetBearing(onSettled: () -> Unit) {
        view = view.copy(bearing = 0f)
        onSettled()
    }
    override fun animate(center: GeoPoint, zoom: Float, durationMillis: Int, onFinish: () -> Unit, onCancel: () -> Unit) {
        legs += Leg(center, zoom, onFinish, onCancel)
    }
    override fun nudge(coordinate: GeoPoint, content: ScreenRect, onSettled: () -> Unit) = onSettled()
    override fun snapshot(onReady: (Bitmap?) -> Unit) = onReady(null)
    override fun stop() { stops++ }
    override fun close() = Unit

    companion object {
        /** The width of the world at zoom 0 on a screen of density 1. */
        const val WORLD_PIXELS = 256.0
    }
}
