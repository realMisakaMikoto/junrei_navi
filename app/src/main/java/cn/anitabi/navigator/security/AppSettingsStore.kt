package cn.anitabi.navigator.security

import android.content.Context
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.navigation.location.BaiduLocationConsentStore
import androidx.core.content.edit
import cn.anitabi.navigator.telemetry.TelemetryConsent
import cn.anitabi.navigator.telemetry.TelemetryConsentStore
import java.security.KeyStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppAppearance { SYSTEM, LIGHT, DARK }

class AppSettingsStore(context: Context) : TelemetryConsentStore, BaiduLocationConsentStore {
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

    /** Whether turns and arrivals are read aloud. */
    fun isVoiceGuidanceOn(): Boolean = preferences.getBoolean(PREFERENCE_VOICE_GUIDANCE, true)

    fun setVoiceGuidanceOn(on: Boolean) {
        preferences.edit { putBoolean(PREFERENCE_VOICE_GUIDANCE, on) }
    }

    /** Whether the map turns with the user under guidance, so that ahead is up; otherwise north is. */
    fun isMapHeadingUp(): Boolean = preferences.getBoolean(PREFERENCE_MAP_HEADING_UP, true)

    fun setMapHeadingUp(headingUp: Boolean) {
        preferences.edit { putBoolean(PREFERENCE_MAP_HEADING_UP, headingUp) }
    }

    /** Whom to ask for routes. A name this version does not know counts as the official server. */
    fun routeSource(): RouteSource = RouteSource.entries.firstOrNull {
        it.name == preferences.getString(PREFERENCE_ROUTE_SOURCE, null)
    } ?: RouteSource.OFFICIAL

    private val selectedSource = MutableStateFlow(routeSource())
    val routeSourceChanges = selectedSource.asStateFlow()

    /**
     * Written before it returns: a choice against the official server must not be lost with the process.
     * False when the phone could not write it; the choice is the old one then.
     */
    fun setRouteSource(source: RouteSource): Boolean {
        val saved = preferences.writeNow(PREFERENCE_ROUTE_SOURCE, source.name)
        selectedSource.value = routeSource()
        return saved
    }

    /** The one-time tip about letting navigation keep running in the background. */
    fun hasSeenBackgroundTip(): Boolean = preferences.getBoolean(PREFERENCE_BACKGROUND_TIP_SEEN, false)

    fun markBackgroundTipSeen() {
        preferences.edit { putBoolean(PREFERENCE_BACKGROUND_TIP_SEEN, true) }
    }

    /** The user does without the floating window over a map app; the notification there does the same. */
    fun hasDeclinedOverlay(): Boolean = preferences.getBoolean(PREFERENCE_OVERLAY_DECLINED, false)

    fun markOverlayDeclined() {
        preferences.edit { putBoolean(PREFERENCE_OVERLAY_DECLINED, true) }
    }

    /** Null until the user answered whether Baidu may locate them in mainland China. */
    override fun baiduLocationConsent(): Boolean? =
        if (preferences.contains(PREFERENCE_BAIDU_LOCATION_CONSENT)) preferences.getBoolean(PREFERENCE_BAIDU_LOCATION_CONSENT, false) else null

    override fun setBaiduLocationConsent(agreed: Boolean): Boolean =
        preferences.writeConsent(PREFERENCE_BAIDU_LOCATION_CONSENT, agreed)

    fun baiduRouteConsent(): Boolean? =
        if (preferences.contains(PREFERENCE_BAIDU_ROUTE_CONSENT)) preferences.getBoolean(PREFERENCE_BAIDU_ROUTE_CONSENT, false) else null

    fun setBaiduRouteConsent(agreed: Boolean): Boolean =
        preferences.writeConsent(PREFERENCE_BAIDU_ROUTE_CONSENT, agreed)

    internal fun baiduStreetConsent(): Boolean? = if (preferences.contains(PREFERENCE_BAIDU_STREET_CONSENT))
        preferences.getBoolean(PREFERENCE_BAIDU_STREET_CONSENT, false) else null

    internal fun setBaiduStreetConsent(agreed: Boolean): Boolean =
        preferences.writeConsent(PREFERENCE_BAIDU_STREET_CONSENT, agreed)

    override fun telemetryConsent(): TelemetryConsent = TelemetryConsent(
        analyticsEnabled = preferences.getBoolean(PREFERENCE_ANALYTICS_CONSENT, false),
        crashlyticsEnabled = preferences.getBoolean(PREFERENCE_CRASHLYTICS_CONSENT, false),
    )

    override fun setAnalyticsConsent(enabled: Boolean): Boolean =
        preferences.writeConsent(PREFERENCE_ANALYTICS_CONSENT, enabled)

    override fun setCrashlyticsConsent(enabled: Boolean): Boolean =
        preferences.writeConsent(PREFERENCE_CRASHLYTICS_CONSENT, enabled)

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
        // Retiring a map does not change the independent routing and location decisions.
        if (preferences.contains(LEGACY_AMAP_PRIVACY_CONSENT_VERSION) || preferences.contains("amap_location_consent") ||
            preferences.contains(LEGACY_BAIDU_BASEMAP_CONSENT)) {
            preferences.edit(commit = true) {
                remove(LEGACY_AMAP_PRIVACY_CONSENT_VERSION)
                remove("amap_location_consent")
                remove(LEGACY_BAIDU_BASEMAP_CONSENT)
            }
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
        internal const val PREFERENCE_VOICE_GUIDANCE = "voice_guidance"
        internal const val PREFERENCE_MAP_HEADING_UP = "map_heading_up"
        internal const val PREFERENCE_ROUTE_SOURCE = "route_source"
        internal const val PREFERENCE_ANALYTICS_CONSENT = "analytics_consent"
        internal const val PREFERENCE_CRASHLYTICS_CONSENT = "crashlytics_consent"
        internal const val PREFERENCE_BAIDU_ROUTE_CONSENT = "baidu_route_consent"
        internal const val LEGACY_BAIDU_BASEMAP_CONSENT = "baidu_street_basemap_consent"
        // The two isolated sample APKs have the same ID. Keep their choices separate.
        private val PREFERENCE_BAIDU_STREET_CONSENT =
            if (cn.anitabi.navigator.BuildConfig.BUILD_TYPE == "basemapLive") "baidu_live_street_consent_v1"
            else "baidu_simulated_street_consent"
        internal const val PREFERENCE_BAIDU_LOCATION_CONSENT = "baidu_location_consent"
        internal const val LEGACY_AMAP_PRIVACY_CONSENT_VERSION = "amap_privacy_consent_version"
        internal const val PREFERENCE_BACKGROUND_TIP_SEEN = "background_tip_seen"
        internal const val PREFERENCE_OVERLAY_DECLINED = "overlay_declined"
        internal const val LEGACY_PREFERENCES_NAME = "secure_routing_settings"
        internal const val LEGACY_ORS_KEY = "ors_key_encrypted"
        internal const val LEGACY_ONBOARDING_COMPLETE = "onboarding_complete"
        internal const val LEGACY_KEY_ALIAS = "anitabi_ors_key_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
