package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.BackendTransitNotice
import cn.anitabi.navigator.data.network.backend.BackendTransitStop
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same cases as the official server's tests: both have to read AMap alike. */
class AmapTransitAnswersTest {
    @Test
    fun `a metro ride has its stops, gates and hours`() {
        val (first, second, ride) = steps("""{"walking":$WALK,"bus":{"buslines":[${metro()}]}}""")
        assertEquals("the time of the walk is shared out", 160.0 to 80.0, first.durationSeconds to second.durationSeconds)
        assertEquals(1200.0, ride.durationSeconds, 0.0)
        assertEquals(
            BackendTransitDetails(
                departureStop = "钟楼", arrivalStop = "公园", departureEntrance = "B东北口", arrivalExit = "C口",
                lineName = "地铁1号线(东站--西站)", vehicleType = "SUBWAY", stopCount = 3,
                stops = listOf(BackendTransitStop("一站"), BackendTransitStop("二站")),
                firstDeparture = "05:12", lastDeparture = "00:01",
            ),
            ride.transit,
        )
    }

    @Test
    fun `odd or missing details cost no route`() {
        val odd = metro(
            "departure_stop" to """{"name":"钟楼","entrance":[]}""", "arrival_stop" to """{"name":"公园","exit":{"name":"\u0007"}}""",
            "via_num" to "[]", "via_stops" to """[{"name":"一站"},{}]""",
            "station_start_time" to "\"2560\"", "station_end_time" to "[]", "bustimetag" to "7",
        )
        assertEquals(
            BackendTransitDetails(departureStop = "钟楼", arrivalStop = "公园", lineName = "地铁1号线(东站--西站)", vehicleType = "SUBWAY"),
            steps("""{"bus":{"buslines":[$odd]}}""").single().transit,
        )
    }

    @Test
    fun `AMap says when the last ride may have left`() {
        fun notices(vararg changes: Pair<String, String>) = steps("""{"bus":{"buslines":[${metro(*changes)}]}}""").single().transit?.notices
        val tip = "可能错过末班车，钟楼下1辆（明日）05:12发车"
        assertEquals(listOf(BackendTransitNotice(tip, affectsRide = true)), notices("bustimetag" to "\"1\"", "bus_time_tips" to "\"$tip\""))
        assertEquals(listOf(BackendTransitNotice("不在运营时间内", affectsRide = true)), notices("bustimetag" to "\"2\""))
        assertEquals("no trouble", emptyList<Any>(), notices("bustimetag" to "\"3\"", "bus_time_tips" to "\"钟楼预计05:43到站\""))
    }

    @Test
    fun `a train is an example with its own timetable, and nobody knows the hour behind it`() {
        val late = """{"buslines":[${metro("bustimetag" to "\"2\"")}]}"""
        val steps = steps("""{"bus":$late,"railway":$TRAIN}""", """{"bus":$late}""")
        assertEquals(
            BackendTransitDetails(
                departureStop = "上海", arrivalStop = "南京", lineName = "T7028", vehicleType = "TRAIN", service = "特快", headsign = "南京",
                stopCount = 3,
                stops = listOf(
                    BackendTransitStop("苏州", scheduledArrivalTime = "2026-12-28T23:55:00+08:00"),
                    BackendTransitStop("无锡", scheduledArrivalTime = "2026-12-29T00:12:00+08:00"),
                ),
                scheduledDepartureTime = "2026-12-28T23:30:00+08:00", scheduledArrivalTime = "2026-12-29T01:05:00+08:00",
                departureTimeZone = "Asia/Shanghai", arrivalTimeZone = "Asia/Shanghai",
            ),
            steps[1].transit,
        )
        assertEquals(5700.0, steps[1].durationSeconds, 0.0)
        assertEquals(1 to 0, steps[0].transit?.notices?.size to steps[2].transit?.notices?.size)
        val unknown = TRAIN.replace(""""time":"2330"""", """"time":"" """)
        assertNull(steps("""{"walking":$WALK,"railway":$unknown}""").last().transit?.scheduledDepartureTime)
    }

