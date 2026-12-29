package cn.anitabi.navigator.navigation

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import cn.anitabi.navigator.R
import cn.anitabi.navigator.ui.copy.NavigationCopy
import kotlinx.coroutines.delay

private const val REQUEST_APP = 0
private const val REQUEST_STOP = 1
private const val REQUEST_LEAVE_STOP = 2

/** By then the notification of the foreground call is up, also on a phone that is busy. */
private const val BROUGHT_UP_MILLIS = 1_000L

/**
 * Has [post] show what is new, and leaves alone what is up already: guidance has something to say
 * every second, and mostly it is the same.
 */
internal class NoticeBoard<T : Any>(private val post: (T) -> Unit) {
    /** What the notification says now; null while there is none. */
    var shown: T? = null
        private set

    fun show(notice: T) {
        if (notice == shown) return
        shown = notice
        post(notice)
    }

    /** [notice] came up in another way: with the call that brings a service to the foreground. */
    fun isUp(notice: T) {
        shown = notice
    }

    /**
     * Belongs to [isUp]. Android puts up what a service came to the foreground with on its own time,
     * and that can be over something newer. So whatever is newer than [brought] is shown once more.
     */
    suspend fun uncoverNewer(brought: T) {
        delay(BROUGHT_UP_MILLIS)
        shown?.takeIf { it != brought }?.let(post)
    }

    /** The notification is gone. */
    fun takeDown() {
        shown = null
    }
}

/**
 * The notification that says [notice]. It makes no sound, however often it changes. No visibility is
 * set, so a phone that hides private things on its lock screen hides the places of the trip as well.
 */
internal fun navigationNotification(context: Context, notice: NavigationNotice): Notification {
    val builder = NotificationCompat.Builder(context, NavigationService.CHANNEL_ID)
        .setSmallIcon(notice.glance?.icon ?: R.drawable.ic_navigation_notification)
        .setContentTitle(notice.title)
        .setContentText(notice.closed)
        .setContentIntent(userVisibleActivityPendingIntent(context, REQUEST_APP, openAppIntent(context)))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        // What it says holds until it changes, and "20 分钟前" beside it would make it look old.
        .setShowWhen(false)
        .setCategory(navigationNotificationCategory())
    notice.glance?.let { glance ->
        builder.setRequestPromotedOngoing(true)
            .setShortCriticalText(glance.chip)
            .setContentTitle(glance.action)
            .setContentText(notice.closed ?: glance.detail.takeIf(String::isNotEmpty))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
    }
    val opened = listOfNotNull(notice.glance?.detail?.takeIf { it.isNotBlank() }, notice.opened)
        .flatMap { it.lines() }.distinct().joinToString("\n")
    if (opened.isNotBlank()) {
        builder.setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(notice.openedTitle).bigText(opened))
    }
    if (notice.goOnLabel != null) {
        builder.addAction(0, notice.goOnLabel, servicePendingIntent(context, REQUEST_LEAVE_STOP, NavigationService.ACTION_LEAVE_STOP))
    }
    if (notice.canEnd) {
        builder.addAction(0, NavigationCopy.END_NOW, servicePendingIntent(context, REQUEST_STOP, NavigationService.ACTION_STOP))
    }
    return builder.build()
}

private fun servicePendingIntent(context: Context, requestCode: Int, action: String): PendingIntent = PendingIntent.getService(
    context,
    requestCode,
    Intent(context, NavigationService::class.java).setAction(action).putExtra(NavigationService.EXTRA_FROM_NOTIFICATION, true),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)
