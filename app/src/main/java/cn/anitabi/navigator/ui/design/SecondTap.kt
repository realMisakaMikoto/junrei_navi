package cn.anitabi.navigator.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** The second of two quick taps comes sooner than this, and nobody reads new words and taps on them faster. */
internal const val SECOND_TAP_MILLIS = 500L

/** Two taps no further apart than this are meant for the same spot. */
private val SAME_SPOT = 48.dp

/**
 * Whether a button that now stands for [meaning] has done so for long enough that a tap is meant
 * for it. The second tap of two would otherwise undo what the first one has just done. A button that
 * [comesWithPage] waits from the start: the tap that opened its page may have been the first of two.
 */
@Composable
internal fun hasSettledOn(meaning: Any, comesWithPage: Boolean = false): Boolean {
    var settled by remember { mutableStateOf(meaning.takeUnless { comesWithPage }) }
    LaunchedEffect(meaning) {
        if (settled != meaning) delay(SECOND_TAP_MILLIS)
        settled = meaning
    }
    return settled == meaning
}

/**
 * Lets no tap through to what has just come up under the finger. The buttons of a card lie where the
 * last rows of the one before it were, and the second of two taps on such a row would press them.
 */
@Composable
internal fun Modifier.takingNoTapAtFirst(): Modifier {
    if (hasSettledOn(Unit, comesWithPage = true)) return this
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach(PointerInputChange::consume)
        }
    }
}

/**
 * Lets no second tap of two through to the [layer] that the first one has opened. It would press
 * what has just come to lie under the finger, as the picture of a place whose row was tapped twice.
 * Any other tap is meant, however soon it comes.
 */
internal fun Modifier.takingNoSecondTapOn(layer: Any): Modifier = this then SecondTapElement(layer)

private data class SecondTapElement(val layer: Any) : ModifierNodeElement<SecondTapNode>() {
    override fun create() = SecondTapNode(layer)

    override fun update(node: SecondTapNode) {
        node.layer = layer
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "takingNoSecondTapOn"
        value = layer
    }
}

private class SecondTapNode(var layer: Any) : Modifier.Node(), PointerInputModifierNode {
    private var first: Touch? = null
    private var isSecondTap = false

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        // The card can move between two taps, so what counts is the spot in the window.
        val down = pointerEvent.changes.takeIf { changes -> changes.none { it.previousPressed } }?.firstOrNull { it.pressed }
        if (down != null) begin(Touch(requireLayoutCoordinates().localToWindow(down.position), down.uptimeMillis, layer))
        if (isSecondTap) pointerEvent.changes.forEach(PointerInputChange::consume)
    }

    private fun begin(touch: Touch) {
        isSecondTap = first?.let { touch.isSecondTapOf(it, with(requireDensity()) { SAME_SPOT.toPx() }) } == true
        if (!isSecondTap) first = touch
    }

    override fun onCancelPointerInput() {
        isSecondTap = false
    }
}

/** A finger put down: where in the window, when, and on which layer. */
internal data class Touch(val spot: Offset, val atMillis: Long, val layer: Any)

/** Whether this follows [first] so soon and so close by that it is the second of two taps, while another layer has come up. */
internal fun Touch.isSecondTapOf(first: Touch, sameSpot: Float): Boolean =
    layer != first.layer && atMillis - first.atMillis < SECOND_TAP_MILLIS && (spot - first.spot).getDistance() <= sameSpot
