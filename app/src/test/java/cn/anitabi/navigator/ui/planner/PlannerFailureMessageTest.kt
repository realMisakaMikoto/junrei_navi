package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.security.KeyService
import cn.anitabi.navigator.core.routing.TransitSegmentUnavailableException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerFailureMessageTest {
    @Test
    fun `a used up allowance says whose it is, when it comes back and what else there is`() {
        assertEquals(
            "大家共用的路线查询次数用完了，最晚下个月初恢复，不会产生费用；也可以在设置的“路线服务”里改用自己的 Key",
            plannerFailureMessage(ApiException.QuotaExhausted()),
        )
        assertEquals(
            mapOf(
                MapProvider.GOOGLE to "Google 路线到了用量上限，每月上限下个月初恢复，你在控制台设的每日上限第二天恢复",
                MapProvider.AMAP to "高德 Key 的免费次数用完了，恢复时间请看高德控制台",
                MapProvider.TRANSITOUS to "这台手机今天查日本公交的次数用完了，请明天再试",
            ),
            MapProvider.entries.associateWith { plannerFailureMessage(ApiException.QuotaExhausted(it)) },
        )
    }

    @Test
    fun `a missing or refused key says what to do about it`() {
        assertEquals(
            "还没有填写 Google Key，请到设置的“路线服务”里填写",
            plannerFailureMessage(ApiException.KeyMissing(KeyService.GOOGLE)),
        )
        assertEquals(
            "高德 Key 开了数字签名，请在控制台关掉",
            plannerFailureMessage(ApiException.KeyRejected(KeyService.AMAP, KeyProblem.SIGNATURE)),
        )
        assertEquals(
            "高德 Key 设了 IP 白名单，请在控制台清空",
            plannerFailureMessage(ApiException.KeyRejected(KeyService.AMAP, KeyProblem.RESTRICTED)),
        )
    }

    @Test
    fun `trouble with the user's own server is never put down to the official one`() {
        assertEquals(
            "还没有粘贴连接码，请到设置的“路线服务”里粘贴",
            plannerFailureMessage(ApiException.KeyMissing(KeyService.OWN_SERVER)),
        )
        assertEquals(
            "服务器不认这个访问码，请重新复制连接码",
            plannerFailureMessage(ApiException.KeyRejected(KeyService.OWN_SERVER, KeyProblem.INVALID)),
        )
        val messages = OwnServerProblem.entries.associateWith {
            plannerFailureMessage(ApiException.OwnServer(it, MapProvider.GOOGLE))
        }
        assertEquals("你的服务器没有开通 Google，请在服务器上填好 Key", messages[OwnServerProblem.PROVIDER_OFF])
        assertEquals(
            "你的服务器没能从高德拿到路线，请稍后再试，或检查服务器上的 Key",
            plannerFailureMessage(ApiException.OwnServer(OwnServerProblem.UPSTREAM, MapProvider.AMAP)),
        )
        assertTrue(messages.values.all { "你的服务器" in it && "大家" !in it })
    }

    @Test
    fun `transport failure identifies the route service and blocked network exit`() {
        val message = plannerFailureMessage(ApiException.Network(IOException("reset")))

        assertEquals(
            "连不上路线服务，当前网络可能被拦截，请换个网络再试",
            message,
        )
    }

    @Test
    fun `missing transit and walk route names the failed segment without blaming the region`() {
        val message = plannerFailureMessage(
            TransitSegmentUnavailableException(
                segmentNumber = 2,
                segmentCount = 5,
                from = GeoPoint(1.0, 2.0),
                to = GeoPoint(3.0, 4.0),
            ),
        )

        assertEquals(
            "第 2/5 段在这个时间找不到公交或步行路线，请换个时间、顺序或出行方式",
            message,
        )
    }

    @Test
    fun `unavailable segment details preserve endpoint names coordinates and current location`() {
        val destination = PilgrimagePoint("destination", "测试终点", GeoPoint(3.0, 4.0))
        val state = PlannerUiState(
            selectedPoints = listOf(destination),
            useCurrentLocation = true,
        )

        val details = unavailableRouteSegmentDetails(
            throwable = TransitSegmentUnavailableException(
                segmentNumber = 1,
                segmentCount = 2,
                from = GeoPoint(1.0, 2.0),
                to = destination.coordinate,
            ),
            state = state,
        )

        requireNotNull(details)
        assertEquals("当前位置", details.origin.name)
        assertEquals(GeoPoint(1.0, 2.0), details.origin.coordinate)
        assertEquals("测试终点", details.destination.name)
        assertEquals(destination.coordinate, details.destination.coordinate)
        assertNull(unavailableRouteSegmentDetails(ApiException.NoRoute(), state))
    }

}
