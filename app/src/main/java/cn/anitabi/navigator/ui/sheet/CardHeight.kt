package cn.anitabi.navigator.ui.sheet

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.design.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A movement ends once it is this close, in pixels. The camera waits for the card to stand still,
 * and nobody sees the last fractions of a pixel it would wait for.
 */
private const val CLOSE_ENOUGH_PX = 0.5f

/** How tall the card was when it last stood still, and the layer it stood still for. */
internal data class CardRest(val height: Float = 0f, val layerKey: Any? = null)

/**
 * How tall the bottom card is right now, in pixels. A finger and an animation both change it, and
 * the one that came last has it: a finger stops a card on its way, and letting go sends it on.
 */
@Stable
internal class CardHeight(initialPx: Float, private val scope: CoroutineScope) {
    var px by mutableFloatStateOf(initialPx)
        private set

    /** Height and layer always change together, and only once the card has stopped: the map waits for both. */
    var rest by mutableStateOf(CardRest())
        private set

    /** A finger has moved the card and has not let go of it. */
    var isHeld by mutableStateOf(false)
        private set

    /** Where the finger that holds the card took hold of it, or where the card is while none does. */
    val heldFrom: Float get() = if (isHeld) takenAt else px

    private var takenAt = initialPx
    private var goal: CardRest? = null
    private var movement: Job? = null

    /** Follows a finger to [height]. It counts at once, so steps that come close together add up. */
    fun dragTo(height: Float) {
        stopMoving()
        if (!isHeld) takenAt = px
        isHeld = true
        px = height
    }

    /** The finger is gone and the card goes on to [height]. */
    fun letGo(height: Float, layerKey: Any) {
        isHeld = false
        moveTo(height, layerKey)
    }

    /** Goes to [height] for the layer [layerKey]. A card that is on its way there already just goes on. */
    fun moveTo(height: Float, layerKey: Any) {
        val next = CardRest(height, layerKey)
        if (goal == next && movement?.isActive == true) return
        stopMoving()
        if (px == 0f) {
            // Nothing was shown so far: the card is simply there instead of rising from the edge.
            px = height
            rest = next
            return
        }
        goal = next
        movement = scope.launch {
            animate(px, height, animationSpec = Motion.spatial(CLOSE_ENOUGH_PX)) { value, _ -> px = value }
            rest = next
        }
    }

    private fun stopMoving() {
        movement?.cancel()
        movement = null
        goal = null
    }
}
