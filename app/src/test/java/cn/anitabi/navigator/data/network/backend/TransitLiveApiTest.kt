package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.routing.RouteSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TransitLiveApiTest {
    @Test
    fun `only who uses the official server ever makes its client`() = runBlocking {
        var source = RouteSource.OWN_KEYS
        var made = 0
        val api = SelectedTransitLiveApi({ source }) {
            made += 1
            TransitLiveApi { BackendTransitLiveResponse(etaSeconds = 5) }
        }
        assertEquals(BackendTransitLiveResponse(), api.arrival(RIDE))
        source = RouteSource.OWN_SERVER
        assertEquals(BackendTransitLiveResponse(), api.arrival(RIDE))
        assertEquals(0, made)
        source = RouteSource.OFFICIAL
        repeat(2) { assertEquals(5L, api.arrival(RIDE).etaSeconds) }
        assertEquals(1, made)
    }

    private companion object {
        val RIDE = TransitLiveRequest(
            lineName = "156路", departureStop = "天马", arrivalStop = "阳光",
            boarding = BackendCoordinate(28.17, 112.94), alighting = BackendCoordinate(28.15, 112.93),
        )
    }
}
