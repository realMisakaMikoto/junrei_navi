package cn.anitabi.navigator.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions.Companion.EXTRA_PERMISSIONS
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions.Companion.EXTRA_PERMISSION_GRANT_RESULTS
import androidx.core.app.ActivityOptionsCompat

internal val LOCATION = setOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
internal val ROUGH_LOCATION = setOf(Manifest.permission.ACCESS_COARSE_LOCATION)
internal val NOTIFICATIONS = setOf(Manifest.permission.POST_NOTIFICATIONS)

/** The app with just the permissions the test gives it. */
internal class Allowing(base: Context, private val isAllowed: (String) -> Boolean) : ContextWrapper(base) {
    override fun checkPermission(permission: String, pid: Int, uid: Int): Int = resultOf(isAllowed(permission))
}

/**
 * Stands in for Android: one question is open at a time, and stays open until it is answered.
 * One put meanwhile is answered with nothing at once, as `Activity.requestPermissions` does. A
 * phone that is not able to ask ([canAsk]) has nothing to show the question with.
 */
internal class Questions(private val canAsk: Boolean = true) : ActivityResultRegistryOwner {
    private var open: Int? = null

    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            if (!canAsk) throw ActivityNotFoundException()
            if (open == null) open = requestCode else dispatchResult(requestCode, Activity.RESULT_OK, permissionAnswer(emptyMap()))
        }
    }

    fun answer(data: Intent) {
        val question = checkNotNull(open) { "Nothing was asked" }
        open = null
        activityResultRegistry.dispatchResult(question, Activity.RESULT_OK, data)
    }
}

/** The answer in the form in which the activity passes it on. */
internal fun permissionAnswer(isGranted: Map<String, Boolean>): Intent = Intent()
    .putExtra(EXTRA_PERMISSIONS, isGranted.keys.toTypedArray())
    .putExtra(EXTRA_PERMISSION_GRANT_RESULTS, isGranted.values.map(::resultOf).toIntArray())

private fun resultOf(isGranted: Boolean): Int =
    if (isGranted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
