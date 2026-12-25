package cn.anitabi.navigator.navigation

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import cn.anitabi.navigator.core.model.ExternalMapApp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * How many of this app's own pages are on screen with something to see. The floating window belongs over
 * map apps: here it would cover the map, the same buttons on the card, and the questions of the handoff page.
 */
internal val appPagesOnScreen = MutableStateFlow(0)

/** Each trip in a map app the user ends, for a page of it that is still open and has nothing left to show. */
internal val endedExternalTrips = MutableSharedFlow<String>(extraBufferCapacity = 1)

/** What the handoff page asks of [ExternalNavigationService]. A null leg means whichever is current. */
internal data class HandoffRequest(
    val mode: HandoffMode,
    val tourId: String?,
    val legIndex: Int?,
    val isEarlyArrivalConfirmed: Boolean = false,
) {
    fun writeTo(intent: Intent): Intent = intent
        .putExtra(EXTRA_MODE, mode.name)
        .putExtra(ExternalNavigationService.EXTRA_TOUR_ID, tourId)
        .putExtra(EXTRA_LEG_INDEX, legIndex ?: NO_LEG)
        .putExtra(EXTRA_EARLY_ARRIVAL_CONFIRMED, isEarlyArrivalConfirmed)

    companion object {
        private const val EXTRA_MODE = "handoff_mode"
        private const val EXTRA_LEG_INDEX = "leg_index"
        private const val EXTRA_EARLY_ARRIVAL_CONFIRMED = "early_arrival_confirmed"
        private const val NO_LEG = -1

        fun from(intent: Intent): HandoffRequest = HandoffRequest(
            mode = HandoffMode.valueOf(requireNotNull(intent.getStringExtra(EXTRA_MODE))),
            tourId = intent.getStringExtra(ExternalNavigationService.EXTRA_TOUR_ID),
            legIndex = intent.getIntExtra(EXTRA_LEG_INDEX, NO_LEG).takeIf { it != NO_LEG },
            isEarlyArrivalConfirmed = intent.getBooleanExtra(EXTRA_EARLY_ARRIVAL_CONFIRMED, false),
        )
    }
}

/** What [ExternalNavigationService] answers. */
internal sealed interface HandoffResult {
    data class Open(val app: ExternalMapApp, val url: String) : HandoffResult
    data class Failed(val message: String) : HandoffResult
    data object AskAboutEarlyArrival : HandoffResult

    /** [isTripOver] after the last stop: the window and the notification are gone by then. */
    data class Done(val isTripOver: Boolean) : HandoffResult
}

/** Sends the answer to whoever started the service, if they asked for one. */
internal class HandoffReply(private val receiver: ResultReceiver) {
    fun open(app: ExternalMapApp, url: String) = receiver.send(
        RESULT_OPEN,
        Bundle().apply {
            putString(EXTRA_APP, app.name)
            putString(EXTRA_URL, url)
        },
    )

    fun done(isTripOver: Boolean) = receiver.send(if (isTripOver) RESULT_TRIP_OVER else RESULT_DONE, Bundle.EMPTY)

    fun askAboutEarlyArrival() = receiver.send(RESULT_ASK_ABOUT_EARLY_ARRIVAL, Bundle.EMPTY)

    /** The trip runs again with what was saved, as [NavigationService] answers for its own trips. */
    fun reloaded() = receiver.send(NavigationService.RESULT_RELOADED, Bundle.EMPTY)

    fun failed(message: String) = receiver.send(
        NavigationService.RESULT_ERROR,
        Bundle().apply { putString(NavigationService.EXTRA_RESULT_MESSAGE, message) },
    )

    companion object {
        private const val RESULT_OPEN = 1
        private const val RESULT_DONE = 2
        private const val RESULT_ASK_ABOUT_EARLY_ARRIVAL = 3
        private const val RESULT_TRIP_OVER = 4
        private const val EXTRA_APP = "app"
        private const val EXTRA_URL = "url"

        @Suppress("DEPRECATION")
        fun from(intent: Intent?): HandoffReply? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(NavigationService.EXTRA_RESULT_RECEIVER, ResultReceiver::class.java)
        } else {
            intent?.getParcelableExtra(NavigationService.EXTRA_RESULT_RECEIVER)
        }?.let(::HandoffReply)

        fun read(code: Int, data: Bundle?, unknownMessage: String): HandoffResult = when (code) {
            RESULT_DONE -> HandoffResult.Done(isTripOver = false)
            RESULT_TRIP_OVER -> HandoffResult.Done(isTripOver = true)
            RESULT_ASK_ABOUT_EARLY_ARRIVAL -> HandoffResult.AskAboutEarlyArrival
            RESULT_OPEN -> {
                val app = data?.getString(EXTRA_APP)?.let(ExternalMapApp::valueOf)
                val url = data?.getString(EXTRA_URL)
                if (app == null || url == null) HandoffResult.Failed(unknownMessage) else HandoffResult.Open(app, url)
            }
            else -> HandoffResult.Failed(data?.getString(NavigationService.EXTRA_RESULT_MESSAGE) ?: unknownMessage)
        }
    }
}
