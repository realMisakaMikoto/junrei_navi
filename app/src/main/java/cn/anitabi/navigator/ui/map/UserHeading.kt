package cn.anitabi.navigator.ui.map

import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.navigation.bearingBetween
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.PhoneHeadingProvider

/**
 * Heading changes smaller than this are sensor noise. Without it a phone lying still sends a new
 * value many times a second and the location marker is redrawn for nothing.
 */
internal const val HEADING_STEP_DEGREES = 2f

/** Keeps [current] until [next] differs by at least [HEADING_STEP_DEGREES]; null always passes. */
internal fun steadyHeading(current: Float?, next: Float?): Float? {
    if (current == null || next == null) return next
    val turn = ((next - current) % 360f + 360f) % 360f
    return if (minOf(turn, 360f - turn) < HEADING_STEP_DEGREES) current else next
}

/**
 * Which way the phone points, while [origin] is known and [enabled]; null otherwise. The compass
 * is subscribed once for as long as both hold and the screen is visible.
 */
@Composable
internal fun rememberPhoneHeading(origin: GeoPoint?, enabled: Boolean): State<Float?> {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val provider = remember(context, view) {
        PhoneHeadingProvider(context) { view.display?.rotation ?: Surface.ROTATION_0 }
    }
    val isWanted = origin != null && enabled
    val start = rememberUpdatedState(origin)
    val heading = remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(isWanted, provider, lifecycleOwner) {
        heading.value = null
        val from = start.value
        if (!isWanted || from == null) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (AndroidLocationProvider.hasLocationPermission(context)) {
                try {
                    provider.observe(from).collect { heading.value = steadyHeading(heading.value, it) }
                } finally {
                    heading.value = null
                }
            }
        }
    }
    return heading
}

/** Closer than this to the route the user is on it and faces along it. */
private const val ON_ROUTE_METERS = 30.0

/** Two positions closer than this tell nothing about a direction. */
private const val MIN_MOVE_METERS = 5.0

/**
 * Which way the user faces. A walker faces where the phone points; on wheels the phone lies any
 * way it likes, and the road and the last movement tell it better.
 */
internal fun userHeading(onFoot: Boolean, phone: Float?, route: RoutePosition?, moved: Float?): Float? {
    val alongRoute = route?.takeIf { it.offsetMeters <= ON_ROUTE_METERS }?.bearingDegrees
    return if (onFoot) phone ?: moved ?: alongRoute else alongRoute ?: moved ?: phone
}

/** The direction of the user's last movement, told from positions far enough apart. */
internal data class Movement(val from: GeoPoint, val bearing: Float? = null) {
    fun to(next: GeoPoint): Movement =
        if (TourOptimizer.haversineMeters(from, next) < MIN_MOVE_METERS) this else Movement(next, bearingBetween(from, next))
}

/** [to] as the angle closest to [from], so that turning from 350 to 10 degrees goes by 20 and not by 340. */
internal fun nearestAngle(from: Float, to: Float): Float {
    val turn = ((to - from) % 360f + 540f) % 360f - 180f
    return from + turn
}
