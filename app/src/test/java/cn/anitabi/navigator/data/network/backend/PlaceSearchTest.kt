package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.ui.journal.searchLink
import cn.anitabi.navigator.ui.planner.spareTimeText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PlaceSearchTest {
    @Test fun onlyTypedTextAndChosenProviderTravelThroughAuthenticatedSearch() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = PlaceSearch({ RouteSource.OFFICIAL }) {
                BackendApi(
                    httpClient = ApiHttpClient(UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org")),
                    tokenProvider = { "session" }, baseUrl = server.url("/").toString(),
                    regionDataVersion = { "map" }, appVersion = "0.6.2",
                )
            }
            server.enqueue(MockResponse().setBody("""{"source":"GOOGLE","status":"OK","places":[
                {"name":"集合点","address":"测试街 1 号","coordinate":{"latitude":35.0,"longitude":139.0}}]}"""))
            val found = client.find("  测试街 1 号  ", PlaceSource.GOOGLE)
            val post = server.takeRequest()
            assertEquals("/v3/places/search", post.path)
            assertEquals("Bearer session", post.getHeader("Authorization"))
            assertEquals("map", post.getHeader(BackendApi.REGION_DATA_VERSION_HEADER))
            assertEquals("0.6.2", post.getHeader(BackendApi.APP_VERSION_HEADER))
            val body = Json.parseToJsonElement(post.body.readUtf8()).jsonObject
            assertEquals(setOf("source", "query"), body.keys)
            assertEquals("\"测试街 1 号\"", body["query"].toString())
            assertEquals(139.0, found.places.single().point.longitude, 0.0)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun anotherServerOrEmptySearchDoesNotEvenCreateTheOfficialClient() {
        var opened = false
        var source = RouteSource.OWN_KEYS
        val client = PlaceSearch({ source }) { opened = true; error("unused") }
        for (choice in listOf(RouteSource.OWN_KEYS, RouteSource.OWN_SERVER)) {
            source = choice
            assertFalse(client.available)
            assertThrows(ApiException.BackendUnavailable::class.java) {
                runBlocking { client.find("meeting", PlaceSource.GOOGLE) }
            }
        }
        source = RouteSource.OFFICIAL
        assertThrows(ApiException.InvalidArgument::class.java) { runBlocking { client.find("   ", PlaceSource.BAIDU) } }
        assertFalse(opened)
    }

    @Test fun responseCannotSwapProvidersOrReturnInvalidCoordinates() {
        val ask = PlaceQuery("临时会面", PlaceSource.GOOGLE)
        val result = PlaceResults(PlaceSource.GOOGLE, PlaceSearchStatus.OK,
            listOf(FoundPlace("街角", null, BackendCoordinate(35.0, 139.0))))
        assertEquals(result, result.checked(ask))
        assertThrows(ApiException.InvalidResponse::class.java) { result.checked(ask.copy(source = PlaceSource.BAIDU)) }
        assertThrows(ApiException.InvalidResponse::class.java) { result.copy(status = PlaceSearchStatus.CHECK_REQUIRED).checked(ask) }
        assertThrows(ApiException.InvalidResponse::class.java) {
            result.copy(places = listOf(FoundPlace("x", null, BackendCoordinate(140.0, 42.0)))).checked(ask)
        }
    }

    @Test fun openingTheOriginalMapEncodesTheWholeQuery() {
        val term = "A/B & C#2"
        assertEquals("https://map.baidu.com/search/A%2FB%20%26%20C%232", PlaceSource.BAIDU.searchLink(term))
        assertEquals("https://www.google.com/maps/search/?api=1&query=A%2FB%20%26%20C%232", PlaceSource.GOOGLE.searchLink(term))
    }

    @Test fun marginNeverRoundsUpToTheNextMinute() {
        assertEquals("不足 1 分", 55L.spareTimeText())
        assertEquals("2 分", 179L.spareTimeText())
    }
}
