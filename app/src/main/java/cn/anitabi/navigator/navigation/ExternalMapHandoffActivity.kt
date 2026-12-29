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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.InkProgress
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.theme.SystemBars
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The short stop between this app and a map app. The floating window, the notification and the
 * navigation page all come here: a page in front may open another app and can ask a question, which
 * a service in the background may not. It is see-through, so the map stays where it is while a step
 * goes its quick way.
 */
class ExternalMapHandoffActivity : ComponentActivity() {
    private val viewModel: HandoffViewModel by viewModels()
    private val conversation get() = viewModel.conversation

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        conversation.begin(HandoffRequest.from(intent))
        val appearance = AppSettingsStore(this).appearance()
        setContent {
            AnitabiTheme(appearance = appearance) {
                SystemBars(LocalAppColors.current.isDark)
                val state by conversation.state.collectAsStateWithLifecycle()
                LaunchedEffect(state) { follow(state) }
                (state as? HandoffUiState.Choose)?.let { asking ->
                    HideFloatingWindow()
                    SelectMap(asking.target, asking.attempt, ::finish, conversation::choose)
                }
                HandoffPage(
                    state = state,
                    onConfirm = conversation::confirm,
                    onRetry = conversation::retry,
                    onOpenApp = { finishInApp(finishedTourId = null) },
                    onClose = ::finish,
                )
            }
        }
    }

    /** Another button was used while this page was still open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        conversation.begin(HandoffRequest.from(intent), isNew = true)
    }

    private fun follow(state: HandoffUiState) {
        when (state) {
            is HandoffUiState.Open -> {
                if (launchChoice(state.target, state.choice)) finish() else conversation.mapMissing()
            }
            is HandoffUiState.Done -> if (state.isTripOver) finishInApp(conversation.tourId) else finish()
            else -> Unit
        }
    }

    private fun finishInApp(finishedTourId: String?) {
        startActivity(openAppIntent(this, finishedTourId))
        finish()
    }

    companion object {
        /**
         * The user does not leave the map app for this page, which closes again at once. A map app
         * that takes it for leaving would shrink its guidance to a small picture.
         */
        internal fun intent(context: Context, mode: HandoffMode, tourId: String, legIndex: Int? = null): Intent =
            HandoffRequest(mode, tourId, legIndex).writeTo(Intent(context, ExternalMapHandoffActivity::class.java))
                // A button that is still on screen does what it says, also when the next step is offered already.
                .setAction(mode.name)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_NO_USER_ACTION or Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
    }
}

/** Outlives a rotation, so a step that is already on its way is not asked for twice. */
internal class HandoffViewModel(application: Application) : AndroidViewModel(application) {
    val conversation = HandoffConversation(viewModelScope, ::ask)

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
}

/** What there is to see over the map: a question, what went wrong, or a word when a step takes its time. */
@Composable
internal fun HandoffPage(
    state: HandoffUiState,
    onConfirm: () -> Unit,
    onRetry: () -> Unit,
    onOpenApp: () -> Unit,
    onClose: () -> Unit,
) {
    when (state) {
        HandoffUiState.Working -> SlowStepNote()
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
        is HandoffUiState.Choose, is HandoffUiState.Open, is HandoffUiState.Done -> Unit
    }
}

@Composable
private fun SlowStepNote() {
    var isSlow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW_STEP_MILLIS)
        isSlow = true
    }
    if (!isSlow) return
    HideFloatingWindow()
    val c = LocalAppColors.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(shape = Shapes.card, color = c.surface, contentColor = c.ink, border = BorderStroke(1.dp, c.hairline)) {
            Column(
                Modifier.padding(horizontal = Space.xxl, vertical = Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(ExternalMapCopy.WORKING, style = MaterialTheme.typography.bodyLarge)
                InkProgress(Modifier.width(SLOW_STEP_LINE_WIDTH))
            }
        }
    }
}

/** The floating window would lie on what this page shows. It is back as soon as there is nothing left to see. */
@Composable
private fun HideFloatingWindow() = LifecycleStartEffect(Unit) {
    appPagesOnScreen.update { it + 1 }
    onStopOrDispose { appPagesOnScreen.update { it - 1 } }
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
) {
    HideFloatingWindow()
    InkDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { DialogAction(confirm, onConfirm, Modifier.testTag("handoff-confirm"), primary = true) },
        dismissButton = { DialogAction(dismiss, onDismiss) },
    )
}

/** A step is done sooner than this, as a rule; a word about it would only flash. */
private const val SLOW_STEP_MILLIS = 400L
private val SLOW_STEP_LINE_WIDTH = 120.dp
