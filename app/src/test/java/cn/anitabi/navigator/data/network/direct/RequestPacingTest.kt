package cn.anitabi.navigator.data.network.direct

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RequestPacingTest {
    @Test
    fun `at most three requests start in any second`() = runBlocking {
        var now = 0L
        val pauses = mutableListOf<Long>()
        val limiter = StartLimiter(3, clock = { now }, pause = { pauses += it; now += it })
        val starts = List(6) { limiter.awaitTurn(); now }
        assertEquals(listOf(0L, 0L, 0L, 1_000L, 1_000L, 1_000L), starts)
        assertEquals(listOf(1_000L), pauses)
    }

    @Test
    fun `a limit of nothing is a mistake`() {
        assertThrows(IllegalArgumentException::class.java) { StartLimiter(0) }
    }

    @Test
    fun `things done together keep their order and one failure fails them all`() {
        val finished = CopyOnWriteArrayList<Long>()
        val doubled = runBlocking { listOf(90L, 10L, 50L).mapTogether { wait -> delay(wait); finished += wait; wait * 2 } }
        assertEquals(listOf(180L, 20L, 100L), doubled)
        assertEquals(listOf(10L, 50L, 90L), finished.toList())
        assertThrows(IllegalStateException::class.java) {
            runBlocking { listOf(1, 2).mapTogether { if (it == 2) error("TEST_ONLY") } }
        }
    }
}
