package cn.anitabi.navigator.navigation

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
    data class Choose(val target: MapTarget, val attempt: Int = 0) : HandoffUiState
    data class Open(val target: MapTarget, val choice: MapChoice) : HandoffUiState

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

    /** The step the last button asked for. */
    private var step: HandoffRequest? = null

    /** What confirming or trying again sends now for that step. */
    private var request: HandoffRequest? = null
    private var selection: MapChoice? = null
    private var attempt = 0
    private var generation = 0

    /** The trip this is about. */
    val tourId: String? get() = step?.tourId

    /** [isNew] when a button was used while the page was open; without it the page only came back. */
    fun begin(newStep: HandoffRequest, isNew: Boolean = false) {
        if (step != null && !isNew) return
        if (newStep == step && isStepOnItsWay()) return
        generation++
        selection = null
        attempt = 0
        step = newStep
        request = newStep
        if (newStep.mode == HandoffMode.END) {
            mutableState.value = HandoffUiState.AskAboutEnding
        } else {
            send(newStep)
        }
    }

    /**
     * The second tap of two asks for a step that is being done or was just done. Asked again, it would be
     * refused. A question on screen is another matter: whoever uses the button again gets a new answer.
     */
    private fun isStepOnItsWay(): Boolean = when (state.value) {
        HandoffUiState.Working, is HandoffUiState.Choose, is HandoffUiState.Open, is HandoffUiState.Done -> true
        HandoffUiState.AskAboutEarlyArrival, HandoffUiState.AskAboutEnding, is HandoffUiState.Failed -> false
    }

    /** The user said yes to whichever question is on screen. */
    fun confirm() {
        val confirmed = request?.copy(isEarlyArrivalConfirmed = true) ?: return
        request = confirmed
        send(confirmed)
    }

    fun choose(choice: MapChoice) {
        val preview = state.value as? HandoffUiState.Choose ?: return
        val approved = request?.copy(approvedTarget = preview.target) ?: return
        selection = choice
        request = approved
        send(approved)
    }

    /** Once approved the service holds this exact leg. Never send NEXT a second time. */
    fun mapMissing() {
        val open = state.value as? HandoffUiState.Open ?: return
        selection = null
        mutableState.value = HandoffUiState.Choose(open.target, ++attempt)
    }

    fun retry() {
        request?.let(::send)
    }

    fun fail(message: String) {
        mutableState.value = HandoffUiState.Failed(message)
    }

    private fun send(sent: HandoffRequest) {
        val id = ++generation
        mutableState.value = HandoffUiState.Working
        scope.launch {
            val result = withTimeoutOrNull(ANSWER_TIMEOUT_MILLIS) { ask(sent) }
            if (id != generation || request != sent) return@launch
            mutableState.value = when (result) {
                is HandoffResult.Done -> HandoffUiState.Done(result.isTripOver)
                HandoffResult.AskAboutEarlyArrival -> HandoffUiState.AskAboutEarlyArrival
                is HandoffResult.Open -> {
                    val chosen = selection
                    if (sent.approvedTarget == null) {
                        request = sent.copy(legIndex = result.legIndex)
                        HandoffUiState.Choose(result.target, attempt)
                    } else if (chosen == null || result.target != sent.approvedTarget) {
                        HandoffUiState.Failed(ExternalMapCopy.CHANGED)
                    } else {
                        request = HandoffRequest(HandoffMode.OPEN, sent.tourId, result.legIndex)
                        HandoffUiState.Open(result.target, chosen)
                    }
                }
                is HandoffResult.Failed -> HandoffUiState.Failed(result.message)
                null -> HandoffUiState.Failed(ExternalMapCopy.NO_ANSWER)
            }
        }
    }

    private companion object {
        const val ANSWER_TIMEOUT_MILLIS = 10_000L
    }
}
