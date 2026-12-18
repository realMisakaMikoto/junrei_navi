package cn.anitabi.navigator.ui.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as CanvasSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val LINE_HEIGHT = 2.dp
private const val SWEEP_MILLIS = 1_100

/** How much of the line the travelling piece covers while nobody knows how long the work takes. */
private const val SWEEP_SHARE = 0.32f

/**
 * A hairline of progress. With a [fraction] the ink grows to it on a soft spring; without one a
 * short piece of ink travels along the line, for work whose end nobody knows.
 */
@Composable
fun InkProgress(
    modifier: Modifier = Modifier,
    fraction: Float? = null,
    color: Color = LocalAppColors.current.ink,
    track: Color = LocalAppColors.current.surfaceStrong,
    height: Dp = LINE_HEIGHT,
) {
    if (fraction == null) {
        val travel by rememberInfiniteTransition(label = "progress").animateFloat(
            initialValue = -SWEEP_SHARE,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SWEEP_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "sweep",
        )
        ProgressLine(modifier.progressSemantics(), color, track, height) { travel to travel + SWEEP_SHARE }
    } else {
        val target = fraction.coerceIn(0f, 1f)
        val shown by animateFloatAsState(target, Motion.spatial(), label = "progress")
        ProgressLine(modifier.progressSemantics(target), color, track, height) { 0f to shown }
    }
}

@Composable
private fun ProgressLine(modifier: Modifier, color: Color, track: Color, height: Dp, span: () -> Pair<Float, Float>) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = radius)
        val (from, to) = span()
        val start = from.coerceIn(0f, 1f) * size.width
        val end = to.coerceIn(0f, 1f) * size.width
        if (end <= start) return@Canvas
        // Progress reads the way the language does.
        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - end else start
        drawRoundRect(color, Offset(left, 0f), CanvasSize(end - start, size.height), radius)
    }
}
