package cn.anitabi.navigator.ui.map

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/** What the map looks at under guidance. */
internal enum class GuidanceView {
    /** The user, as they move. */
    FOLLOW,

    /** Whatever the user moved the map to; it stays there for a while, or until they ask to come back. */
    FREE,

    /** The way that is left, or at a place the way to the next one. */
    OVERVIEW,
}

/** How close, how steep and which way up the map follows the user. */
@Immutable
internal data class FollowFraming(val zoom: Double, val tilt: Double, val isHeadingUp: Boolean)

private const val WALK_ZOOM = 17.0
private const val BIKE_ZOOM = 16.5
private const val DRIVE_ZOOM = 15.5

/** Enough to see the stations around; a ride is followed by stop, not by street. */
private const val RIDE_ZOOM = 14.5
private const val WHEELS_TILT = 45.0

/**
 * The faster the user moves the more road has to fit. On wheels the map leans back to show what
 * comes; on foot it lies flat, because a walker looks for corners and house fronts all around.
 */
internal fun followFraming(mode: TravelMode, isHeadingUp: Boolean): FollowFraming = when (mode) {
    TravelMode.WALK -> FollowFraming(WALK_ZOOM, 0.0, isHeadingUp)
    TravelMode.BIKE -> FollowFraming(BIKE_ZOOM, if (isHeadingUp) WHEELS_TILT else 0.0, isHeadingUp)
    TravelMode.DRIVE -> FollowFraming(DRIVE_ZOOM, if (isHeadingUp) WHEELS_TILT else 0.0, isHeadingUp)
    // Inside a train the compass is of no use, and nobody steers by the map. The walks to it have their own framing.
    TravelMode.TRANSIT -> FollowFraming(RIDE_ZOOM, 0.0, isHeadingUp = false)
}

/** The user and the way ahead of them, as the route map shows them under guidance. */
@Immutable
internal data class MapGuidance(
    val location: GeoPoint?,
    val framing: FollowFraming,
    /** The leg under way, or the next one while the user stays at a place. */
    val legIndex: Int = 0,
    /** Where on that leg the user is; null while it has not begun. */
    val position: RoutePosition? = null,
    /** The position is old or only tells the station, so it is drawn as a ring where it stands. */
    val isApproximate: Boolean = false,
    /** How exact the position is, drawn as a disc around it; null draws none. */
    val accuracyMeters: Double? = null,
    val isOnFoot: Boolean = true,
    val view: GuidanceView = GuidanceView.FOLLOW,
    /** The legs [GuidanceView.OVERVIEW] shows; without any it shows the whole route. */
    val overviewLegs: IntRange = IntRange.EMPTY,
    /** What the overview keeps clear on each side, more where something floats on the map. */
    val overviewMargins: PaddingValues = PaddingValues(FRAME_MARGIN),
    /** How often the user has asked for the overview: once more brings it back although the map is on it. */
    val overviewRequest: Int = 0,
)

private const val HEADING_MILLIS = 250

/**
 * Where the user faces, turning smoothly; null as long as nothing tells it. Read it from an
 * effect: it changes on every frame while the phone turns.
 */
@Composable
internal fun rememberUserHeading(guidance: MapGuidance): State<Float?> {
    val latest = rememberUpdatedState(guidance)
    val phone = rememberPhoneHeading(guidance.location, enabled = !guidance.isApproximate)
    val movement = remember { mutableStateOf<Movement?>(null) }
    val shown = remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(guidance.location, guidance.isApproximate) {
        val location = guidance.location?.takeUnless { guidance.isApproximate } ?: return@LaunchedEffect
        movement.value = movement.value?.to(location) ?: Movement(location)
    }
    LaunchedEffect(phone) {
        snapshotFlow {
            val now = latest.value
            if (now.isApproximate) null else userHeading(now.isOnFoot, phone.value, now.position, movement.value?.bearing)
        }.collectLatest { next ->
            val from = shown.value
            if (next == null || from == null) {
                shown.value = next
                return@collectLatest
            }
            animate(from, nearestAngle(from, next), animationSpec = tween(HEADING_MILLIS, easing = LinearOutSlowInEasing)) { value, _ ->
                shown.value = value
            }
        }
    }
    return shown
}

