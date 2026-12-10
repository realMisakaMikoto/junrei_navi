package cn.anitabi.navigator.security

import android.content.Context
import androidx.core.content.edit
import cn.anitabi.navigator.telemetry.TelemetryConsent
import cn.anitabi.navigator.telemetry.TelemetryConsentStore
import java.security.KeyStore

enum class AppAppearance { SYSTEM, LIGHT, DARK }

class AppSettingsStore(context: Context) : TelemetryConsentStore {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    init {
        migrateLegacyRoutingSettings(context)
    }

    fun hasCompletedOnboarding(): Boolean =
        preferences.getBoolean(PREFERENCE_ONBOARDING_COMPLETE, false)

    fun markOnboardingComplete() {
        preferences.edit(commit = true) { putBoolean(PREFERENCE_ONBOARDING_COMPLETE, true) }
    }

    fun appearance(): AppAppearance = AppAppearance.entries.firstOrNull {
        it.name == preferences.getString(PREFERENCE_APPEARANCE, null)
    } ?: AppAppearance.SYSTEM

    fun setAppearance(appearance: AppAppearance) {
        preferences.edit { putString(PREFERENCE_APPEARANCE, appearance.name) }
    }

    fun imageMarkersEnabled(): Boolean = preferences.getBoolean(PREFERENCE_IMAGE_MARKERS, true)

    fun setImageMarkersEnabled(enabled: Boolean) {
        preferences.edit { putBoolean(PREFERENCE_IMAGE_MARKERS, enabled) }
    }

    fun hasCurrentAmapPrivacyConsent(): Boolean =
        preferences.getInt(PREFERENCE_AMAP_PRIVACY_CONSENT_VERSION, 0) == AMAP_PRIVACY_CONSENT_VERSION

    fun setAmapPrivacyConsent(accepted: Boolean) {
        preferences.edit(commit = true) {
            putInt(
                PREFERENCE_AMAP_PRIVACY_CONSENT_VERSION,
                if (accepted) AMAP_PRIVACY_CONSENT_VERSION else 0,
            )
        }
    }

    /** The one-time tip about letting navigation keep running in the background. */
    fun hasSeenBackgroundTip(): Boolean = preferences.getBoolean(PREFERENCE_BACKGROUND_TIP_SEEN, false)

    fun markBackgroundTipSeen() {
        preferences.edit { putBoolean(PREFERENCE_BACKGROUND_TIP_SEEN, true) }
    }

    override fun telemetryConsent(): TelemetryConsent = TelemetryConsent(
        analyticsEnabled = preferences.getBoolean(PREFERENCE_ANALYTICS_CONSENT, false),
        crashlyticsEnabled = preferences.getBoolean(PREFERENCE_CRASHLYTICS_CONSENT, false),
    )

    override fun setAnalyticsConsent(enabled: Boolean) {
        preferences.edit(commit = true) { putBoolean(PREFERENCE_ANALYTICS_CONSENT, enabled) }
    }

    override fun setCrashlyticsConsent(enabled: Boolean) {
        preferences.edit(commit = true) { putBoolean(PREFERENCE_CRASHLYTICS_CONSENT, enabled) }
    }

    private fun migrateLegacyRoutingSettings(context: Context) {
        val legacy = context.getSharedPreferences(LEGACY_PREFERENCES_NAME, Context.MODE_PRIVATE)
        if (!preferences.contains(PREFERENCE_ONBOARDING_COMPLETE) &&
            legacy.getBoolean(LEGACY_ONBOARDING_COMPLETE, false)
        ) {
            preferences.edit(commit = true) { putBoolean(PREFERENCE_ONBOARDING_COMPLETE, true) }
        }
        legacy.edit(commit = true) {
            remove(LEGACY_ORS_KEY)
            remove(LEGACY_ONBOARDING_COMPLETE)
        }
        runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.let { keyStore ->
                if (keyStore.containsAlias(LEGACY_KEY_ALIAS)) keyStore.deleteEntry(LEGACY_KEY_ALIAS)
            }
        }
    }

    companion object {
        internal const val PREFERENCES_NAME = "anitabi_settings_v2"
        internal const val PREFERENCE_ONBOARDING_COMPLETE = "onboarding_complete"
        internal const val PREFERENCE_APPEARANCE = "appearance"
        internal const val PREFERENCE_IMAGE_MARKERS = "image_markers"
        internal const val PREFERENCE_ANALYTICS_CONSENT = "analytics_consent"
        internal const val PREFERENCE_CRASHLYTICS_CONSENT = "crashlytics_consent"
        internal const val PREFERENCE_AMAP_PRIVACY_CONSENT_VERSION = "amap_privacy_consent_version"
        internal const val PREFERENCE_BACKGROUND_TIP_SEEN = "background_tip_seen"
        internal const val LEGACY_PREFERENCES_NAME = "secure_routing_settings"
        internal const val LEGACY_ORS_KEY = "ors_key_encrypted"
        internal const val LEGACY_ONBOARDING_COMPLETE = "onboarding_complete"
        internal const val LEGACY_KEY_ALIAS = "anitabi_ors_key_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val AMAP_PRIVACY_CONSENT_VERSION = 1
    }
}
