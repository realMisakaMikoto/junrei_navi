package cn.anitabi.navigator.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/** How long a row says that it is working when the answer is there at once, as it is without a network. */
private const val LEAST_MILLIS = 600L

/**
 * Keeps an answer back for a moment after a tap. A second try that fails like the first would
 * otherwise change nothing on the screen, and the tap would look as if nobody had noticed it.
 */
@Stable
internal class AnswerPause {
    var isHeldBack by mutableStateOf(false)
        private set

    fun holdBack() {
        isHeldBack = true
    }

    fun release() {
        isHeldBack = false
    }
}

@Composable
internal fun rememberAnswerPause(): AnswerPause {
    val pause = remember { AnswerPause() }
    LaunchedEffect(pause.isHeldBack) {
        if (pause.isHeldBack) {
            delay(LEAST_MILLIS)
            pause.release()
        }
    }
    return pause
}