/** How long the camera takes to come back to the user, and how far away it then jumps instead. */
private const val RETURN_MILLIS = 600
private const val MAX_RETURN_METERS = 20_000.0
private const val MIN_RETURN_ZOOM = 8.0

/**
 * Keeps the camera on the user until it is cancelled. It moves only when the user or the phone does.
 * It takes a moment to come to a user who is near, unless [isJump] says that nobody would see it.
 */
internal suspend fun followUser(
    map: MapLibreMap,
    framing: FollowFraming,
    room: RouteRoom,
    location: State<GeoPoint?>,
    heading: State<Float?>,
    isJump: Boolean,
) = coroutineScope {
    // The dot glides to its first position an instant after that position is known.
    val first = snapshotFlow { location.value }.filterNotNull().first()
    val start = map.cameraPosition
    val padding = followPadding(framing, room.insets, room.viewport)
    val part = mutableFloatStateOf(if (!isJump && start.isNear(first)) 0f else 1f)
    if (part.floatValue < 1f) {
        launch { animate(0f, 1f, animationSpec = tween(RETURN_MILLIS, easing = FastOutSlowInEasing)) { value, _ -> part.floatValue = value } }
    }
    // Without a heading the map keeps the way it was turned instead of swinging north and back.
    var bearing = if (framing.isHeadingUp) start.bearing.toFloat() else 0f
    snapshotFlow { Triple(location.value, heading.value, part.floatValue) }.collect { (point, facing, done) ->
        if (point == null) return@collect
        if (framing.isHeadingUp && facing != null) bearing = facing
        val camera = cameraBetween(start, CameraGoal(point, framing.zoom, framing.tilt, bearing, padding), done)
        map.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
    }
}

private fun CameraPosition.isNear(location: GeoPoint): Boolean {
    val center = target ?: return false
    return zoom >= MIN_RETURN_ZOOM &&
        TourOptimizer.haversineMeters(GeoPoint(center.latitude, center.longitude), location) <= MAX_RETURN_METERS
}

/**
 * With the way ahead at the top the user belongs into the lower third, so more of it fits; with
 * north at the top the way ahead can be anywhere, so they stay in the middle.
 */
internal fun followPadding(framing: FollowFraming, insets: MapInsetsPx, viewport: IntSize): DoubleArray {
    val free = (viewport.height - insets.top - insets.bottom).coerceAtLeast(0)
    val top = (insets.top + if (framing.isHeadingUp) free / 3 else 0).coerceIn(0, (viewport.height - insets.bottom).coerceAtLeast(0))
    return doubleArrayOf(insets.left.toDouble(), top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
}

private class CameraGoal(val point: GeoPoint, val zoom: Double, val tilt: Double, val bearing: Float, val padding: DoubleArray)

/** The camera [part] of the way from [start] to [goal], turning the short way round. */
private fun cameraBetween(start: CameraPosition, goal: CameraGoal, part: Float): CameraPosition {
    fun between(from: Double, to: Double) = from + (to - from) * part
    val from = start.target?.let { GeoPoint(it.latitude, it.longitude) } ?: goal.point
    val point = if (part >= 1f) goal.point else locationBetween(from, goal.point, part)
    val startPadding = start.padding?.takeIf { it.size == goal.padding.size } ?: goal.padding
    val startBearing = start.bearing.toFloat()
    return CameraPosition.Builder()
        .target(LatLng(point.latitude, point.longitude))
        .zoom(between(start.zoom, goal.zoom))
        .tilt(between(start.tilt, goal.tilt))
        .bearing(between(startBearing.toDouble(), nearestAngle(startBearing, goal.bearing).toDouble()).mod(360.0))
        .padding(DoubleArray(goal.padding.size) { between(startPadding[it], goal.padding[it]) })
        .build()
}
