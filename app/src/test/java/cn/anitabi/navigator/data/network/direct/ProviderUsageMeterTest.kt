package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.QuotaStop
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProviderUsageMeterTest {
    private var now = Instant.parse("2026-12-15T01:00:00Z")
    private val store = MemoryUsageStore()
    private val meter = ProviderUsageMeter(store) { now }

    @Test
    fun `units add up and are still there after a restart`() {
        meter.reserve(UsageCounter.GOOGLE_MATRIX, 100)
        meter.reserve(UsageCounter.GOOGLE_MATRIX, 4)
        assertEquals(104, ProviderUsageMeter(store) { now }.used(UsageCounter.GOOGLE_MATRIX))
        assertEquals(0, meter.used(UsageCounter.GOOGLE_ROUTES))
    }

    @Test
    fun `a request that would pass the limit is refused and not counted`() {
        meter.reserve(UsageCounter.GOOGLE_MATRIX, 8_950)
        val failure = assertThrows(ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.GOOGLE_MATRIX, 100) }
        assertEquals(MapProvider.GOOGLE to QuotaStop.OWN_COUNT, failure.provider to failure.stop)
        assertEquals(8_950, meter.used(UsageCounter.GOOGLE_MATRIX))
        meter.reserve(UsageCounter.GOOGLE_MATRIX, 50)
        assertThrows(ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.GOOGLE_MATRIX) }
    }

    @Test
    fun `Google's month starts at midnight Pacific time and Transitous's day at midnight UTC`() {
        now = Instant.parse("2027-01-01T07:59:59Z")
        meter.reserve(UsageCounter.GOOGLE_ROUTES, 9_000)
        assertThrows(ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.GOOGLE_ROUTES) }
        now = Instant.parse("2027-01-01T08:00:00Z")
        assertEquals(0, meter.used(UsageCounter.GOOGLE_ROUTES))
        meter.reserve(UsageCounter.GOOGLE_ROUTES)

        meter.reserve(UsageCounter.TRANSITOUS, 200)
        now = Instant.parse("2027-01-01T23:59:59Z")
        assertThrows(ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.TRANSITOUS) }
        now = Instant.parse("2027-01-02T00:00:00Z")
        meter.reserve(UsageCounter.TRANSITOUS)
    }

    @Test
    fun `the count starts over at the moment it says`() {
        for (counter in UsageCounter.entries) {
            for (time in listOf("2026-12-15T01:00:00Z", "2027-01-01T07:59:59Z", "2027-02-28T23:59:59Z", "2027-07-31T12:00:00Z")) {
                val moment = Instant.parse(time)
                val next = counter.startsOver(moment)
                assertEquals(counter.period(moment), counter.period(next.minusMillis(1)))
                assertNotEquals(counter.period(moment), counter.period(next))
            }
        }
        assertEquals(Instant.parse("2027-01-01T08:00:00Z"), UsageCounter.GOOGLE_ROUTES.startsOver(now))
        assertEquals(Instant.parse("2027-08-01T07:00:00Z"), UsageCounter.GOOGLE_MATRIX.startsOver(Instant.parse("2027-07-31T12:00:00Z")))
        assertEquals(Instant.parse("2026-12-16T00:00:00Z"), UsageCounter.TRANSITOUS.startsOver(now))
    }

    @Test
    fun `a clock that is wrong for a while neither opens the gate nor keeps it shut`() {
        val right = now
        meter.reserve(UsageCounter.GOOGLE_ROUTES, 8_999)
        for (wrong in listOf("2026-11-15T01:00:00Z", "2031-01-15T01:00:00Z")) {
            now = Instant.parse(wrong)
            assertEquals(wrong, 0, meter.used(UsageCounter.GOOGLE_ROUTES))
            meter.reserve(UsageCounter.GOOGLE_ROUTES)
        }
        now = right
        assertEquals(8_999, meter.used(UsageCounter.GOOGLE_ROUTES))
        meter.reserve(UsageCounter.GOOGLE_ROUTES)
        assertThrows(ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.GOOGLE_ROUTES) }
    }

    @Test
    fun `a count that cannot be read or written keeps the gate closed`() {
        for (broken in listOf("2026-12|many", "2026-12|-5")) {
            store.write(UsageCounter.GOOGLE_ROUTES, broken)
            assertThrows(broken, ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.GOOGLE_ROUTES) }
        }
        store.canWrite = false
        val failure = assertThrows(ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.TRANSITOUS) }
        assertEquals("There is no count, so none is used up", QuotaStop.NOT_COUNTED, failure.stop)

        store.canWrite = true
        meter.reserve(UsageCounter.TRANSITOUS)
        assertEquals(1, meter.used(UsageCounter.TRANSITOUS))
    }

    @Test
    fun `a used up count is told as one even when it could not be written either`() {
        meter.reserve(UsageCounter.TRANSITOUS, 200)
        store.canWrite = false
        val failure = assertThrows(ApiException.QuotaExhausted::class.java) { meter.reserve(UsageCounter.TRANSITOUS) }
        assertEquals(QuotaStop.OWN_COUNT, failure.stop)
    }
}
