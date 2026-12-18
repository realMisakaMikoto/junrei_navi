package cn.anitabi.navigator.ui.design

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * [value], or the last one that was not null. Something that fades away once its text or number
 * is gone keeps showing what it showed, instead of going blank or counting to zero on its way out.
 */
@Composable
fun <T : Any> rememberLast(value: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return last[0] as T?
}

/**
 * One piece of a screen that builds up piece by piece: it fades in and rises a little, [order]
 * steps after the first piece. It plays once; a screen rebuilt after a rotation is simply there.
 */
@Composable
fun Modifier.riseIn(order: Int): Modifier {
    var played by rememberSaveable { mutableStateOf(false) }
    val shown = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(Unit) {
        shown.animateTo(1f, tween(Motion.ENTRANCE_MILLIS, delayMillis = order * Motion.STAGGER_MILLIS, easing = FastOutSlowInEasing))
        played = true
    }
    val rise = with(LocalDensity.current) { Motion.layerSlide.toPx() }
    return graphicsLayer {
        alpha = shown.value
        translationY = (1f - shown.value) * rise
    }
}

/**
 * The one set of movement the whole app uses, so every screen moves the same way: things that
 * travel settle on a soft spring, small controls answer a finger at once, and whatever only
 * appears or leaves fades. Compose shortens all of it to nothing when the system's animations
 * are switched off.
 */
object Motion {
    /** A fade that only shows or hides something. */
    const val FADE_MILLIS = 180

    /** One screen giving way to another. */
    const val SCREEN_MILLIS = 220

    /** How long a picture takes to appear once it has loaded. */
    const val IMAGE_MILLIS = 200

    /** One piece of a staggered entrance, and the wait before the next piece starts. */
    const val ENTRANCE_MILLIS = 420
    const val STAGGER_MILLIS = 70

    /** How far a screen that is pushed on top travels while it fades in. */
    val screenSlide = 24.dp

    /** How far a layer of the card travels while it replaces another. */
    val layerSlide = 12.dp

    /** Things that travel: the card, a row finding its new place, the selected block of a control. */
    fun <T> spatial(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = 0.86f, stiffness = 380f, visibilityThreshold = visibilityThreshold)

    /** Small controls answering a finger: a press, a toggle. */
    fun <T> control(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = 700f, visibilityThreshold = visibilityThreshold)

    fun <T> fade(millis: Int = FADE_MILLIS, delayMillis: Int = 0): TweenSpec<T> =
        tween(millis, delayMillis, LinearEasing)

    fun <T> screen(): TweenSpec<T> = tween(SCREEN_MILLIS, easing = FastOutSlowInEasing)

    private val offset: FiniteAnimationSpec<IntOffset> = spatial(IntOffset.VisibilityThreshold)

    /** One map screen giving way to another: the maps differ, so they only cross-fade. */
    val screenFadeIn: EnterTransition = fadeIn(screen())
    val screenFadeOut: ExitTransition = fadeOut(screen())

    /** A page pushed on top comes from the end side; [forward] is false when it is the one going back. */
    fun pageEnter(density: Density, forward: Boolean): EnterTransition {
        val distance = with(density) { screenSlide.roundToPx() }
        return fadeIn(screen()) + slideInHorizontally(offset) { if (forward) distance else -distance }
    }

    fun pageExit(density: Density, forward: Boolean): ExitTransition {
        val distance = with(density) { screenSlide.roundToPx() }
        return fadeOut(fade()) + slideOutHorizontally(offset) { if (forward) -distance else distance }
    }

    /** One layer of the card replacing another; going [forward] the new one rises, going back it sinks. */
    fun layerChange(density: Density, forward: Boolean): ContentTransform {
        val distance = with(density) { layerSlide.roundToPx() } * if (forward) 1 else -1
        val enter = fadeIn(fade(delayMillis = FADE_MILLIS / 3)) + slideInVertically(offset) { distance }
        val exit = fadeOut(fade(FADE_MILLIS / 2)) + slideOutVertically(offset) { -distance / 2 }
        return enter togetherWith exit
    }

    /** A floating control arriving on the map, and leaving it. */
    val popIn: EnterTransition = fadeIn(fade()) + scaleIn(control(), initialScale = 0.86f)
    val popOut: ExitTransition = fadeOut(fade(FADE_MILLIS / 2)) + scaleOut(control(), targetScale = 0.92f)

    /** A short message dropping in from the top edge. */
    fun dropIn(density: Density): EnterTransition =
        fadeIn(fade()) + slideInVertically(offset) { -with(density) { layerSlide.roundToPx() } }

    fun dropOut(density: Density): ExitTransition =
        fadeOut(fade()) + slideOutVertically(offset) { -with(density) { layerSlide.roundToPx() } }
}
