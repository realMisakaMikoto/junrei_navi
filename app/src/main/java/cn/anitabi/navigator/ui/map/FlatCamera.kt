package cn.anitabi.navigator.ui.map

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import androidx.compose.runtime.*
import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.*
import kotlin.math.log2

/** A flat camera shared by the discovery map and the trip map on devices without ES 3. */
internal open class FlatCamera(val density: Float) {
    var projection by mutableStateOf(FlatProjection(INITIAL_OVERVIEW, ScreenPoint(0f, 0f), density))
        private set
    var viewport by mutableStateOf(IntSize.Zero)
    var revision by mutableLongStateOf(0L)
        private set
    var onGesture: () -> Unit = {}
    var onMotion: () -> Unit = {}
    var onRest: () -> Unit = {}
    private var onStop: ((ScreenPoint) -> Boolean)? = null
    private var animation: ValueAnimator? = null

    val minZoom get() = log2(maxOf(viewport.width, viewport.height, 1) / (256f * density)).coerceAtLeast(1f)
    val maxZoom get() = 19f

    fun listen(onTap: (ScreenPoint) -> Boolean): () -> Unit {
        onStop = onTap
        return { if (onStop === onTap) onStop = null }
    }

    open fun tap(point: ScreenPoint, long: Boolean) {
        if (!long) onStop?.invoke(point)
    }

    fun show(position: DiscoveryCameraPosition, pivot: ScreenPoint = projection.pivot, settle: Boolean = true) {
        val new = FlatProjection(position.copy(zoom = position.zoom.coerceIn(minZoom, maxZoom), tilt = 0f), pivot, density)
        if (new != projection) {
            projection = new
            revision++
            onMotion()
        }
        if (settle) onRest()
    }

    fun drag(at: ScreenPoint, dx: Float, dy: Float, zoom: Float) {
        if (!zoom.isFinite() || zoom <= 0f) return
        val next = (projection.pose.zoom + log2(zoom)).coerceIn(minZoom, maxZoom)
        show(projection.transform(at, dx, dy, next), settle = false)
    }

    fun interrupt() {
        animation?.cancel()
        animation = null
    }

    fun fly(
        goal: DiscoveryCameraPosition,
        durationMillis: Int,
        finish: () -> Unit,
        cancel: () -> Unit,
    ) {
        interrupt()
        if (durationMillis <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
            show(goal)
            finish()
            return
        }
        val initial = projection.pose.routePose()
        val target = goal.routePose()
        val run = ValueAnimator.ofFloat(0f, 1f)
        animation = run
        run.duration = durationMillis.toLong()
        run.addUpdateListener { show(initial.toward(target, it.animatedFraction).discoveryPosition(), settle = false) }
        run.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animator: Animator) {
                animation = null
                cancel()
            }

            override fun onAnimationEnd(animator: Animator) {
                if (animation !== animator) return
                animation = null
                show(goal)
                finish()
            }
        })
        run.start()
    }
}

internal fun DiscoveryCameraPosition.routePose() = RoutePose(center, zoom - 1.0, bearing.toDouble())
internal fun RoutePose.discoveryPosition() = DiscoveryCameraPosition(center, zoom.toFloat() + 1, bearing.toFloat())
