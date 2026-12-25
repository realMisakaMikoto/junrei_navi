package cn.anitabi.navigator.core.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshLooksTest {
    private val missed = missed(ride = 1)

    @Test
    fun `whoever lets one ride after the other go by is not looked up for each of them`() {
        val worthOne = mutableListOf<RefreshOccasion>()
        val looks = (1..12).map(::missed).fold(RefreshLooks()) { looks, occasion ->
            if (looks.isWorthOneAt(occasion, 0L)) (looks + occasion).also { worthOne += occasion } else looks
        }

        assertEquals((1..RefreshLooks.MOST_BETWEEN_PLACES).map(::missed), worthOne)
        assertFalse("the same one twice", (RefreshLooks() + missed).isWorthOneAt(missed, HOUR))
        assertTrue("after the next place", looks.isWorthOneAt(missed.copy(placesReached = 2), 0L))
    }

    @Test
    fun `a look that reached nobody is made again once there is a network`() {
        val looks = (RefreshLooks() + missed).unanswered(NOW)
        val soon = NOW + RefreshLooks.RETRY_AFTER_MILLIS

        assertFalse("not every second", looks.isWorthOneAt(missed, soon - 1))
        assertFalse("the phone has no network yet", looks.isWorthOneAt(missed, soon, isOffline = true))
        assertTrue(looks.isWorthOneAt(missed, soon))
        assertFalse("while it is made", (looks + missed).isWorthOneAt(missed, HOUR))
        assertTrue("another ride does not wait for that", looks.isWorthOneAt(missed(ride = 2), NOW, isOffline = true))
    }

    @Test
    fun `where nobody can be reached it ends after some looks as well`() {
        var looks = RefreshLooks()
        var made = 0
        for (now in 0L..HOUR step 1_000L) {
            if (!looks.isWorthOneAt(missed, now)) continue
            looks = (looks + missed).unanswered(now)
            made += 1
        }

        assertEquals(RefreshLooks.MOST_BETWEEN_PLACES, made)
    }

    private fun RefreshLooks.isWorthOneAt(occasion: RefreshOccasion, now: Long, isOffline: Boolean = false) =
        isWorthOne(occasion, now) { isOffline }

    private fun missed(ride: Int) = RefreshOccasion(placesReached = 1, legIndex = 1, departureTime = "ride $ride", isGone = true)

    private companion object {
        const val NOW = 1_000_000L
        const val HOUR = 3_600_000L
    }
}
