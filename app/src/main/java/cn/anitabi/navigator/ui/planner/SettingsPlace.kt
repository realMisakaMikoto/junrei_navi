package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Longer than the card takes to change its layer. */
private const val LAYER_CHANGE_MILLIS = 800L

/**
 * Where the settings list stood when an option page was opened, so that coming back finds the row
 * that was tapped where it was. The scroll state alone is not enough: while the card changes its
 * layer the list has more room for a moment, and one at its end slides back by that much for good.
 */
@Stable
internal class SettingsPlace(val scroll: ScrollState) {
    private var left = 0

    fun leave() {
        left = scroll.value
    }

    /** Keeps the list at its old place until the card has its room again. */
    suspend fun comeBack() {
        val place = left
        left = 0
        if (place == 0) return
        withTimeoutOrNull(LAYER_CHANGE_MILLIS) {
            snapshotFlow { scroll.maxValue }.collect { if (scroll.value != place) scroll.scrollTo(place) }
        }
    }
}
