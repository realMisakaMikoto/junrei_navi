package cn.anitabi.navigator.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppSettingsStoreMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val current by lazy {
        context.getSharedPreferences(AppSettingsStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    private val legacy by lazy {
        context.getSharedPreferences(AppSettingsStore.LEGACY_PREFERENCES_NAME, Context.MODE_PRIVATE)
    }

    @Before
    fun setUp() {
        current.edit().clear().commit()
        legacy.edit().clear().commit()
    }

    @After
    fun tearDown() {
        current.edit().clear().commit()
        legacy.edit().clear().commit()
    }

    @Test
    fun preservesCompletedGuideAndDeletesLegacyOrsPayloadIdempotently() {
        legacy.edit()
            .putBoolean(AppSettingsStore.LEGACY_ONBOARDING_COMPLETE, true)
            .putString(AppSettingsStore.LEGACY_ORS_KEY, "fake-legacy-ciphertext:fake-iv")
            .commit()

        val first = AppSettingsStore(context)
        val second = AppSettingsStore(context)

        assertTrue(first.hasCompletedOnboarding())
        assertTrue(second.hasCompletedOnboarding())
        assertNull(legacy.getString(AppSettingsStore.LEGACY_ORS_KEY, null))
        assertFalse(legacy.contains(AppSettingsStore.LEGACY_ONBOARDING_COMPLETE))
    }

    @Test
    fun telemetryConsentDefaultsOffAndPersistsIndependently() {
        val first = AppSettingsStore(context)

        assertFalse(first.telemetryConsent().analyticsEnabled)
        assertFalse(first.telemetryConsent().crashlyticsEnabled)

        first.setAnalyticsConsent(true)
        val second = AppSettingsStore(context)
        assertTrue(second.telemetryConsent().analyticsEnabled)
        assertFalse(second.telemetryConsent().crashlyticsEnabled)

        second.setAnalyticsConsent(false)
        second.setCrashlyticsConsent(true)
        val third = AppSettingsStore(context)
        assertFalse(third.telemetryConsent().analyticsEnabled)
        assertTrue(third.telemetryConsent().crashlyticsEnabled)
    }

    @Test
    fun appearanceAndImageSettingsPreserveExistingConsentAndGuide() {
        val store = AppSettingsStore(context)
        store.markOnboardingComplete()
        store.setAnalyticsConsent(true)
        assertEquals(AppAppearance.SYSTEM, store.appearance())
        assertTrue(store.imageMarkersEnabled())
        store.setAppearance(AppAppearance.DARK)
        store.setImageMarkersEnabled(false)
        val restored = AppSettingsStore(context)
        assertEquals(AppAppearance.DARK, restored.appearance())
        assertFalse(restored.imageMarkersEnabled())
        assertTrue(restored.hasCompletedOnboarding())
        assertTrue(restored.telemetryConsent().analyticsEnabled)
    }

    @Test
    fun unknownAppearanceRestoresSystemDefault() {
        current.edit().putString(AppSettingsStore.PREFERENCE_APPEARANCE, "future-theme").commit()
        assertEquals(AppAppearance.SYSTEM, AppSettingsStore(context).appearance())
    }

    @Test
    fun retiredAmapSdkConsentIsRemovedWithoutResettingOnboarding() {
        current.edit()
            .putBoolean(AppSettingsStore.PREFERENCE_ONBOARDING_COMPLETE, true)
            .putInt(AppSettingsStore.LEGACY_AMAP_PRIVACY_CONSENT_VERSION, 1)
            .putBoolean("amap_location_consent", true)
            .commit()

        val store = AppSettingsStore(context)

        assertFalse(current.contains(AppSettingsStore.LEGACY_AMAP_PRIVACY_CONSENT_VERSION))
        assertFalse(current.contains("amap_location_consent"))
        assertFalse(current.contains(AppSettingsStore.PREFERENCE_BAIDU_LOCATION_CONSENT))
        assertTrue(store.hasCompletedOnboarding())
    }

    @Test
    fun retiredStreetConsentNeverEnablesOrResetsRouteAndLocationChoices() {
        for (street in listOf(true, false)) {
            for (choice in listOf(true, false, null)) {
                current.edit().clear()
                    .putBoolean("baidu_street_basemap_consent", street)
                    .putBoolean(AppSettingsStore.PREFERENCE_ONBOARDING_COMPLETE, true)
                    .apply {
                        if (choice != null) {
                            putBoolean(AppSettingsStore.PREFERENCE_BAIDU_ROUTE_CONSENT, choice)
                            putBoolean(AppSettingsStore.PREFERENCE_BAIDU_LOCATION_CONSENT, !choice)
                        }
                    }.commit()
                repeat(2) {
                    val restored = AppSettingsStore(context)
                    assertFalse(current.contains("baidu_street_basemap_consent"))
                    assertEquals(choice, restored.baiduRouteConsent())
                    assertEquals(choice?.not(), restored.baiduLocationConsent())
                    assertTrue(restored.hasCompletedOnboarding())
                }
            }
        }
    }

    @Test
    fun backgroundTipShowsUntilMarkedAndLeavesOtherSettingsAlone() {
        val store = AppSettingsStore(context)
        store.markOnboardingComplete()
        assertFalse(store.hasSeenBackgroundTip())

        store.markBackgroundTipSeen()
        assertTrue(AppSettingsStore(context).hasSeenBackgroundTip())
        assertTrue(store.hasCompletedOnboarding())
    }
}
