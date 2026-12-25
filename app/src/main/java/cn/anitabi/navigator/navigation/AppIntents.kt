package cn.anitabi.navigator.navigation

import android.content.Context
import android.content.Intent
import cn.anitabi.navigator.MainActivity

private const val EXTRA_FINISHED_TOUR_ID = "finished_tour_id"

/**
 * Brings the app to the front as it was left, or with the end of the trip that has just been finished.
 * It is the intent the home screen starts the app with: a task that begins with any other one gets a
 * second copy of the app on top when the icon is tapped.
 */
internal fun openAppIntent(context: Context, finishedTourId: String? = null): Intent = Intent(context, MainActivity::class.java)
    .setAction(Intent.ACTION_MAIN)
    .addCategory(Intent.CATEGORY_LAUNCHER)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    .putExtra(EXTRA_FINISHED_TOUR_ID, finishedTourId)

/**
 * The trip whose end the app is to show, if it was opened for that. The recent apps start a task with
 * its first intent again, long after that end was shown.
 */
internal val Intent.finishedTourId: String?
    get() = getStringExtra(EXTRA_FINISHED_TOUR_ID)?.takeIf { flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }
