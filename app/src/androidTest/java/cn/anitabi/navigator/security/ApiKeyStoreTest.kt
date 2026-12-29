package cn.anitabi.navigator.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApiKeyStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val preferences by lazy { context.getSharedPreferences(ApiKeyStore.PREFERENCES_NAME, Context.MODE_PRIVATE) }
    private val first = ApiKey("TEST_ONLY_FIRST_KEY_0001")
    private val second = ApiKey("TEST_ONLY_SECOND_KEY_0002")

    @Before
    @After
    fun clear() {
        preferences.edit().clear().commit()
    }

    @Test
    fun keysAreReadBackAfterARestartAndLieEncrypted() {
        val store = ApiKeyStore(context)
        assertTrue(store.save(KeyService.GOOGLE, first))
        assertTrue(store.save(KeyService.MAPBOX, second))

        assertEquals(mapOf(KeyService.GOOGLE to first, KeyService.MAPBOX to second), store.keys.value)
        assertEquals(store.keys.value, ApiKeyStore(context).keys.value)
        val stored = preferences.all.values.joinToString()
        assertFalse(first.value in stored || second.value in stored)
    }

    @Test
    fun theSameKeyIsNeverStoredTheSameWayTwice() {
        val store = ApiKeyStore(context)
        store.save(KeyService.MAPBOX, first)
        val before = preferences.getString(KeyService.MAPBOX.name, null)
        store.save(KeyService.MAPBOX, first)
        assertFalse(before == preferences.getString(KeyService.MAPBOX.name, null))
    }

    @Test
    fun removingOneKeyLeavesTheOthers() {
        val store = ApiKeyStore(context)
        store.save(KeyService.GOOGLE, first)
        store.save(KeyService.MAPBOX, second)
        store.remove(KeyService.GOOGLE)

        assertEquals(mapOf(KeyService.MAPBOX to second), store.keys.value)
        assertEquals(mapOf(KeyService.MAPBOX to second), ApiKeyStore(context).keys.value)
    }

    @Test
    fun aDamagedKeyReadsAsMissingAndCanBeReplaced() {
        ApiKeyStore(context).save(KeyService.MAPBOX, second)
        preferences.edit().putString(KeyService.GOOGLE.name, "damaged").commit()

        val store = ApiKeyStore(context)
        assertNull(store.key(KeyService.GOOGLE))
        assertEquals(second, store.key(KeyService.MAPBOX))
        assertTrue(store.save(KeyService.GOOGLE, first))
        assertEquals(first, ApiKeyStore(context).key(KeyService.GOOGLE))
    }

    @Test
    fun theStartUpCleaningOfTheOldKeyLeavesTheseAlone() {
        ApiKeyStore(context).save(KeyService.GOOGLE, first)
        AppSettingsStore(context)
        assertEquals(first, ApiKeyStore(context).key(KeyService.GOOGLE))
    }
}
