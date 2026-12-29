package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.network.QuotaStop
import cn.anitabi.navigator.security.KeyService
import cn.anitabi.navigator.core.routing.TransitSegmentUnavailableException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerFailureMessageTest {
    @Test
    fun `failed anonymous sign-in is distinct from a network failure`() {
        assertEquals("路线服务匿名登录失败，请稍后重试", plannerFailureMessage(ApiException.Unauthenticated()))
    }

    @Test
    fun `a used up allowance is told as one, with the date it is back`() {
        for (failure in listOf(ApiException.QuotaExhausted(), ApiException.QuotaExhausted(asked = MapProvider.AMAP))) {
            val message = plannerFailureMessage(failure)
            assertTrue(message, message.startsWith("路线查询次数用完了") && "恢复" in message)
        }
    }

    @Test
    fun `an allowance nobody can count gets no date but the way to make room`() {
        for (provider in listOf(MapProvider.GOOGLE, MapProvider.TRANSITOUS)) {
            val failure = ApiException.QuotaExhausted(provider, QuotaStop.NOT_COUNTED)
            assertEquals("没能记下查询次数，所以没有查询，请清理存储空间后再试", plannerFailureMessage(failure))
            assertEquals("Another key would not help", PlannerProblem.ROUTE, plannerProblem(failure))
        }
    }

    @Test
    fun `what the route service page can settle leads there`() {
        val settled = listOf(
            ApiException.Unauthenticated(),
            ApiException.KeyMissing(KeyService.GOOGLE),
            ApiException.KeyRejected(KeyService.AMAP, KeyProblem.INVALID),
            ApiException.OwnServer(OwnServerProblem.UNREACHABLE, MapProvider.GOOGLE),
            ApiException.QuotaExhausted(asked = MapProvider.GOOGLE),
            ApiException.QuotaExhausted(MapProvider.TRANSITOUS, QuotaStop.OWN_COUNT),
        )
        assertEquals(setOf(PlannerProblem.ROUTE_SERVICE), settled.map(::plannerProblem).toSet())
        val others = listOf(ApiException.NoRoute(), ApiException.Network(IOException("reset")), ApiException.BackendUnavailable())
        assertEquals(setOf(PlannerProblem.ROUTE), others.map(::plannerProblem).toSet())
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
