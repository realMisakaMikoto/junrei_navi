package cn.anitabi.navigator.ui.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import cn.anitabi.navigator.ui.design.Motion

/** The three parts of the card for one layer. */
internal class SheetLayer(
    val header: @Composable ColumnScope.() -> Unit,
    val body: @Composable ColumnScope.() -> Unit,
    val footer: (@Composable ColumnScope.() -> Unit)?,
    /** How much of the body a half-open card shows at least. */
    val leastBody: Dp,
)

/**
 * Keeps the layer that was showing before the current one, as it last looked, so it can be drawn
 * while it leaves. Written while composing: the newest layer always wins, and the one before it
 * is only ever read for the moment of the change.
 *
 * This only works for parts built outside composition, as every layer function here builds them:
 * each call then makes new lambdas that hold what they were given. A lambda written inline in a
 * composable is one object that Compose updates in place, so the "old" one would show the new
 * layer too, and anything keyed by the layer would be composed twice. Such a layer is not drawn
 * while it leaves; see [layerFor].
 */
internal class LayerMemory(private val holder: SaveableStateHolder) {
    private var key: Any? = null
    private var depth = 0
    private var layer: SheetLayer? = null
    private var leavingKey: Any? = null
    private var leaving: SheetLayer? = null
    private var kept = emptyMap<Any, KeptLayer>()
    private var partsDrawn = emptyMap<Any, Int>()

    /** Whether the last change went deeper into the card or came back out of it. */
    var forward = true
        private set

    fun show(key: Any, depth: Int, layer: SheetLayer) {
        if (this.key != key) {
            leavingKey = this.key
            leaving = this.layer
            forward = depth >= this.depth
            this.key = key
            this.depth = depth
        }
        this.layer = layer
    }

    /** The parts to draw for [key]: the [current] ones, the ones that are leaving, or nothing. */
    fun layerFor(key: Any, current: SheetLayer): SheetLayer? {
        if (key == this.key) return current
        val old = leaving?.takeIf { key == leavingKey } ?: return null
        val isItsOwn = old.header !== current.header && old.body !== current.body
        return old.takeIf { isItsOwn }
    }

    /** What the parts of the layer [key] remember, the same wherever they are drawn. */
    fun kept(key: Any): KeptLayer = kept[key] ?: KeptLayer(key, holder).also { kept = kept + (key to it) }

    /** A part of the layer [key] is drawn from now on. */
    fun drawn(key: Any) {
        partsDrawn = partsDrawn + (key to partsDrawn.getOrDefault(key, 0) + 1)
    }

    /**
     * A part of the layer [key] is no longer drawn. The layer the card shows has only been folded
     * away or goes on beside the map. Any other has left once none of its parts is there any more,
     * and begins anew should it come back.
     */
    fun drawnNoMore(key: Any) {
        val left = partsDrawn.getOrDefault(key, 1) - 1
        partsDrawn = if (left > 0) partsDrawn + (key to left) else partsDrawn - key
        if (left > 0 || key == this.key) return
        kept[key]?.forget()
        kept = kept - key
    }
}

/** The one memory of a card, for both places it can be drawn at. */
@Composable
internal fun rememberLayerMemory(): LayerMemory {
    val holder = rememberSaveableStateHolder()
    return remember(holder) { LayerMemory(holder) }
}

/**
 * How tall the header is, and how tall the header of the layer before this one was. Headers
 * differ from layer to layer, and the new one takes its room at once; with these two heights the
 * body that is leaving can stay where it was instead of jumping by the difference while it fades.
 * Written while composing, as [LayerMemory] is.
 */
internal class HeaderHeights {
    private var key: Any? = null
    private var now by mutableFloatStateOf(0f)
    private var before by mutableFloatStateOf(0f)

    /** A new layer is showing: what was measured so far belongs to the one that leaves. */
    fun show(key: Any) {
        if (this.key == key) return
        this.key = key
        before = now
    }

    fun measured(px: Float) {
        now = px
    }

    /** How far a body laid out under the new header moves to sit where it sat under the old one. */
    val leavingShift: Float get() = if (before > 0f && now > 0f) before - now else 0f
}

internal fun Modifier.stayingUnder(heights: HeaderHeights, leaving: Boolean): Modifier =
    if (leaving) graphicsLayer { translationY = heights.leavingShift } else this

/**
 * Draws one part of the card and, while [layerKey] changes, the same part of the layer that is
 * leaving; [part] is told which of the two it draws. The switch jumps to the new layer's size
 * instead of growing into it, but only in the frame after the change. Whoever needs the size that
 * belongs to one layer measures inside [part].
 */
@Composable
internal fun LayerSwitch(
    layerKey: Any,
    memory: LayerMemory,
    current: SheetLayer,
    modifier: Modifier = Modifier,
    part: @Composable (SheetLayer, leaving: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    // Read as state inside, so the layer on screen is always the newest one, also in the middle
    // of a change, when the animation still holds the content it was given at its start.
    val latest by rememberUpdatedState(current)
    val latestKey by rememberUpdatedState(layerKey)
    AnimatedContent(
        targetState = layerKey,
        modifier = modifier,
        transitionSpec = {
            Motion.layerChange(density, memory.forward) using SizeTransform(clip = false) { _, _ -> snap() }
        },
        label = "sheet layer",
    ) { key ->
        KeptPart(memory, key, latest) { part(it, key != latestKey) }
    }
}
