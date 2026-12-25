package cn.anitabi.navigator.security

import android.content.SharedPreferences

/**
 * Writes one setting before it returns. False when the phone could not write it, and then the setting
 * is what it was: Android takes a change into memory even when the file could not be written, so the
 * app would go on with it until it ends, and the next write that works would store it after all.
 */
internal fun SharedPreferences.writeNow(key: String, value: Boolean): Boolean = writeOrPutBack(key, value)

/** The same for a text; null takes the setting away. */
internal fun SharedPreferences.writeNow(key: String, value: String?): Boolean = writeOrPutBack(key, value)

/**
 * A consent, stored before it returns; false when it could not be. One that is taken back ends all the
 * same: the app goes by it until it ends, and the next write that works stores it. One that is given
 * counts only when it was stored.
 */
internal fun SharedPreferences.writeConsent(key: String, isGiven: Boolean): Boolean =
    if (isGiven) writeNow(key, true) else edit().putBoolean(key, false).commit()

private fun SharedPreferences.writeOrPutBack(key: String, value: Any?): Boolean {
    val before = all[key]
    if (edit().put(key, value).commit()) return true
    edit().put(key, before).apply()
    return false
}

private fun SharedPreferences.Editor.put(key: String, value: Any?): SharedPreferences.Editor = when (value) {
    null -> remove(key)
    is Boolean -> putBoolean(key, value)
    is String -> putString(key, value)
    else -> error("A setting is a switch or a text")
}
