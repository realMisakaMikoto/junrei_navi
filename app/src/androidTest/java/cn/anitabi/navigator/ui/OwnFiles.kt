package cn.anitabi.navigator.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import cn.anitabi.navigator.security.AppSettingsStore

/** Keeps the settings of a test apart from those of the app on this device; [forget] removes them. */
internal class OwnFiles(base: Context) : ContextWrapper(base) {
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences(nameOf(name), mode)

    companion object {
        fun forget(context: Context) = listOf(AppSettingsStore.PREFERENCES_NAME, AppSettingsStore.LEGACY_PREFERENCES_NAME)
            .forEach { context.deleteSharedPreferences(nameOf(it)) }

        private fun nameOf(name: String) = "own_files_of_a_test_$name"
    }
}
