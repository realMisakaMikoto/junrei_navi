package cn.anitabi.navigator.data.network

import org.junit.Assert.assertEquals
import org.junit.Test

class NewNetworkWatchTest {
    private var reports = 0

    private fun watch(known: Long?) = NewNetworkWatch(known) { reports++ }

    @Test
    fun `the network the phone had all along is not news`() {
        watch(known = 7).onAvailable(7)

        assertEquals(0, reports)
    }

    @Test
    fun `a network after none is reported once`() {
        val watch = watch(known = null)

        watch.onAvailable(7)
        watch.onAvailable(7)

        assertEquals(1, reports)
    }

    @Test
    fun `the same network counts again after it was lost`() {
        val watch = watch(known = 7)

        watch.onLost()
        watch.onAvailable(7)

        assertEquals(1, reports)
    }

    @Test
    fun `moving on to another network counts without losing the first`() {
        val watch = watch(known = 7)

        watch.onAvailable(8)

        assertEquals(1, reports)
    }
}
