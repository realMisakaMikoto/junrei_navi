package cn.anitabi.navigator.update

import android.content.Context
import androidx.core.content.edit

/** What the updater remembers between launches. */
internal interface UpdateStore {
    /** The latest installable release GitHub gave, and the ETag it came with. */
    fun latest(): Pair<AppRelease, String?>?

    fun saveLatest(release: AppRelease?, etag: String?)

    /** A release whose APK was broken or not installable, so it is not fetched again by itself. */
    fun rejected(): Rejection?

    fun reject(rejection: Rejection)

    /** A later download of it was good. */
    fun clearRejection()

    /** When the installer was last shown, and for what. A restart in between must not show it again at once. */
    fun lastPrompt(): InstallPrompt?

    fun savePrompt(prompt: InstallPrompt)
}

internal data class Rejection(val sha256: String, val failure: UpdateFailure)

internal data class InstallPrompt(val version: AppVersion, val atMillis: Long)

internal class PreferencesUpdateStore(context: Context, suffix: String = "") : UpdateStore {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME + suffix, Context.MODE_PRIVATE)

    override fun latest(): Pair<AppRelease, String?>? {
        val version = preferences.getString(KEY_VERSION, null)?.let(AppVersion::parse) ?: return null
        val size = preferences.getLong(KEY_SIZE, 0L).takeIf { it in ReleaseRules.MIN_APK_BYTES..ReleaseRules.MAX_APK_BYTES } ?: return null
        val sha256 = preferences.getString(KEY_SHA256, null)?.takeIf { SHA256_HEX.matches(it) } ?: return null
        // The address is never stored: it follows from the version, so it cannot point elsewhere.
        return AppRelease(version, ReleaseRules.apkUrl(version), size, sha256) to preferences.getString(KEY_ETAG, null)
    }

    override fun saveLatest(release: AppRelease?, etag: String?) {
        preferences.edit {
            if (release == null) {
                remove(KEY_VERSION).remove(KEY_SIZE).remove(KEY_SHA256).remove(KEY_ETAG)
            } else {
                putString(KEY_VERSION, release.version.toString()).putLong(KEY_SIZE, release.sizeBytes)
                    .putString(KEY_SHA256, release.sha256).putString(KEY_ETAG, etag)
            }
        }
    }

    override fun rejected(): Rejection? {
        val sha256 = preferences.getString(KEY_REJECTED, null) ?: return null
        val failure = UpdateFailure.entries.firstOrNull { it.name == preferences.getString(KEY_REJECTED_FAILURE, null) }
        return Rejection(sha256, failure ?: UpdateFailure.NOT_INSTALLABLE)
    }

    override fun reject(rejection: Rejection) {
        preferences.edit { putString(KEY_REJECTED, rejection.sha256).putString(KEY_REJECTED_FAILURE, rejection.failure.name) }
    }

    override fun clearRejection() {
        preferences.edit { remove(KEY_REJECTED).remove(KEY_REJECTED_FAILURE) }
    }

    override fun lastPrompt(): InstallPrompt? {
        val version = preferences.getString(KEY_PROMPTED_VERSION, null)?.let(AppVersion::parse) ?: return null
        return InstallPrompt(version, preferences.getLong(KEY_PROMPTED_AT, 0L))
    }

    override fun savePrompt(prompt: InstallPrompt) {
        preferences.edit { putString(KEY_PROMPTED_VERSION, prompt.version.toString()).putLong(KEY_PROMPTED_AT, prompt.atMillis) }
    }

    private companion object {
        const val PREFERENCES_NAME = "app_update"
        const val KEY_VERSION = "latest_version"
        const val KEY_SIZE = "latest_size"
        const val KEY_SHA256 = "latest_sha256"
        const val KEY_ETAG = "latest_etag"
        const val KEY_REJECTED = "rejected_sha256"
        const val KEY_REJECTED_FAILURE = "rejected_failure"
        const val KEY_PROMPTED_VERSION = "prompted_version"
        const val KEY_PROMPTED_AT = "prompted_at"
        val SHA256_HEX = Regex("[0-9a-f]{64}")
    }
}
