package cn.anitabi.navigator.ui.discovery

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import cn.anitabi.navigator.data.images.ImageFailure
import cn.anitabi.navigator.data.images.retryDelayMillis

/** More than anyone scrolls past before the first of them may be asked for again. */
private const val CAPACITY = 256

/** Why a picture could not be shown, how often in a row it failed, and when it may be asked for again. */
internal data class PictureFailure(val kind: ImageFailure, val attempts: Int, val retryAt: Long)

/**
 * The pictures that failed lately, one memory for every list and card. A row that scrolls back
 * into view shows its failure at once instead of asking the server again, a picture on screen is
 * asked for again by itself when its wait is over, and one tap brings back everything that a lost
 * connection took away.
 */
@Stable
internal class PictureFailures(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var failures by mutableStateOf(emptyMap<String, PictureFailure>())

    operator fun get(request: String): PictureFailure? = failures[request]

    /** How long [request] is still left alone; nothing for one that did not fail. */
    fun waitMillis(request: String): Long = failures[request]?.let { (it.retryAt - now()).coerceAtLeast(0) } ?: 0

    fun failed(request: String, kind: ImageFailure) {
        val attempts = (failures[request]?.attempts ?: 0) + 1
        val others = failures - request
        // The newest goes last, so what is forgotten first is what failed longest ago.
        failures = (if (others.size < CAPACITY) others else others - others.keys.first()) +
            (request to PictureFailure(kind, attempts, now() + retryDelayMillis(kind, attempts)))
    }

    /** One that comes through after the connection failed it shows that the others need not wait any longer. */
    fun arrived(request: String) {
        val failure = failures[request] ?: return
        if (failure.kind == ImageFailure.NETWORK) askAgain(request) else failures = failures - request
    }

    /** Somebody wants [request] now, and with it whatever else the connection failed. */
    fun askAgain(request: String) {
        failures = failures.filter { (other, failure) -> other != request && failure.kind != ImageFailure.NETWORK }
    }
}

/** The one memory the app has; a test may bring its own. */
internal val LocalPictureFailures = staticCompositionLocalOf { PictureFailures() }
