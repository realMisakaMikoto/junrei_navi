package cn.anitabi.navigator.ui.trips

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Takes a saved trip from its page to the planner, which [open] shows for a draft. Whatever keeps a
 * draft from being made of the trip is told on its page, which then stays. The page still takes taps
 * while it gives way to another one, so only a page that [isOnTop] is listened to, one tap at a time.
 */
@Stable
internal class PlanOpening(
    private val scope: CoroutineScope,
    private val isOnTop: () -> Boolean,
    private val open: (draftId: String) -> Unit,
) {
    var failure by mutableStateOf<String?>(null)
        private set
    private var opening: Job? = null

    fun start(prepare: suspend () -> String?) {
        if (opening?.isActive == true || !isOnTop()) return
        failure = null
        opening = scope.launch {
            val draftId = try {
                prepare()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!isOnTop()) return@launch
            if (draftId == null) failure = SavedTripCopy.CANNOT_PLAN else open(draftId)
        }
    }
}

@Composable
internal fun rememberPlanOpening(isOnTop: () -> Boolean, open: (draftId: String) -> Unit): PlanOpening {
    val scope = rememberCoroutineScope()
    return remember { PlanOpening(scope, isOnTop, open) }
}