    @Test
    fun `a taxi takes as long as AMap says`() {
        val taxi = """{"distance":"5902","price":"","drivetime":"780","polyline":"110.05,30.05;110.06,30.06"}"""
        val last = steps("""{"bus":{"buslines":[${metro()}]},"taxi":$taxi}""").last()
        assertEquals("DRIVE" to 780.0, last.travelMode to last.durationSeconds)
    }

    @Test
    fun `what the older interface knows of a line stands with its ride, and whether it matters there`() {
        val notices = readLineNotices(
            json(
                """{"route":{"transits":[
                {"emergency":{"linetype":"1","ldescription":"地铁1号线停运","busid":"line-1","busname":"地铁1号线"}},
                {"emergency":{"linetype":"2","ldescription":"地铁4号线延时运营","busid":"line-4","busname":"地铁4号线"}},
                {"emergency":{"ldescription":"运营信息","busid":"line-2"}},
                {"emergency":{"linetype":"1","ldescription":[],"busid":"line-5"}},{"emergency":[]},"odd"]}}""",
            ),
        )
        assertEquals(setOf("line-1", "地铁1号线", "line-4", "地铁4号线", "line-2"), notices.keys)
        assertEquals(false, notices["line-2"]?.affectsRide)
        val sameName = metro("id" to "\"line-3\"", "name" to "\"地铁4号线(南站--北站(东区))\"")
        val other = metro("id" to "\"line-9\"", "name" to "\"14路(甲--乙)\"")
        val rides = steps("""{"bus":{"buslines":[${metro()},$sameName,$other]}}""", notices = notices)
        assertEquals(
            listOf(listOf(BackendTransitNotice("地铁1号线停运", affectsRide = true)), listOf(BackendTransitNotice("地铁4号线延时运营", affectsRide = false)), emptyList()),
            rides.map { it.transit?.notices },
        )
        assertEquals(emptyMap<String, Any>(), readLineNotices(json("{}")))
    }

    private fun steps(vararg segments: String, notices: LineNotices = emptyMap()): List<BackendRouteStep> = readAmapTransit(
        json("""{"route":{"transits":[{"distance":"9300","cost":{"duration":"1440"},"segments":[${segments.joinToString(",")}]}]}}"""),
        LocalDate.of(2026, 12, 28),
        notices,
    ).leg.steps

    private fun metro(vararg changes: Pair<String, String>): String =
        (METRO + changes).entries.joinToString(",", "{", "}") { (name, value) -> "\"$name\":$value" }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private companion object {
        /** As AMap answers: what it does not know is an empty text, and numbers are texts. */
        val METRO = mapOf(
            "id" to "\"line-1\"", "name" to "\"地铁1号线(东站--西站)\"", "type" to "\"地铁线路\"", "distance" to "\"9000\"",
            "cost" to """{"duration":"1200"}""", "polyline" to """{"polyline":"110.01,30.01;110.05,30.05"}""",
            "departure_stop" to """{"name":"钟楼","entrance":{"name":"B东北口","location":"110.01,30.01"}}""",
            "arrival_stop" to """{"name":"公园","exit":{"name":"C口","location":"110.05,30.05"}}""",
            "via_num" to "\"2\"", "via_stops" to """[{"name":"一站"},{"name":"二站"}]""", "bus_time_tips" to "\"\"", "bustimetag" to "\"0\"",
            "station_start_time" to "\"0512\"", "station_end_time" to "\"0001\"",
        )
        const val WALK = """{"distance":"300","cost":{"duration":"240"},"steps":[
            {"instruction":"向东走","distance":"200","polyline":{"polyline":"110,30;110.005,30.005"}},
            {"instruction":"右转","distance":"100","polyline":{"polyline":"110.005,30.005;110.01,30.01"}}]}"""
        const val TRAIN = """{"id":"train-1","time":"5700","name":"T7028(上海-南京)","trip":"T7028","distance":"300041","type":"T字头的特快火车",
            "departure_stop":{"name":"上海","time":"2330"},"arrival_stop":{"name":"南京","time":"0105"},
            "via_stops":[{"name":"苏州","time":"2355"},{"name":"无锡","time":"0012"}]}"""
    }
}
