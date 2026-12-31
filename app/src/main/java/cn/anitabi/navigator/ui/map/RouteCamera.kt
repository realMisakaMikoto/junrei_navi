package cn.anitabi.navigator.ui.map

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import kotlin.coroutines.cancellation.CancellationException

private const val LOG_TAG = "RouteCamera"

/** Pixels on each side of the map: what covers it there, or what is kept clear. */
@Immutable
internal data class MapInsetsPx(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    operator fun plus(other: MapInsetsPx) =
        MapInsetsPx(left + other.left, top + other.top, right + other.right, bottom + other.bottom)
}

/**
 * How large a route map is, and what the card, the banner and the system bars cover of it. Before
 * [isCardAtRest] nobody knows yet how high the card will stand.
 */
@Immutable
internal data class RouteRoom(
    val viewport: IntSize,
    val insets: MapInsetsPx,
    val isCardAtRest: Boolean = true,
    val keepAboveCard: Boolean = false,
) {
    val hasSize: Boolean get() = viewport.width > 0 && viewport.height > 0

    /** Whether more than the strip above a card at full height is free. */
    val isOpen: Boolean get() = frameInsets == insets

    /**
     * What covers the map as far as a frame cares. The strip above a card at full height is too low
     * to look at a route in, so a frame is made for the card at half, where it comes down to next.
     */
    val frameInsets: MapInsetsPx
        get() {
            val (width, height) = viewport
            val padding = DiscoveryMapPadding(insets.left, insets.top, insets.right, insets.bottom)
            // A measured half-open day can cover 76% of the view. On phones with a tall status
            // bar the remaining strip is under 20%, but still contains the interactive markers.
            val content = if (keepAboveCard) padding.free(width, height) else padding.content(width, height)
            return MapInsetsPx(
                left = content.left.toInt(),
                top = content.top.toInt(),
                right = (width - content.right).toInt(),
                bottom = (height - content.bottom).toInt(),
            )
        }
}

/** What the camera of a route map is meant to show. */
internal sealed interface RouteAim {
    /**
     * All of [places] with [margins] around them, and the user among them where [withUser] says so.
     * A new [request] for the same frame moves the camera back to it.
     */
    @Immutable
    data class Frame(
        val places: List<GeoPoint>,
        val margins: MapInsetsPx,
        val withUser: Boolean = false,
        val request: Int = 0,
    ) : RouteAim

    /** The user, as they move. */
    @Immutable
    data class Follow(val framing: FollowFraming) : RouteAim

    /**
     * Whatever the user has moved the map to. A map that takes the place of another goes on where that
     * was left, and one that has shown nothing so far still opens on [opening].
     */
    @Immutable
    data class Leave(val opening: Frame) : RouteAim
}

/**
 * The legs in [ahead]. While none of the route is among them, all there is: the route, which can lead
 * to the last places only, and every stop. The user may stand beside the way that is ahead of them,
 * so they belong to it.
 */
internal fun RouteMapContent.overview(ahead: IntRange, margins: MapInsetsPx): RouteAim.Frame {
    val shown = legs.filterIndexed { index, _ -> index in ahead }
    val way = shown.ifEmpty { legs }.flatMap { it.geometry.ifEmpty { listOf(it.from, it.to) } }
    val places = if (shown.isEmpty()) way + stops.map(PilgrimagePoint::coordinate) else way
    return RouteAim.Frame(places.withoutConsecutiveDuplicates(), margins, withUser = shown.isNotEmpty())
}

/** What the camera shows under guidance, where [overview] is the way that is left. */
internal fun MapGuidance.aim(overview: RouteAim.Frame): RouteAim = when {
    view == GuidanceView.FREE -> RouteAim.Leave(overview)
    // Without a position there is nobody to follow; the way is shown until one comes.
    view == GuidanceView.FOLLOW && location != null -> RouteAim.Follow(framing)
    else -> overview.copy(request = overviewRequest)
}

/** WGS-84 target at the centre of the free space. Zoom describes a 512 dp Mercator world
 * at level zero, clockwise bearing and pitch are in degrees. Insets belong to the current layout.
 */
@Immutable
internal data class RoutePose(
    val center: GeoPoint,
    val zoom: Double,
    val bearing: Double = 0.0,
    val tilt: Double = 0.0,
)

/** What a route map's camera can do. Tests put another one in its place, because a map needs a device. */
internal interface RouteCamera {
    /** Called for every new [room], also while the camera itself is left alone. */
    fun prepare(room: RouteRoom, isFollowing: Boolean)

