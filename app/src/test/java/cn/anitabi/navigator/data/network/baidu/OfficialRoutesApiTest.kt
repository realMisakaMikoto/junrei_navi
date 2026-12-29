package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.*
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class OfficialRoutesApiTest {
    private val points = listOf(GeoPoint(39.9042, 116.4074), GeoPoint(39.905, 116.42))
    private val verification = BaiduVerification()
    private val server = TestRoutes { provider ->
        BackendRouteResponse(20.0, 100.0, provider = provider, coordinateSystem = CoordinateSystem.WGS84, regionDataVersion = "regions")
    }
    private val starts = AtomicInteger()
    private val source = MutableStateFlow(RouteSource.OFFICIAL)
    private var version: String? = "regions"
    private var region = TerritoryRegion.MAINLAND_CHINA
    private var enabled = true
    private val challenge = """{"result":{"anti_session":{"need_recaptcha":true}}}"""

    private fun service(reply: suspend (Int) -> String): RoutesApi = SelectedRoutesApi(
        source = { source.value }, sourceChanges = source,
        official = {
            OfficialRoutesApi(
                server, MapTransport { reply(starts.incrementAndGet()) }, verification, { version }, { region },
                official = { source.value == RouteSource.OFFICIAL }, enabled = { enabled }, limit = MapLimit(30, 100),
            )
        },
        ownKeys = { error("wrong service") }, ownServer = { error("wrong service") },
    )

    private suspend fun RoutesApi.plan(
        locations: List<GeoPoint> = points,
        mode: TravelMode = TravelMode.WALK,
        provider: MapProvider = MapProvider.AMAP,
        preference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    ) = route(
        mode, locations, expectedProvider = provider, expectedCoordinateSystem = CoordinateSystem.WGS84,
        transitRoutingPreference = preference,
    )

    private suspend fun prompt(except: PendingCheck? = null) = withTimeout(3_000) {
        verification.pending.first { it != null && it !== except }!!
    }

    @Test fun aRouteCheckWaitsForThePersonAndOnlyConsumesOneResult() = runBlocking {
        val task = async { service { challenge }.plan() }
        val pending = prompt()
        assertTrue(pending.task.route)
        assertFalse(pending.task.navigation)
        assertFalse(pending.finish(CheckDecision.Answer("unrequested")))
        assertFalse(task.isCompleted)
        assertTrue(server.requests.isEmpty())
        assertTrue(pending.startOnce())
        assertFalse(pending.startOnce())
        assertTrue(pending.finish(CheckDecision.Answer(baiduFixture("walk"))))
        assertFalse(pending.finish(CheckDecision.UseAmap))
        assertEquals(MapProvider.BAIDU, task.await().provider)
        assertEquals(1, starts.get())
        assertTrue(server.requests.isEmpty())
        assertNull(verification.pending.value)
    }

    @Test fun timeoutUnavailableOrNoRouteSwitchesOnceForTheWholeBatch() = runBlocking {
        val many = points + listOf(GeoPoint(39.93,116.43), GeoPoint(39.94,116.44))
        for (which in 1..3) {
            starts.set(0)
            val result = service { i ->
                if (i != which) baiduFixture("walk") else when (which) {
                    1 -> throw MapFailure(MapFailure.Kind.UNAVAILABLE)
                    2 -> """{"result":{"type":14,"error":6}}"""
                    else -> "unexpected"
                }
            }.plan(many)
            assertEquals(MapProvider.AMAP, result.provider)
            assertEquals(which, server.requests.size)
            assertNull(verification.pending.value)
        }
    }

    @Test fun evenAnEarlierSiblingFailureCannotBypassThePrompt() = runBlocking {
        val request = async {
            service { if (it == 1) throw MapFailure() else challenge }.plan(points + GeoPoint(39.93,116.43))
        }
        val check = prompt()
        assertTrue(server.requests.isEmpty())
        assertTrue(check.finish(CheckDecision.UseAmap))
        assertEquals(MapProvider.AMAP, request.await().provider)
        assertEquals(listOf(MapProvider.AMAP), server.requests)
    }

    @Test fun failedContinuationOffersAnExplicitChoiceAndNeverLoops() = runBlocking {
        val request = async { service { challenge }.plan() }
        val first = prompt()
        first.startOnce()
        first.finish(CheckDecision.Answer(challenge))
        val manual = prompt(first)
        assertNull(manual.resumeUrl)
        assertFalse(manual.startOnce())
        assertTrue(server.requests.isEmpty())
        manual.finish(CheckDecision.Cancel)
        request.join()
        assertTrue(request.isCancelled)
        assertTrue(server.requests.isEmpty())
        assertNull(verification.pending.value)
    }

    @Test fun switchAwayAndLateReplyCannotCallAnotherProvider() = runBlocking {
        val request = async { service { challenge }.plan() }
        val pending = prompt()
        source.value = RouteSource.OWN_KEYS
        withTimeout(2_000) { request.join() }
        assertTrue(request.isCancelled)
        assertNull(verification.pending.value)
        source.value = RouteSource.OFFICIAL
        assertFalse(pending.startOnce())
        assertFalse(pending.finish(CheckDecision.UseAmap))
        assertTrue(server.requests.isEmpty())
    }

    @Test fun remoteStopWhileWaitingCannotSilentlySendLocations() = runBlocking {
        val request = async { service { challenge }.plan() }
        val pending = prompt()
        enabled = false
        assertFalse(pending.startOnce())
        request.join()
        assertTrue(request.isCancelled)
        assertTrue(server.requests.isEmpty())
        assertEquals(MapProvider.AMAP, service { error("disabled") }.plan().provider)
    }

    @Test fun outdatedNavigationCannotResume() = runBlocking {
        var current = true
        val request = async(RerouteCheck { current }) { service { challenge }.plan() }
        val pending = prompt()
        assertTrue(pending.task.navigation)
        current = false
        pending.finish(CheckDecision.UseAmap)
        request.join()
        assertTrue(request.isCancelled)
        assertTrue(server.requests.isEmpty())
    }

    @Test fun preferencesGoogleAndJapanNeverQueryBaidu() = runBlocking {
        val api = service { error("must stay on server") }
        for (provider in listOf(MapProvider.GOOGLE, MapProvider.TRANSITOUS)) {
            assertEquals(provider, api.plan(mode = TravelMode.TRANSIT, provider = provider).provider)
        }
        for (preference in TransitRoutingPreference.entries.drop(1)) {
            assertEquals(MapProvider.AMAP, api.plan(mode = TravelMode.TRANSIT, preference = preference).provider)
        }
        assertEquals(0, starts.get())
    }

    @Test fun invalidOrUnclassifiedRequestsCannotFallThrough() = runBlocking {
        val api = service { error("invalid request") }
        val invalid = runCatching { api.plan(points.take(1)) }.exceptionOrNull()
        assertTrue(invalid is ApiException.InvalidArgument)
        version = null
        assertTrue(runCatching { api.plan() }.exceptionOrNull() is ApiException.RegionDataOutdated)
        version = "regions"
        region = TerritoryRegion.OTHER
        assertTrue(runCatching { api.plan() }.exceptionOrNull() is ApiException.MixedMapProviders)
        assertTrue(server.requests.isEmpty())
        assertEquals(0, starts.get())
    }
}
