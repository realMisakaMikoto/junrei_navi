package cn.anitabi.navigator.data.network.chelaile

import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.network.backend.BackendCoordinate
import cn.anitabi.navigator.data.network.backend.TransitLiveRequest
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.junit.Assert.*
import org.junit.Test

class ChelaileArrivalsTest {
    private val ride = TransitLiveRequest("156路", "洋湖水街首末站", "后湖路阜埠河路口", "阳光地铁站",
        BackendCoordinate(28.17,112.94), BackendCoordinate(28.15,112.93))
    private fun fixture(name: String) = checkNotNull(javaClass.getResource("/transit-live/$name.json")).readText()
    private val calls = mutableListOf<HttpUrl>()
    private var clock = 0L
    private var enabled = true
    private var region = TerritoryRegion.MAINLAND_CHINA

    private fun arrivals(guangzhou: Boolean = false): ChelaileArrivals {
        val client = ChelaileWeb(MapTransport { url ->
            calls.add(url)
            val name = when {
                url.encodedPath.endsWith("localCity") -> "changsha-city"
                url.encodedPath.endsWith("nSearch.action") -> if (guangzhou) "guangzhou-search" else "changsha-search"
                url.queryParameter("lineId") == "73176594256" -> "changsha-156-out"
                url.queryParameter("lineId") == "020-01020-0" -> "guangzhou-102-out"
                else -> if (guangzhou) "guangzhou-102-back" else "changsha-156-back"
            }
            "**YGKJ" + fixture(name) + "YGKJ##"
        }, MapLimit(100,600))
        return ChelaileArrivals(client,{ region },{ enabled },{ clock }, { Instant.ofEpochMilli(clock) })
    }

    @Test fun exactStopCityAndCache() = runBlocking {
        val api = arrivals()
        val first = async { api.arrival(ride) }
        val second = async { api.arrival(ride) }
        assertEquals(333L, first.await().etaSeconds)
        assertEquals(3, second.await().stopsAway)
        val count = calls.size
        assertEquals(4, count)
        clock += 5000
        assertEquals(5000L, api.arrival(ride).ageMillis)
        assertEquals(count, calls.size)
        clock += 26000
        assertEquals(0L, api.arrival(ride).ageMillis)
        assertEquals(count + 1, calls.size)
        assertTrue(calls.all { it.host == BUS_HOST && it.isHttps && it.queryParameter("cryptoSign") != null })
        assertTrue(calls.none { it.query.orEmpty().contains("阳光地铁站") || it.query.orEmpty().contains("112.93") })
    }

    @Test fun normalizeWidthButKeepPlatformNumber() = runBlocking {
        val api = arrivals(true)
        val bus = ride.copy(lineName="１０２路",direction=null,departureStop="农讲所 ２", arrivalStop="人民南路②")
        assertEquals(126L, api.arrival(bus).etaSeconds)
        assertEquals(126L, api.arrival(bus.copy(departureStop="农讲所②站", arrivalStop="人民南路②站")).etaSeconds)
        assertNull(api.arrival(bus.copy(departureStop="农讲所①")).etaSeconds)
        assertNull(api.arrival(bus.copy(departureStop="农讲所①站")).etaSeconds)
    }

    @Test fun shanghai933MatchesBaiduStopSuffixesInTravelOrder() {
        val bus = ride.copy(lineName = "933路", direction = "龙兰路丰谷路",
            departureStop = "中山北路西宝兴路站", arrivalStop = "重庆南路建国中路站")
        val stops = listOf(Stop(8, "中山北路西宝兴路"), Stop(16, "重庆南路建国中路"))
        val detail = BusDetail(null, emptyList(), stops, emptyList())
        assertEquals(8, detail.boarding(bus))
        assertEquals(8, detail.boarding(bus.copy(arrivalStop = "重庆南路建国中路")))
        assertNull(detail.boarding(bus.copy(departureStop = bus.arrivalStop, arrivalStop = bus.departureStop)))
        val repeated = listOf(stops.first(), stops.first().copy(order = 10), stops.last())
        assertNull(BusDetail(null, emptyList(), repeated, emptyList()).boarding(bus))
    }

    @Test fun anExactStationNameTakesPriorityEvenWhenItIsBeforeBoarding() {
        val stops = listOf(Stop(1, "东门站"), Stop(2, "广场"), Stop(3, "广场站"), Stop(4, "东门"), Stop(5, "终点"))
        val detail = BusDetail(null, emptyList(), stops, emptyList())
        val bus = ride.copy(departureStop = "广场站", arrivalStop = "终点站")
        assertEquals(3, detail.boarding(bus))
        assertNull(detail.boarding(bus.copy(arrivalStop = "东门站")))
        assertNull(detail.boarding(bus.copy(departureStop = "广场公交站")))
    }

