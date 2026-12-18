package cn.anitabi.navigator.ui.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import kotlinx.coroutines.launch

/** How far a button gives way under a finger. */
private const val PRESSED_SCALE = 0.97f

/** How dark the wash of ink gets under a finger, and when only the keyboard or a pointer rests there. */
private const val PRESSED_WASH = 0.08f
private const val RESTING_WASH = 0.05f
private const val WASH_IN_MILLIS = 70
private const val WASH_OUT_MILLIS = 240

/** Gives way a little while a finger rests on it and springs back when the finger leaves. */
@Composable
fun Modifier.pressScale(interactionSource: InteractionSource, pressedScale: Float = PRESSED_SCALE): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, Motion.control(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * What every tappable thing shows under a finger: a faint wash of ink that fades in and out,
 * instead of a ripple spreading from the touch. Keyboard focus and a resting pointer show it too.
 */
internal object QuietIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = QuietIndicationNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = -1
}

private class QuietIndicationNode(
    private val interactionSource: InteractionSource,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val wash = Animatable(0f)
    private var presses = 0
    private var focused = false
    private var hovered = false

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> presses++
                    is PressInteraction.Release, is PressInteraction.Cancel -> presses = (presses - 1).coerceAtLeast(0)
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                    is HoverInteraction.Enter -> hovered = true
                    is HoverInteraction.Exit -> hovered = false
                }
                val target = when {
                    presses > 0 -> PRESSED_WASH
                    focused || hovered -> RESTING_WASH
                    else -> 0f
                }
                launch {
                    wash.animateTo(target, Motion.fade(if (target > wash.value) WASH_IN_MILLIS else WASH_OUT_MILLIS))
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = wash.value
        if (alpha > 0f) drawRect(currentValueOf(LocalAppColors).ink.copy(alpha = alpha))
    }
}
