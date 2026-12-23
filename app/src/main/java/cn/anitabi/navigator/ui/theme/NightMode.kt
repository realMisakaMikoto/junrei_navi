package cn.anitabi.navigator.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import cn.anitabi.navigator.security.AppAppearance

/**
 * Tells the system which appearance the app uses, so that the window it shows before any code of the
 * app runs has it already. Until Android 11 that window can only follow the phone.
 */
internal fun Context.shareAppearance(appearance: AppAppearance) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    getSystemService(UiModeManager::class.java)?.setApplicationNightMode(nightModeOf(appearance))
}

/** For one app [UiModeManager.MODE_NIGHT_AUTO] means: as the phone. */
internal fun nightModeOf(appearance: AppAppearance): Int = when (appearance) {
    AppAppearance.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
    AppAppearance.LIGHT -> UiModeManager.MODE_NIGHT_NO
    AppAppearance.DARK -> UiModeManager.MODE_NIGHT_YES
}
