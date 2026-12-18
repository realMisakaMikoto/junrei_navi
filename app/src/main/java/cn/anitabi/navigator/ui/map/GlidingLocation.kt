package cn.anitabi.navigator.ui.map

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer

/**
 * As long as the sources take between two positions, so the dot arrives as the next one comes:
 * shorter and it would stand waiting every second, longer and it would fall behind.
 */
internal const val LOCATION_GLIDE_MILLIS = 1_000

/** Further than this is not movement but a correction, and a dot sliding across the city would lie about it. */
private const val MAX_GLIDE_METERS = 300.0

/** Below this the dot would only shiver. */
private const val MIN_GLIDE_METERS = 0.3

/**
 * The user's dot on its way to the newest position.
 *
 * @param shown where to draw the dot now; read it from an effect, since it changes on every frame
 * @param goal the position the dot is gliding to, for a camera that keeps pace with it
 */
@Stable
internal class LocationGlide(val shown: State<GeoPoint?>, val goal: State<GeoPoint?>)

/**
 * Glides the user's dot to every new [target] at an even pace instead of jumping. One glide runs
 * at a time: positions that come during it wait for it to end, and of several only the newest
 * counts, so two sources reporting a moment apart never make the dot rush and then stand. With
 * system animations switched off the dot is at the target at once.
 */
@Composable
internal fun rememberLocationGlide(target: GeoPoint?): LocationGlide {
    val latest = rememberUpdatedState(target)
    val shown = remember { mutableStateOf(target) }
    val goal = remember { mutableStateOf(target) }
    LaunchedEffect(Unit) {
        snapshotFlow { latest.value }.collect { next ->
            val from = shown.value
            goal.value = next
            if (next == null || from == null || !glidesBetween(from, next)) {
                shown.value = next
                return@collect
            }
            animate(0f, 1f, animationSpec = tween(LOCATION_GLIDE_MILLIS, easing = LinearEasing)) { fraction, _ ->
                shown.value = locationBetween(from, next, fraction)
            }
        }
    }
    return remember(shown, goal) { LocationGlide(shown, goal) }
}

internal fun glidesBetween(from: GeoPoint, to: GeoPoint): Boolean =
    TourOptimizer.haversineMeters(from, to) in MIN_GLIDE_METERS..MAX_GLIDE_METERS

/** The point [fraction] of the way from [from] to [to], the short way round the date line. */
internal fun locationBetween(from: GeoPoint, to: GeoPoint, fraction: Float): GeoPoint {
    val part = fraction.coerceIn(0f, 1f).toDouble()
    var span = to.longitude - from.longitude
    if (span > 180) span -= 360 else if (span < -180) span += 360
    var longitude = from.longitude + span * part
    if (longitude > 180) longitude -= 360 else if (longitude < -180) longitude += 360
    return GeoPoint(from.latitude + (to.latitude - from.latitude) * part, longitude)
}
