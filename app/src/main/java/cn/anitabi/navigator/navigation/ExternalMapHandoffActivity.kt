package cn.anitabi.navigator.navigation

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.InkProgress
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The short stop between this app and a map app. The floating window, the notification and the
 * navigation page all come here: a page in front may open another app and can ask a question, which
 * a service in the background may not.
 */
class ExternalMapHandoffActivity : ComponentActivity() {
    private val viewModel: HandoffViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.begin(HandoffRequest.from(intent))
        val appearance = AppSettingsStore(this).appearance()
        setContent {
            AnitabiTheme(appearance = appearance) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                LaunchedEffect(state) { follow(state) }
                HandoffPage(
                    state = state,
                    onConfirm = viewModel::confirm,
                    onRetry = viewModel::retry,
                    onOpenApp = ::finishInApp,
                    onClose = ::finish,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appPagesOnScreen.update { it + 1 }
    }

    override fun onStop() {
        appPagesOnScreen.update { it - 1 }
        super.onStop()
    }

    /** Another button was used while this page was still open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.begin(HandoffRequest.from(intent), isNew = true)
    }

    private fun follow(state: HandoffUiState) {
        when (state) {
            is HandoffUiState.Open -> {
                if (openInExternalMap(this, state.app, state.url)) finish() else viewModel.fail(ExternalMapCopy.failed(state.app))
            }
            is HandoffUiState.Done -> if (state.isTripOver) finishInApp() else finish()
            else -> Unit
        }
    }

    private fun finishInApp() {
        startActivity(openAppIntent(this))
        finish()
    }

    companion object {
        internal fun intent(context: Context, mode: HandoffMode, tourId: String, legIndex: Int? = null): Intent =
            HandoffRequest(mode, tourId, legIndex).writeTo(Intent(context, ExternalMapHandoffActivity::class.java))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

internal sealed interface HandoffUiState {
    data object Working : HandoffUiState
    data object AskAboutEarlyArrival : HandoffUiState
    data object AskAboutEnding : HandoffUiState
    data class Failed(val message: String) : HandoffUiState
    data class Open(val app: ExternalMapApp, val url: String) : HandoffUiState
    /** After the last stop the window and the notification are gone, so the app shows how the trip ended. */
    data class Done(val isTripOver: Boolean) : HandoffUiState
}

/** Outlives a rotation, so a step that is already on its way is not asked for twice. */
internal class HandoffViewModel(application: Application) : AndroidViewModel(application) {
    private val mutableState = MutableStateFlow<HandoffUiState>(HandoffUiState.Working)
    val state: StateFlow<HandoffUiState> = mutableState.asStateFlow()
    private var request: HandoffRequest? = null

    fun begin(newRequest: HandoffRequest, isNew: Boolean = false) {
        if (request != null && !isNew) return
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
        viewModelScope.launch {
            val result = withTimeoutOrNull(ANSWER_TIMEOUT_MILLIS) { ask(sent) }
            if (request != sent) return@launch
            // The step is done and saved by now; trying again only means opening the map again.
            if (result is HandoffResult.Open) request = HandoffRequest(HandoffMode.OPEN, sent.tourId, legIndex = null)
            mutableState.value = when (result) {
                HandoffResult.Done -> HandoffUiState.Done(isTripOver = sent.mode == HandoffMode.NEXT)
                HandoffResult.AskAboutEarlyArrival -> HandoffUiState.AskAboutEarlyArrival
                is HandoffResult.Open -> HandoffUiState.Open(result.app, result.url)
                is HandoffResult.Failed -> HandoffUiState.Failed(result.message)
                null -> HandoffUiState.Failed(ExternalMapCopy.NO_ANSWER)
            }
        }
    }

    private suspend fun ask(sent: HandoffRequest): HandoffResult = suspendCancellableCoroutine { continuation ->
        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (continuation.isActive) {
                    continuation.resume(HandoffReply.read(resultCode, resultData, ExternalMapCopy.NO_ANSWER))
                }
            }
        }
        val context = getApplication<Application>()
        val intent = sent.writeTo(
            ExternalNavigationService.intent(context, ExternalNavigationService.ACTION_HAND_OFF, sent.tourId),
        ).putExtra(NavigationService.EXTRA_RESULT_RECEIVER, receiver)
        try {
            context.startService(intent)
        } catch (_: RuntimeException) {
            if (continuation.isActive) continuation.resume(HandoffResult.Failed(ExternalMapCopy.REOPEN_APP))
        }
    }

    private companion object {
        const val ANSWER_TIMEOUT_MILLIS = 10_000L
    }
}

@Composable
private fun HandoffPage(
    state: HandoffUiState,
    onConfirm: () -> Unit,
    onRetry: () -> Unit,
    onOpenApp: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state is HandoffUiState.Working) {
                Text(ExternalMapCopy.WORKING, style = MaterialTheme.typography.bodyLarge, color = LocalAppColors.current.inkMuted)
                InkProgress(Modifier.width(WORKING_LINE_WIDTH))
            }
        }
    }
    when (state) {
        HandoffUiState.AskAboutEarlyArrival -> HandoffDialog(
            title = ExternalMapCopy.EARLY_TITLE,
            body = ExternalMapCopy.EARLY_BODY,
            confirm = ExternalMapCopy.CONFIRM_ARRIVAL,
            dismiss = CommonCopy.CANCEL,
            onConfirm = onConfirm,
            onClose = onClose,
        )
        HandoffUiState.AskAboutEnding -> HandoffDialog(
            title = ExternalMapCopy.END_TITLE,
            body = ExternalMapCopy.END_BODY,
            confirm = ExternalMapCopy.END_TRIP,
            dismiss = ExternalMapCopy.KEEP_GOING,
            onConfirm = onConfirm,
            onClose = onClose,
        )
        is HandoffUiState.Failed -> HandoffDialog(
            title = ExternalMapCopy.FAILED_TITLE,
            body = state.message,
            confirm = CommonCopy.RETRY,
            dismiss = ExternalMapCopy.BACK_TO_APP,
            onConfirm = onRetry,
            onDismiss = onOpenApp,
            onClose = onClose,
        )
        is HandoffUiState.Open, HandoffUiState.Working, is HandoffUiState.Done -> Unit
    }
}

@Composable
private fun HandoffDialog(
    title: String,
    body: String,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    onDismiss: () -> Unit = onClose,
) = InkDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(body) },
    confirmButton = { DialogAction(confirm, onConfirm, Modifier.testTag("handoff-confirm"), primary = true) },
    dismissButton = { DialogAction(dismiss, onDismiss) },
)

/** The line that moves under "正在打开" while the map app is being called. */
private val WORKING_LINE_WIDTH = 120.dp
