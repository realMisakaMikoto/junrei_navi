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
        assertFalse(first.hasCurrentAmapPrivacyConsent())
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
        store.setAmapPrivacyConsent(true)
        assertEquals(AppAppearance.SYSTEM, store.appearance())
        assertTrue(store.imageMarkersEnabled())
        store.setAppearance(AppAppearance.DARK)
        store.setImageMarkersEnabled(false)
        val restored = AppSettingsStore(context)
        assertEquals(AppAppearance.DARK, restored.appearance())
        assertFalse(restored.imageMarkersEnabled())
        assertTrue(restored.hasCompletedOnboarding())
        assertTrue(restored.telemetryConsent().analyticsEnabled)
        assertTrue(restored.hasCurrentAmapPrivacyConsent())
    }

    @Test
    fun unknownAppearanceRestoresSystemDefault() {
        current.edit().putString(AppSettingsStore.PREFERENCE_APPEARANCE, "future-theme").commit()
        assertEquals(AppAppearance.SYSTEM, AppSettingsStore(context).appearance())
    }

    @Test
    fun amapConsentIsVersionedAndCanBeRevokedWithoutResettingOnboarding() {
        val store = AppSettingsStore(context)
        store.markOnboardingComplete()

        assertFalse(store.hasCurrentAmapPrivacyConsent())
        store.setAmapPrivacyConsent(true)
        assertTrue(store.hasCurrentAmapPrivacyConsent())
        assertTrue(store.hasCompletedOnboarding())

        store.setAmapPrivacyConsent(false)
        assertFalse(store.hasCurrentAmapPrivacyConsent())
        assertTrue(store.hasCompletedOnboarding())
    }

    @Test
    fun backgroundTipShowsUntilMarkedAndLeavesOtherSettingsAlone() {
        val store = AppSettingsStore(context)
        store.markOnboardingComplete()
        assertFalse(store.hasSeenBackgroundTip())

        store.markBackgroundTipSeen()
        assertTrue(AppSettingsStore(context).hasSeenBackgroundTip())
        assertTrue(store.hasCompletedOnboarding())
        assertFalse(store.hasCurrentAmapPrivacyConsent())
    }
}
