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
        assertNull(api.arrival(bus.copy(departureStop="农讲所①")).etaSeconds)
    }

    @Test fun loopAndAmbiguity() {
        val stops = listOf(Stop(1,"新北门"), Stop(2,"九江路"), Stop(3,"新北门"))
        val bus = ride.copy(departureStop="九江路",arrivalStop="新北门")
        assertEquals(2, BusDetail(null,emptyList(),stops,emptyList()).boarding(bus))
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
