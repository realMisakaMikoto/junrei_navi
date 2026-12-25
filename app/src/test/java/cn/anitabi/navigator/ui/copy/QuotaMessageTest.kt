package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.network.QuotaStop
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the app says once an allowance is used up: whose it is and when it is back. */
class QuotaMessageTest {
    private val inTokyo = ZonedDateTime.parse("2026-12-22T15:00:00+09:00[Asia/Tokyo]")

    private fun message(failure: ApiException, now: ZonedDateTime = inTokyo) = keyFailureMessage(failure, now)

    private fun official(asked: MapProvider?, now: ZonedDateTime = inTokyo) = message(ApiException.QuotaExhausted(asked = asked), now)

    @Test
    fun `the official server does not say which count ended, so both and their dates are told`() {
        assertEquals(
            "路线查询次数用完了，这台手机每天的次数明天 09:00 恢复，大家每月共用的次数 2027年1月1日恢复；也可以改用自己的 Key",
            official(MapProvider.GOOGLE),
        )
        assertEquals(
            "路线查询次数用完了，大家每天共用的次数明天 08:00 恢复，每月共用的次数 6月1日恢复；也可以改用自己的 Key",
            official(MapProvider.AMAP, ZonedDateTime.parse("2027-05-22T15:00:00+08:00[Asia/Shanghai]")),
        )
        assertEquals(
            "路线查询次数用完了，每天的次数明天 09:00 恢复，每月的次数 2027年1月1日恢复；也可以改用自己的 Key",
            official(asked = null),
        )
    }

    @Test
    fun `before the morning the day of the server ends today`() {
        val early = ZonedDateTime.parse("2026-12-22T08:59:00+09:00[Asia/Tokyo]")
        assertTrue(official(MapProvider.GOOGLE, early).orEmpty().contains("每天的次数今天 09:00 恢复"))
        val onTheHour = early.plusMinutes(1)
        assertTrue(official(MapProvider.GOOGLE, onTheHour).orEmpty().contains("每天的次数明天 09:00 恢复"))
    }

    @Test
    fun `on the last day of the month both counts are back at the same moment`() {
        val lastDay = ZonedDateTime.parse("2026-12-31T10:00:00+09:00[Asia/Tokyo]")
        assertEquals("路线查询次数用完了，明天 09:00 恢复；也可以改用自己的 Key", official(MapProvider.GOOGLE, lastDay))
        // In Tokyo it is January already, but the server still counts December.
        val newYear = ZonedDateTime.parse("2027-01-01T08:00:00+09:00[Asia/Tokyo]")
        assertEquals("路线查询次数用完了，今天 09:00 恢复；也可以改用自己的 Key", official(MapProvider.GOOGLE, newYear))
    }

    @Test
    fun `west of Greenwich the day of the server ends in the afternoon`() {
        val inLosAngeles = ZonedDateTime.parse("2026-12-30T15:30:00-08:00[America/Los_Angeles]")
        assertEquals(
            "路线查询次数用完了，每天的次数今天 16:00 恢复，每月的次数明天恢复；也可以改用自己的 Key",
            official(asked = null, now = inLosAngeles),
        )
    }

    @Test
    fun `the user's own key says who stopped it`() {
        assertEquals(
            "这台手机本月查 Google 的次数到了应用的上限，2027年1月1日 17:00 恢复",
            message(ApiException.QuotaExhausted(MapProvider.GOOGLE, QuotaStop.OWN_COUNT)),
        )
        assertEquals(
            "你在 Google 控制台设的每日上限用完了，最晚第二天下午恢复",
            message(ApiException.QuotaExhausted(MapProvider.GOOGLE)),
        )
        assertEquals("高德 Key 的免费次数用完了，恢复时间请看高德控制台", message(ApiException.QuotaExhausted(MapProvider.AMAP)))
        assertEquals(
            "这台手机今天查日本公交的次数用完了，明天 09:00 恢复",
            message(ApiException.QuotaExhausted(MapProvider.TRANSITOUS, QuotaStop.OWN_COUNT)),
        )
    }

    @Test
    fun `the user's own server is told apart from the official one`() {
        assertEquals(
            "你的服务器到了它设置的查询上限，最早明天 09:00 恢复，最晚 2027年1月1日恢复",
            message(ApiException.OwnServer(OwnServerProblem.QUOTA, MapProvider.GOOGLE)),
        )
    }
}