    /** Shows all of [places] in what [clear] leaves of the map. */
    fun frame(places: List<GeoPoint>, clear: MapInsetsPx, isAnimated: Boolean)

    /** Shows at once what another map has shown, in the middle of what [clear] leaves of this one. */
    fun goTo(position: RoutePose, clear: MapInsetsPx)

    /** Keeps the user in view until it is cancelled; [isJump] goes to them at once instead of moving there. */
    suspend fun follow(framing: FollowFraming, room: RouteRoom, location: State<GeoPoint?>, heading: State<Float?>, isJump: Boolean)
}

/** One map for as long as it exists. [left] is where the one before it was left, if there was one. */
@Stable
internal class RouteMapSession(val camera: RouteCamera, val left: RoutePose? = null) {
    /** Whether the map is where it is meant to open. It is hidden until then, and its camera jumps. */
    var isPlaced by mutableStateOf(false)
}

/**
 * Points the camera at what [aim] asks for, again whenever that or the [room] for it changes. A new
 * map would show the whole world and fly in from there, so it is placed first and shown after:
 * once the card stands still, because the card decides where the middle of the map is.
 */
@Composable
internal fun RouteCameraEffects(
    session: RouteMapSession?,
    room: RouteRoom,
    aim: RouteAim,
    location: State<GeoPoint?> = remember { mutableStateOf(null) },
    heading: State<Float?> = remember { mutableStateOf(null) },
) {
    LaunchedEffect(session, room, aim) {
        if (session == null || !room.hasSize) return@LaunchedEffect
        try {
            session.camera.prepare(room, isFollowing = aim is RouteAim.Follow)
            when (aim) {
                is RouteAim.Follow -> session.camera.follow(aim.framing, room, location, heading, isJump = !session.isPlaced)
                is RouteAim.Frame -> session.show(aim, room, location.value)
                is RouteAim.Leave -> if (!session.isPlaced) session.open(aim.opening, room, location.value)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: RuntimeException) {
            Log.w(LOG_TAG, "CAMERA failed (${exception.javaClass.name})")
        }
    }
    // The second effect on purpose: by the time it runs the camera has been placed for this room.
    LaunchedEffect(session, room.hasSize, room.isCardAtRest) {
        if (session == null || !room.hasSize) return@LaunchedEffect
        if (!room.isCardAtRest) waitForDrawnTime(MAP_WAIT_MILLIS)
        session.isPlaced = true
    }
}

private fun RouteMapSession.open(opening: RouteAim.Frame, room: RouteRoom, user: GeoPoint?) =
    if (left == null) show(opening, room, user) else camera.goTo(left, room.frameInsets)

private fun RouteMapSession.show(frame: RouteAim.Frame, room: RouteRoom, user: GeoPoint?) {
    val clear = room.clearAround(frame.margins) ?: return
    val places = frame.places + listOfNotNull(user.takeIf { frame.withUser })
    if (places.isNotEmpty()) camera.frame(places, clear, isAnimated = isPlaced)
}

/**
 * What a frame with these [margins] keeps clear. In a low window a banner in large text can cover all
 * that the card leaves. The places are framed behind it then, as if it was not there: a new map would
 * otherwise go on showing the whole world beside it.
 */
internal fun RouteRoom.clearAround(margins: MapInsetsPx): MapInsetsPx? =
    listOf(frameInsets, frameInsets.copy(top = 0)).firstNotNullOfOrNull { covered ->
        fitMargins(viewport, covered, margins)?.let { covered + it }
    }

/** Below this part of what is wanted, the map is too small to fit a route into. */
private const val LEAST_MARGIN_PART = 1f / 8

/**
 * The room to keep around a route in the part of the map that is free: [wanted], or less where that
 * part is small, as in a split screen, so that half of it is left for the route. A map that is only
 * low keeps clear of what floats at its sides all the same. Null when nothing worth fitting a route
 * into is left.
 */
internal fun fitMargins(viewport: IntSize, insets: MapInsetsPx, wanted: MapInsetsPx): MapInsetsPx? {
    val width = viewport.width - insets.left - insets.right
    val height = viewport.height - insets.top - insets.bottom
    val across = minOf(1f, width / 2f / (wanted.left + wanted.right))
    val down = minOf(1f, height / 2f / (wanted.top + wanted.bottom))
    if (minOf(across, down) < LEAST_MARGIN_PART) return null
    return MapInsetsPx(
        left = (wanted.left * across).toInt(),
        top = (wanted.top * down).toInt(),
        right = (wanted.right * across).toInt(),
        bottom = (wanted.bottom * down).toInt(),
    )
}
