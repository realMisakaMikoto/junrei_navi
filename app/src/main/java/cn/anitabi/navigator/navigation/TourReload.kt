package cn.anitabi.navigator.navigation

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.core.content.ContextCompat
import cn.anitabi.navigator.core.model.TourPlan
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val RELOAD_TIMEOUT_MILLIS = 10_000L

internal enum class TourReloadResult {
    RELOADED,
    SUPERSEDED,
    TIMED_OUT,
    FAILED,
}

/** Whoever saved a change to the running trip, waiting to hear that [NavigationService] goes on with it. */
internal class PendingReload(val tourId: String, private val receiver: ResultReceiver) {
    fun reloaded() = receiver.send(NavigationService.RESULT_RELOADED, Bundle.EMPTY)
    fun superseded() = receiver.send(NavigationService.RESULT_RELOAD_SUPERSEDED, Bundle.EMPTY)
    fun failed() = receiver.send(NavigationService.RESULT_ERROR, Bundle.EMPTY)

    companion object {
        /** Null when nobody waits for an answer. */
        fun from(intent: Intent, tourId: String): PendingReload? = intent.resultReceiver()?.let { PendingReload(tourId, it) }
    }
}

@Suppress("DEPRECATION")
internal fun Intent.resultReceiver(): ResultReceiver? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getParcelableExtra(NavigationService.EXTRA_RESULT_RECEIVER, ResultReceiver::class.java)
} else {
    getParcelableExtra(NavigationService.EXTRA_RESULT_RECEIVER)
}

/** The service that guides [plan]. */
internal fun navigationServiceFor(plan: TourPlan): Class<out Service> =
    if (plan.externalMap == null) NavigationService::class.java else ExternalNavigationService::class.java

/** The foreground service that guides the trip, as the editor of its later places sees it. */
internal class ServiceGuidance(private val context: Context) : RunningGuidance {
    override suspend fun reload(plan: TourPlan): TourReloadResult = withTimeoutOrNull(RELOAD_TIMEOUT_MILLIS) {
        suspendCancellableCoroutine { continuation ->
            fun answer(result: TourReloadResult) {
                if (continuation.isActive) continuation.resume(result)
            }

            val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) = answer(
                    when (resultCode) {
                        NavigationService.RESULT_RELOADED -> TourReloadResult.RELOADED
                        NavigationService.RESULT_RELOAD_SUPERSEDED -> TourReloadResult.SUPERSEDED
                        else -> TourReloadResult.FAILED
                    },
                )
            }
            val isExternal = plan.externalMap != null
            val intent = Intent(context, navigationServiceFor(plan))
                .setAction(if (isExternal) ExternalNavigationService.ACTION_RELOAD else NavigationService.ACTION_RELOAD_TOUR)
                .putExtra(NavigationService.EXTRA_TOUR_ID, plan.id)
                .putExtra(NavigationService.EXTRA_RESULT_RECEIVER, receiver)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: RuntimeException) {
                answer(TourReloadResult.FAILED)
            }
        }
    } ?: TourReloadResult.TIMED_OUT

    override fun activeTourId(): String? = ActiveNavigationStore.get(context)

    override fun stop(plan: TourPlan) {
        context.stopService(Intent(context, navigationServiceFor(plan)))
    }
}
