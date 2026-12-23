package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface HandoffUiState {
    data object Working : HandoffUiState
    data object AskAboutEarlyArrival : HandoffUiState
    data object AskAboutEnding : HandoffUiState
    data class Failed(val message: String) : HandoffUiState
    data class Open(val app: ExternalMapApp, val url: String) : HandoffUiState

    /** After the last stop nothing is left in the map app, so this app shows how the trip ended. */
    data class Done(val isTripOver: Boolean) : HandoffUiState
}

/**
 * One step of a trip in a map app, from the tap on its button to the answer of the service. [ask]
 * carries a request out and brings that answer.
 */
internal class HandoffConversation(
    private val scope: CoroutineScope,
    private val ask: suspend (HandoffRequest) -> HandoffResult,
) {
    private val mutableState = MutableStateFlow<HandoffUiState>(HandoffUiState.Working)
    val state: StateFlow<HandoffUiState> = mutableState.asStateFlow()
    private var request: HandoffRequest? = null

    /** The trip this is about. */
    val tourId: String? get() = request?.tourId

    /** [isNew] when another button was used while the page was open; without it the page only came back. */
    fun begin(newRequest: HandoffRequest, isNew: Boolean = false) {
        val current = request
        if (current != null && !isNew) return
        // The second tap of two asks for a step already on its way. Asked again, it would be refused.
        if (current != null && newRequest.isSameStepAs(current) && state.value !is HandoffUiState.Failed) return
        request = newRequest
        if (newRequest.mode == HandoffMode.END) {
            mutableState.value = HandoffUiState.AskAboutEnding
        } else {
            send(newRequest)
        }
    }

    /** The user said yes to whichever question is on screen. */
    fun confirm() {
        val confirmed = request?.copy(isEarlyArrivalConfirmed = true) ?: return
        request = confirmed
        send(confirmed)
    }

    fun retry() {
        request?.let(::send)
    }

    fun fail(message: String) {
        mutableState.value = HandoffUiState.Failed(message)
    }

    private fun send(sent: HandoffRequest) {
        mutableState.value = HandoffUiState.Working
        scope.launch {
            val result = withTimeoutOrNull(ANSWER_TIMEOUT_MILLIS) { ask(sent) }
            if (request != sent) return@launch
            // The step is done and saved by now; trying again only means opening the map again.
            if (result is HandoffResult.Open) request = HandoffRequest(HandoffMode.OPEN, sent.tourId, legIndex = null)
            mutableState.value = when (result) {
                is HandoffResult.Done -> HandoffUiState.Done(result.isTripOver)
                HandoffResult.AskAboutEarlyArrival -> HandoffUiState.AskAboutEarlyArrival
                is HandoffResult.Open -> HandoffUiState.Open(result.app, result.url)
                is HandoffResult.Failed -> HandoffUiState.Failed(result.message)
                null -> HandoffUiState.Failed(ExternalMapCopy.NO_ANSWER)
            }
        }
    }

    private companion object {
        const val ANSWER_TIMEOUT_MILLIS = 10_000L
    }
}

private fun HandoffRequest.isSameStepAs(other: HandoffRequest): Boolean =
    copy(isEarlyArrivalConfirmed = other.isEarlyArrivalConfirmed) == other
