package cn.anitabi.navigator.navigation

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.R
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Offers a way back into an unfinished trip after a reboot. Since Android 15 the same broadcast
 * also arrives when a force-stopped app is opened again, so this can run beside the app's own
 * recovery: it never chooses the active trip, and says nothing once that trip is running.
 */
class NavigationRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                offerWayBack(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        internal const val RESTORE_NOTIFICATION_ID = 2002

        /** Removes the way back once the trip is under way again. */
        internal fun cancelRestoreEntry(context: Context) =
            notificationManager(context).cancel(RESTORE_NOTIFICATION_ID)

        private const val RESTORE_REQUEST_CODE = 2002

        /**
         * Puts up a notification that leads back into the trip under way, if there is one and
         * nothing guides it: after a reboot, and when Android ended the app and could not let its
         * service go on.
         */
        internal suspend fun offerWayBack(context: Context) {
            val application = context.applicationContext as? AnitabiApplication ?: return
            val storedTourId = ActiveNavigationStore.get(context)
            val saved = try {
                loadNavigationRecoveryCandidate(storedTourId, application.container.tourRepository)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                return
            }
            when (navigationBootRestoreAction(saved)) {
                NavigationBootRestoreAction.CLEAR_STALE_POINTER -> {
                    if (storedTourId != null) {
                        ActiveNavigationStore.replaceIfCurrent(context, storedTourId, null)
                    }
                    return
                }
                NavigationBootRestoreAction.IGNORE -> return
                NavigationBootRestoreAction.SHOW_RESTORE_ENTRY -> Unit
            }
            if (NavigationRuntime.state.value.isInHand || ActiveNavigationStore.get(context) != storedTourId) return
            if (!NavigationControlAvailability.notificationsVisible(context)) return
            notificationManager(context).notify(RESTORE_NOTIFICATION_ID, wayBack(context))
        }

        private fun wayBack(context: Context) = NotificationCompat.Builder(context, NavigationService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_navigation_notification)
            .setContentTitle(NavigationCopy.RECOVER_TITLE)
            .setContentText(NavigationMessageCopy.RESTORE)
            .setContentIntent(userVisibleActivityPendingIntent(context, RESTORE_REQUEST_CODE, openAppIntent(context)))
            .setAutoCancel(true)
            .setCategory(navigationNotificationCategory())
            .build()

        private fun notificationManager(context: Context) =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
}
