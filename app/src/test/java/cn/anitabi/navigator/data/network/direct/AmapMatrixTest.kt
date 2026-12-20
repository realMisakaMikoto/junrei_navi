package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendMatrixElement
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AmapMatrixTest {
    @get:Rule internal val provider = FakeProvider()

    private val near = listOf(GeoPoint(30.0, 110.0), GeoPoint(30.01, 110.0), GeoPoint(30.01, 110.01))
    private val far = GeoPoint(30.2, 110.0)

    private fun matrix(mode: TravelMode, places: List<GeoPoint> = near) = runBlocking {
        AmapClient(provider.http, FakeKeys.all(), AmapOptions(baseUrl = provider.url, startsPerSecond = 1_000))
            .matrix(mode, places)
    }

    private fun answerDistances(result: (index: Int) -> String) = answer { url ->
        amap(""""results":[${url.origins().indices.joinToString(",") { result(it) }}]""")
    }

    private fun answer(distances: (HttpUrl) -> MockResponse) {
        provider.answer = { request -> amapConversionOr(request) { distances(requireNotNull(request.requestUrl)) } }
    }

    private val distanceCalls get() = provider.urls("/v3/distance")

    @Test
    fun `driving asks once for each destination from everywhere else`() {
        answerDistances { """{"distance":"${100 + it}","duration":"${10 + it}"}""" }

        val elements = matrix(TravelMode.DRIVE)

        val sent = near.map { it.amapPair() }
        assertEquals(sent.associateWith { sent - it }, distanceCalls.associate { it.query("destination") to it.origins() })
        assertTrue(distanceCalls.all { it.query("type") == "1" })
        assertEquals(1, provider.urls("/v3/assistant/coordinate/convert").size)
        assertEquals(9, elements.size)
        assertEquals(BackendMatrixElement(0, 0, "OK", 0.0, 0.0), elements.first())
        assertEquals((0..8).map { it / 3 to it % 3 }, elements.map { it.originIndex to it.destinationIndex })
    }

    @Test
    fun `driving without any road is no route and half an answer is a failure`() {
        answerDistances { """{"info":"no road"}""" }
        assertThrows(ApiException.NoRoute::class.java) { matrix(TravelMode.DRIVE) }
        answer { amap(""""results":[]""") }
        assertThrows(ApiException.UpstreamUnavailable::class.java) { matrix(TravelMode.DRIVE) }
        answerDistances { """{"distance":"5"}""" }
        assertThrows(ApiException.UpstreamUnavailable::class.java) { matrix(TravelMode.DRIVE) }
    }

    @Test
    fun `walking measures each pair once and uses it both ways`() {
        answerDistances { """{"distance":"${1_000 + it}","duration":"${800 + it}"}""" }

        val elements = matrix(TravelMode.WALK)

        assertEquals(listOf(1, 2), distanceCalls.map { it.origins().size }.sorted())
        assertTrue(distanceCalls.all { it.query("type") == "3" })
        assertEquals(1_001.0 to 801.0, elements.pair(1, 2))
        for (from in 0..2) for (to in 0..2) assertEquals(elements.pair(from, to), elements.pair(to, from))
    }

    @Test
    fun `cycling takes the walked length at a riding pace`() {
        answerDistances { """{"distance":"4200","duration":"3360"}""" }
        assertEquals(4_200.0 to 1_000.0, matrix(TravelMode.BIKE).pair(0, 1))
    }

    @Test
    fun `a pair too far to walk is estimated and not asked for`() {
        answerDistances { """{"distance":"1500","duration":"1200"}""" }

        val elements = matrix(TravelMode.WALK, listOf(near[0], near[1], far))

        assertEquals(1, distanceCalls.size)
        assertEquals(1_500.0 to 1_200.0, elements.pair(0, 1))
        val (distance, duration) = elements.pair(0, 2)
        val straight = TourOptimizer.haversineMeters(near[0], far)
        assertTrue(abs(distance - straight * 1.3) < straight * 0.01)
        assertTrue(abs(duration - distance / 1.25) <= 1)
    }

    @Test
    fun `a pair without a length is estimated instead of failing the order`() {
        val useless = listOf(
            """{"info":"failed","code":"3"}""", """{"distance":"-1","duration":"-1"}""", """{"distance":"0"}""", """{"distance":[]}""",
        )
        useless.forEach { result ->
            answerDistances { result }
            val (distance, duration) = matrix(TravelMode.WALK).pair(0, 1)
            assertTrue(result, distance in 1_400.0..1_500.0 && duration in 1_100.0..1_200.0)
        }
        answer { amapRefusal("20801") }
        assertTrue(matrix(TravelMode.WALK).all { it.status == "OK" })
    }

    @Test
    fun `a failure of the service is not hidden behind estimates`() {
        answer { amap(""""results":[]""") }
        assertThrows(ApiException.UpstreamUnavailable::class.java) { matrix(TravelMode.WALK) }
        answer { amapRefusal("10044") }
        assertThrows(ApiException.QuotaExhausted::class.java) { matrix(TravelMode.BIKE) }
    }

    @Test
    fun `the same place twice is no distance at all`() {
        answerDistances { """{"distance":"0","duration":"0"}""" }
        assertEquals(0.0 to 0.0, matrix(TravelMode.WALK, listOf(near[0], near[0])).pair(0, 1))
    }

    private fun HttpUrl.origins(): List<String> = query("origins").orEmpty().split("|")

    private fun List<BackendMatrixElement>.pair(from: Int, to: Int): Pair<Double, Double> =
        single { it.originIndex == from && it.destinationIndex == to }
            .let { requireNotNull(it.distanceMeters) to requireNotNull(it.durationSeconds) }
}