    @Test fun onlyStopMarkersAreOptional() {
        val stops = listOf(Stop(10, "静安寺"), Stop(17, "中山公园(长宁路)"), Stop(19, "中山公园(万航渡路)"))
        val detail = BusDetail(null, emptyList(), stops, emptyList())
        val bus = ride.copy(departureStop = "静安寺（公交车站）", arrivalStop = "中山公园（万航渡路）站")
        assertEquals(10, detail.boarding(bus))
        assertEquals(10, detail.boarding(bus.copy(departureStop = "静安寺公交站")))
        assertNull(detail.boarding(bus.copy(arrivalStop = "中山公园站")))
        assertNull(detail.boarding(bus.copy(arrivalStop = "中山公园（定西路）站")))
        assertNull(detail.boarding(bus.copy(departureStop = "静安寺站前")))
        assertNull(detail.boarding(bus.copy(departureStop = "静安寺.*")))
    }

    @Test fun directionSuffixesDoNotMergeDifferentServices() {
        val outer = Line("1", "0", "146路(外圈)", "146")
        assertTrue(outer.matches("１４６路外环"))
        assertFalse(outer.matches("146路内圈"))
        assertFalse(outer.copy(name = "146路区间").matches("146路外圈"))
        assertFalse(outer.copy(name = "夜146").matches("146路"))
        assertTrue(outer.copy(name = "环城线", number = "00146").matches("146路"))
        val direct = BusDetail(null, emptyList(), listOf(Stop(1, "南门"), Stop(2, "北门")), emptyList())
        assertNull(direct.boarding(ride.copy(lineName = "146路外圈", departureStop = "南门", arrivalStop = "北门"), "146"))
    }

    @Test fun shanghai146UsesTheStopCountWhenBothLoopsReachTheTerminus() = runBlocking {
        val web = ChelaileWeb(MapTransport { url ->
            calls.add(url)
            val data = when {
                url.encodedPath.endsWith("localCity") -> """{"localCity":{"cityId":"034"}}"""
                url.queryParameter("key") == "146路外圈" -> """{"result":{"lines":[]}}"""
                url.queryParameter("key") == "146" -> """{"result":{"lines":[
                    {"lineId":"inner","name":"146","direction":0},{"lineId":"outer","name":"146","direction":1}
                ]}}"""
                else -> {
                    val inner = url.queryParameter("lineId") == "inner"
                    val board = if (inner) 13 else 5
                    val end = if (inner) 18 else 17
                    val target = url.queryParameter("targetOrder")
                    """{"line":{"endSn":"卢浦大桥"},"targetOrder":$target,
                        "stations":[{"order":1,"sn":"卢浦大桥"},{"order":$board,"sn":"马当路建国东路"},{"order":$end,"sn":"卢浦大桥"}],
                        "buses":[{"order":4,"travels":[{"order":$board,"travelTime":240}]}]}"""
                }
            }
            """{"jsonr":{"status":"00","data":$data}}"""
        }, MapLimit(100, 600))
        val api = ChelaileArrivals(web, { region }, { enabled }, { clock })
        val bus = ride.copy(lineName = "146路外圈", direction = "卢浦大桥", departureStop = "马当路建国东路站", arrivalStop = "卢浦大桥站")
        assertNull(api.arrival(bus).etaSeconds)
        assertNull(api.arrival(bus.copy(stopCount = 7)).etaSeconds)
        val result = api.arrival(bus.copy(stopCount = 12))
        assertEquals(240L, result.etaSeconds)
        assertEquals(1, result.stopsAway)
        assertEquals(listOf("146路外圈", "146"), calls.mapNotNull { it.queryParameter("key") })
        assertEquals("outer", calls.last().queryParameter("lineId"))
        assertEquals("5", calls.last().queryParameter("targetOrder"))
        assertTrue(calls.none { it.queryParameter("stopCount") != null || "马当路" in it.query.orEmpty() })
    }

    @Test fun loopAndAmbiguity() {
        val stops = listOf(Stop(1,"新北门"), Stop(2,"九江路"), Stop(3,"新北门"))
        val bus = ride.copy(departureStop="九江路",arrivalStop="新北门")
        assertEquals(2, BusDetail(null,emptyList(),stops,emptyList()).boarding(bus))
        val atOrigin = bus.copy(departureStop = "新北门站", arrivalStop = "九江路站", stopCount = 1)
        assertEquals(1, BusDetail(null, emptyList(), stops, emptyList()).boarding(atOrigin))
        assertNull(BusDetail(null,emptyList(),stops + Stop(4,"新北门"),emptyList()).boarding(bus))
    }

    @Test fun disabledAndOutsideMainlandNeverSend() = runBlocking {
        val api = arrivals()
        enabled = false
        assertNull(api.arrival(ride).etaSeconds)
        enabled = true
        region = TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY
        assertNull(api.arrival(ride).etaSeconds)
        assertTrue(calls.isEmpty())
    }

    @Test fun refusalPausesTheSource() = runBlocking {
        var count = 0
        val source = ChelaileWeb(MapTransport { count++; "<html/>" })
        repeat(2) { assertTrue(runCatching { source.city(ride.boarding) }.exceptionOrNull() is MapFailure) }
        assertEquals(1,count)
    }
}
