package cn.anitabi.navigator.navigation

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import cn.anitabi.navigator.MainActivity
import cn.anitabi.navigator.R
import cn.anitabi.navigator.ui.copy.NavigationCopy

private const val REQUEST_APP = 0
private const val REQUEST_STOP = 1
private const val REQUEST_LEAVE_STOP = 2

/**
 * Has [post] show what is new, and leaves alone what is up already: guidance has something to say
 * every second, and mostly it is the same.
 */
internal class NoticeBoard(private val post: (NavigationNotice) -> Unit) {
    /** What the notification says now; null before there was one. */
    var shown: NavigationNotice? = null
        private set

    fun show(notice: NavigationNotice) {
        if (notice == shown) return
        shown = notice
        post(notice)
    }

    /** [notice] came up in another way: with the call that brings a service to the foreground. */
    fun isUp(notice: NavigationNotice) {
        shown = notice
    }
}

/**
 * The notification that says [notice]. It makes no sound, however often it changes. No visibility is
 * set, so a phone that hides private things on its lock screen hides the places of the trip as well.
 */
internal fun navigationNotification(context: Context, notice: NavigationNotice): Notification {
    val openApp = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val builder = NotificationCompat.Builder(context, NavigationService.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_navigation_notification)
        .setContentTitle(notice.title)
        .setContentText(notice.text)
        .setContentIntent(userVisibleActivityPendingIntent(context, REQUEST_APP, openApp))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        // What it says holds until it changes, and "20 分钟前" beside it would make it look old.
        .setShowWhen(false)
        .setCategory(navigationNotificationCategory())
    if (notice.words != null) {
        builder.setStyle(NotificationCompat.BigTextStyle().bigText(listOfNotNull(notice.words, notice.text).joinToString("\n")))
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
    Intent(context, NavigationService::class.java).setAction(action),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)
