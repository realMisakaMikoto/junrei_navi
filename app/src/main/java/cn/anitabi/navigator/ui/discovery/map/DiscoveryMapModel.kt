package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint

/** Source coordinates remain WGS84; the adapter owns all display conversions. */
data class DiscoveryMapPoint(
    val id: String,
    val subjectId: Long,
    val coordinate: GeoPoint,
    val title: String,
    val colorArgb: Int,
    val imageUrl: String? = null,
    val subjectImageUrl: String? = null,
    /** The work's name, shown under its cover on the map. */
    val subjectTitle: String? = null,
    val detailsLoaded: Boolean = true,
)

/** What the card and the system bars cover on each side of the map. */
data class DiscoveryMapPadding(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    /**
     * The part of the map that is looked at: places are centred, framed and listed for it. Usually
     * that is what the card leaves free. The strip above a card at full height is too low to show
     * anything in, so there it is the room the card leaves at half, where it comes down to next.
     */
    fun content(width: Int, height: Int): ScreenRect {
        val free = free(width, height)
        if (free.bottom - free.top >= height * LEAST_FREE_PART) return free
        return copy(bottom = minOf(bottom, (height * HALF_CARD_PART).toInt())).free(width, height)
    }

    /** The part of the map that nothing covers. */
    fun free(width: Int, height: Int): ScreenRect = ScreenRect(
        left.coerceIn(0, (width - 1).coerceAtLeast(0)).toFloat(),
        top.coerceIn(0, (height - 1).coerceAtLeast(0)).toFloat(),
        (width - right).coerceIn((left + 1).coerceAtMost(width), width).toFloat(),
        (height - bottom).coerceIn((top + 1).coerceAtMost(height), height).toFloat(),
    )

    private companion object {
        /** A card at half leaves about two fifths of the view, one at full height less than a tenth. */
        const val LEAST_FREE_PART = .2f

        /** How much of the view a card at half covers, about: the layers differ by a few percent. */
        const val HALF_CARD_PART = .52f
    }
}

/** View-only WGS-84 position at Google-scale zoom; never a pilgrimage coordinate. */
data class DiscoveryCameraPosition(
    val center: GeoPoint,
    val zoom: Float,
    val bearing: Float = 0f,
    val tilt: Float = 0f,
)

/** An old native camera may retain a fraction of a degree that has no visible reset control. */
internal fun showsMapRotation(bearing: Float) = bearing.mod(360f).let { it > 1f && it < 359f }

sealed interface DiscoveryCameraCommand {
    val sequence: Long
    data class Focus(override val sequence: Long, val pointId: String, val minimallyPan: Boolean = false) : DiscoveryCameraCommand
    data class FitAll(override val sequence: Long, val pointIds: Set<String>? = null) : DiscoveryCameraCommand
    /** Frames an area whether or not its places are on the map, as a city while only some works are shown. */
    data class FitCoordinates(override val sequence: Long, val coordinates: List<GeoPoint>) : DiscoveryCameraCommand
    data class Restore(override val sequence: Long, val camera: DiscoveryCameraPosition) : DiscoveryCameraCommand
    data class ResetBearing(override val sequence: Long) : DiscoveryCameraCommand
    /**
     * [zoom] follows the fix accuracy; `null` keeps the historical street zoom. [animate] marks a
     * locate the user asked for, which flies when system animations are on.
     */
    data class Locate(
        override val sequence: Long,
        val coordinate: GeoPoint,
        val zoom: Float? = null,
        val animate: Boolean = false,
    ) : DiscoveryCameraCommand
}

/** The room a map has: its own size, and what covers it. */
internal data class DiscoveryMapLayout(val padding: DiscoveryMapPadding, val width: Int, val height: Int)

/** The authored country overview a map opens on when nobody has looked at anything yet: not a place, a user or a route. */
internal val INITIAL_OVERVIEW = DiscoveryCameraPosition(GeoPoint(37.0, 138.0), 4.5f)

/** What a new map shows first: the view waiting to be brought back, else the last one, else the country. */
internal fun openingCamera(command: DiscoveryCameraCommand?, last: DiscoveryCameraPosition?): DiscoveryCameraPosition =
    (command as? DiscoveryCameraCommand.Restore)?.camera ?: last ?: INITIAL_OVERVIEW

/** The street zoom a locate used before fixes carried their accuracy. */
private const val DEFAULT_LOCATE_ZOOM = 15f

/** A locate the user asked for never zooms out of a closer view, as in Google Maps. */
internal fun DiscoveryCameraCommand.Locate.targetZoom(currentZoom: Float, maxZoom: Float = Float.MAX_VALUE): Float {
    val requested = zoom ?: DEFAULT_LOCATE_ZOOM
    return (if (animate) maxOf(requested, currentZoom) else requested).coerceAtMost(maxZoom)
}

data class ScreenPoint(val x: Float, val y: Float)

data class ScreenRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val center: ScreenPoint get() = ScreenPoint((left + right) / 2, (top + bottom) / 2)
    fun contains(point: ScreenPoint): Boolean = point.x in left..right && point.y in top..bottom
    fun intersects(other: ScreenRect): Boolean = left < other.right && right > other.left && top < other.bottom && bottom > other.top
    fun inset(pixels: Float): ScreenRect {
        val x = pixels.coerceAtMost((right - left) / 3)
        val y = pixels.coerceAtMost((bottom - top) / 3)
        return ScreenRect(left + x, top + y, right - x, bottom - y)
    }
}

/** A pan offset changes the camera only; it never alters a point's geographic anchor. */
fun focusPan(point: ScreenPoint, content: ScreenRect, minimallyPan: Boolean): ScreenPoint =
    if (minimallyPan) {
        ScreenPoint(point.x - point.x.coerceIn(content.left, content.right), point.y - point.y.coerceIn(content.top, content.bottom))
    } else {
        ScreenPoint(point.x - content.center.x, point.y - content.center.y)
    }
