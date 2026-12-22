package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.data.images.ImageFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PictureFailuresTest {
    private var now = 1_000L
    private val failures = PictureFailures { now }

    @Test
    fun `a picture the connection lost is left alone for seconds, longer each time`() {
        val waits = List(6) {
            failures.failed("a", ImageFailure.NETWORK)
            failures.waitMillis("a").also { now += it }
        }
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), waits)
        assertEquals("the wait is over", 0L, failures.waitMillis("a"))
        assertNotNull("the row still says that it failed", failures["a"])
    }

    @Test
    fun `a picture the server refused is left alone for minutes`() {
        failures.failed("gone", ImageFailure.RESOURCE)
        now += 60_000
        assertEquals(9 * 60_000L, failures.waitMillis("gone"))
    }

    @Test
    fun `nothing is known of a picture that did not fail`() {
        assertNull(failures["a"])
        assertEquals(0L, failures.waitMillis("a"))
        failures.arrived("a")
        assertNull(failures["a"])
    }

    @Test
    fun `failing again is news even for a row that already shows it`() {
        failures.failed("a", ImageFailure.NETWORK)
        val first = failures["a"]
        now += 5_000
        failures.failed("a", ImageFailure.NETWORK)
        assertNotEquals(first, failures["a"])
    }

    @Test
    fun `one tap asks again for everything the connection lost`() {
        failures.failed("a", ImageFailure.NETWORK)
        failures.failed("b", ImageFailure.NETWORK)
        failures.failed("gone", ImageFailure.RESOURCE)
        failures.askAgain("a")
        assertNull(failures["a"])
        assertNull(failures["b"])
        assertNotNull("asking for this one again would not help", failures["gone"])
        failures.askAgain("gone")
        assertNull(failures["gone"])
    }

    @Test
    fun `one that comes through frees the others that wait for the connection`() {
        failures.failed("a", ImageFailure.NETWORK)
        failures.failed("b", ImageFailure.NETWORK)
        failures.failed("gone", ImageFailure.RESOURCE)
        failures.arrived("a")
        assertNull(failures["b"])
        assertNotNull(failures["gone"])
    }

    @Test
    fun `one that was refused says nothing about the connection`() {
        failures.failed("gone", ImageFailure.RESOURCE)
        failures.failed("a", ImageFailure.NETWORK)
        failures.arrived("gone")
        assertNull(failures["gone"])
        assertNotNull(failures["a"])
    }

    @Test
    fun `a very long list forgets what failed longest ago`() {
        repeat(256) { failures.failed("$it", ImageFailure.NETWORK) }
        assertNotNull(failures["0"])
        // Failing again makes it the newest.
        failures.failed("0", ImageFailure.NETWORK)
        failures.failed("one more", ImageFailure.NETWORK)
        assertNull(failures["1"])
        assertEquals(2, failures["0"]?.attempts)
        assertNotNull(failures["2"])
        assertNotNull(failures["one more"])
    }
}
