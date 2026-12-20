package cn.anitabi.navigator.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenHintsTest {
    private val hints = SpokenHints()

    @Test
    fun `each hint is spoken once`() {
        assertTrue(hints.isDue("turn 1", isOn = true))
        assertFalse(hints.isDue("turn 1", isOn = true))
        assertTrue(hints.isDue("turn 2", isOn = true))
    }

    @Test
    fun `while the voice is off nothing is spoken, and switching it on tells what is ahead`() {
        assertFalse(hints.isDue("turn 1", isOn = false))
        assertNull("a hint nobody heard does not count", hints.lastKey)
        assertTrue(hints.isDue("turn 1", isOn = true))
        assertFalse(hints.isDue("turn 2", isOn = false))
        assertEquals("turn 1", hints.lastKey)
        assertTrue(hints.isDue("turn 2", isOn = true))
    }

    @Test
    fun `a trip that starts again is told from the beginning`() {
        hints.isDue("turn 1", isOn = true)
        hints.forget()
        assertTrue(hints.isDue("turn 1", isOn = true))
    }
}
