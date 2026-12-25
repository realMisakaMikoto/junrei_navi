package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.navigation.NEAR_TURN_MARK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenHintsTest {
    private val hints = SpokenHints()

    @Test
    fun `each hint is spoken once`() {
        assertTrue(hints.isDue("turn 1", isOn = true, nowMillis = 0))
        assertFalse(hints.isDue("turn 1", isOn = true, nowMillis = 60_000))
        assertTrue(hints.isDue("turn 2", isOn = true, nowMillis = 60_000))
    }

    @Test
    fun `the same words for a turn that has come close are due when the first ones are a while ago`() {
        fun isRepeatedAfter(millis: Long): Boolean = SpokenHints().run {
            isDue("turn 1", isOn = true, nowMillis = 0, text = "通过人行横道")
            isDue("turn 1$NEAR_TURN_MARK", isOn = true, nowMillis = millis, text = "通过人行横道")
        }

        assertFalse(isRepeatedAfter(millis = 20_000))
        assertTrue(isRepeatedAfter(millis = 40_000))
    }

    @Test
    fun `while the voice is off nothing is spoken, and switching it on tells what is ahead`() {
        assertFalse(hints.isDue("turn 1", isOn = false, nowMillis = 0))
        assertNull("a hint nobody heard does not count", hints.lastKey)
        assertTrue(hints.isDue("turn 1", isOn = true, nowMillis = 1_000))
        assertFalse(hints.isDue("turn 2", isOn = false, nowMillis = 2_000))
        assertEquals("turn 1", hints.lastKey)
        assertTrue(hints.isDue("turn 2", isOn = true, nowMillis = 3_000))
    }

    @Test
    fun `a trip that starts again is told from the beginning`() {
        hints.isDue("turn 1", isOn = true, nowMillis = 0)
        hints.forget()
        assertTrue(hints.isDue("turn 1", isOn = true, nowMillis = 1_000))
    }
}
