package cn.anitabi.navigator.security

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingWriteTest {
    private val settings = PhonePreferences()

    @Test
    fun `a setting that was written is there after the app ended`() {
        assertTrue(settings.writeNow(SWITCH, true))
        assertTrue(settings.writeNow(TEXT, "first"))
        assertEquals(mapOf(SWITCH to true, TEXT to "first"), settings.stored)

        assertTrue(settings.writeNow(TEXT, null))
        assertEquals(mapOf(SWITCH to true), settings.stored)
        assertEquals(settings.stored, settings.all)
    }

    @Test
    fun `a switch and a text that could not be written stay as they were`() {
        settings.writeNow(SWITCH, true)
        settings.writeNow(TEXT, "first")
        settings.hasRoom = false

        assertFalse(settings.writeNow(SWITCH, false))
        assertFalse(settings.writeNow(TEXT, "second"))

        assertEquals("The app goes on with what the phone holds", settings.stored, settings.all)
        assertEquals(mapOf(SWITCH to true, TEXT to "first"), settings.all)
    }

    @Test
    fun `what could not be taken away is still there`() {
        settings.writeNow(TEXT, "first")
        settings.hasRoom = false

        assertFalse(settings.writeNow(TEXT, null))

        assertEquals("first", settings.getString(TEXT, null))
    }

    @Test
    fun `a setting that was never made is not there after a write that failed`() {
        settings.hasRoom = false

        assertFalse(settings.writeNow(SWITCH, true))

        assertFalse(settings.contains(SWITCH))
    }

    @Test
    fun `a write that failed is not made up for by the next one`() {
        settings.writeNow(SWITCH, true)
        settings.hasRoom = false
        settings.writeNow(SWITCH, false)
        settings.hasRoom = true

        assertTrue(settings.writeNow(TEXT, "first"))

        assertEquals("The user was told that it stays on", true, settings.stored[SWITCH])
    }

    @Test
    fun `a consent that is taken back ends at once and is stored as soon as that works`() {
        settings.writeConsent(SWITCH, true)
        settings.hasRoom = false

        assertFalse(settings.writeConsent(SWITCH, false))
        assertFalse(settings.getBoolean(SWITCH, true))
        assertFalse("A yes counts only when it was stored", settings.writeConsent(SWITCH, true))
        assertFalse(settings.getBoolean(SWITCH, true))

        settings.hasRoom = true
        assertTrue(settings.writeNow(TEXT, "first"))
        assertEquals(false, settings.stored[SWITCH])
    }

    private companion object {
        const val SWITCH = "switch"
        const val TEXT = "text"
    }
}

/**
 * Settings as Android keeps them: a change counts in memory at once, whether or not the file could be
 * written, and every write puts down all that is in memory.
 */
private class PhonePreferences : SharedPreferences {
    var hasRoom = true
    var stored = emptyMap<String, Any?>()
        private set
    private var memory = emptyMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = memory.toMutableMap()
    override fun contains(key: String): Boolean = key in memory
    override fun getString(key: String, defValue: String?): String? = memory[key] as String? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = memory[key] as Boolean? ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = error("Not used")
    override fun getInt(key: String, defValue: Int) = error("Not used")
    override fun getLong(key: String, defValue: Long) = error("Not used")
    override fun getFloat(key: String, defValue: Float) = error("Not used")
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = Change()

    private inner class Change : SharedPreferences.Editor {
        private var next = memory

        override fun putString(key: String, value: String?): SharedPreferences.Editor = also { next = next + (key to value) }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = also { next = next + (key to value) }
        override fun remove(key: String): SharedPreferences.Editor = also { next = next - key }

        override fun commit(): Boolean {
            memory = next
            if (hasRoom) stored = memory
            return hasRoom
        }

        override fun apply() {
            commit()
        }

        override fun putStringSet(key: String, values: MutableSet<String>?) = error("Not used")
        override fun putInt(key: String, value: Int) = error("Not used")
        override fun putLong(key: String, value: Long) = error("Not used")
        override fun putFloat(key: String, value: Float) = error("Not used")
        override fun clear() = error("Not used")
    }
}
