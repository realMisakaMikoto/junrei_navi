package cn.anitabi.navigator.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/** The second of two quick taps comes sooner than this, and nobody reads new words and taps on them faster. */
private const val SECOND_TAP_MILLIS = 500L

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
