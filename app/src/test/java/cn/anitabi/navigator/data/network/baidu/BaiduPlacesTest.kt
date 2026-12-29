package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.backend.*
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import cn.anitabi.navigator.ui.baidu.trustedMapPage
import cn.anitabi.navigator.ui.baidu.originalPlacePage
import cn.anitabi.navigator.ui.baidu.httpsMapRedirect
import cn.anitabi.navigator.ui.baidu.placeSearchPage
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class BaiduPlacesTest {
    private val target = GeoPoint(23.0,113.27)
    private val map = Bd09.project(target)
    private val row = """{"name":"<b>广州南站</b>","addr":"东广场","x":${map.x},"y":${map.y}}"""
    private val success = """{"result":{"type":7},"content":[$row,$row]}"""
    private val challenge = """{"result":{"anti_session":{"need_recaptcha":true}}}"""
    private val verification = BaiduVerification()
    private var now = 0L

    @Test fun oneTapRequestsTheOriginalPublicSearchOnlyAndNeverTheServer() = runBlocking {
        val phone = BaiduPlaces({ TerritoryRegion.MAINLAND_CHINA }, { true })
        val api = PlaceSearch({ RouteSource.OFFICIAL }, phone::find) { error("server route") }
        val search = async { api.find("  广州南站 ", PlaceSource.BAIDU, verification) }
        val check = withTimeout(3_000) { verification.pending.filterNotNull().first() }
        assertFalse(check.task.route)
        assertEquals("广州南站", check.task.page.queryParameter("query"))
        assertEquals("全国", check.task.page.queryParameter("region"))
        assertEquals("html", check.task.page.queryParameter("output"))
        assertFalse(check.finish(CheckDecision.UseAmap))
        assertTrue(check.startOnce())
        assertTrue(check.finish(CheckDecision.PlaceList("[$row,$row]")))
        assertFalse(check.startOnce())
        val answer = search.await().places.single()
        assertEquals("广州南站", answer.name)
        assertEquals("东广场", answer.address)
        assertEquals(target.latitude, answer.coordinate.latitude, 1e-5)
    }

    @Test fun aCityRetryChangesOnlyTheRegionAndLeavesTheQueryIntact() {
        val original = BaiduTask.place("A/B #12 & +").page
        val changed = placeSearchPage(original, " 广州 ").toHttpUrl()
        assertEquals("广州", changed.queryParameter("region"))
        assertEquals(original.queryParameter("query"), changed.queryParameter("query"))
        assertEquals(original.host, changed.host)
        assertEquals(original.encodedPath, changed.encodedPath)
        assertEquals("全国", placeSearchPage(original, "").toHttpUrl().queryParameter("region"))
    }

    @Test fun nonMainlandResultsStayOutOfTheList() = runBlocking {
        val phone = BaiduPlaces({ TerritoryRegion.HONG_KONG_SAR }, { true })
        val query = async { phone.find("广场", verification) }
        val page = withTimeout(3_000) { verification.pending.filterNotNull().first() }
        assertTrue(page.startOnce())
        page.finish(CheckDecision.PlaceList("[$row]"))
        assertTrue(query.await().places.isEmpty())
    }

    @Test fun refusedSearchDoesNotOpenAnotherPageDuringTheCooldown() = runBlocking {
        val phone = BaiduPlaces({ TerritoryRegion.MAINLAND_CHINA }, { true })
        val query = async { phone.find("广场", verification) }
        val page = withTimeout(3_000) { verification.pending.filterNotNull().first() }
        page.failPlace(cn.anitabi.navigator.data.network.web.MapFailure.Kind.REFUSED)
        assertEquals(PlaceSearchStatus.CHECK_REQUIRED, query.await().status)
        assertEquals(PlaceSearchStatus.CHECK_REQUIRED, withTimeout(2_000) { phone.find("车站", verification) }.status)
        assertNull(verification.pending.value)
    }

    @Test fun aLongHumanWaitIsNotANetworkTimeout() = runBlocking {
        val route = BaiduTask.route(cn.anitabi.navigator.core.model.TravelMode.WALK, target, GeoPoint(23.1, 113.25))
        val session = BaiduSession(route, MapTransport { challenge }, MapLimit(1, 2),
            verification, { true }, { now })
        val result = async { session.get(route.page) }
        val check = withTimeout(3_000) { verification.pending.filterNotNull().first() }
        now += 180_000
        assertEquals(12_000, session.remaining())
        check.startOnce()
        check.finish(CheckDecision.Answer(success))
        assertEquals(7, result.await().type)
        assertEquals(12_000, session.remaining())
    }

    @Test fun cancellingAnOldWordDiscardsTheOldPromptEvenAfterTheSameWordReturns() = runBlocking {
        val api = BaiduPlaces({ TerritoryRegion.MAINLAND_CHINA }, { true }, MapLimit(10,10))
        val old = async { api.find("同名车站", verification) }
        val first = withTimeout(3_000) { verification.pending.filterNotNull().first() }
        old.cancelAndJoin()
        val fresh = async { api.find("同名车站", verification) }
        val pending = withTimeout(3_000) { verification.pending.filterNotNull().first() }
        assertNotSame(first, pending)
        assertFalse(first.startOnce())
        assertFalse(first.finish(CheckDecision.Answer(success)))
        pending.finish(CheckDecision.Cancel)
        assertEquals(PlaceSearchStatus.CHECK_REQUIRED, fresh.await().status)
    }

    @Test fun onlyExactMapHostsCanOpenAsTheTopPage() {
        assertTrue(trustedMapPage(BaiduTask.place("字/# 空格").page.toString()))
        for (address in listOf("http://map.baidu.com", "https://map.baidu.com.evil.tld", "javascript:alert(1)",
            "file:///x", "https://bad@map.baidu.com/", "https://map.baidu.com:123/", "https://map.baidu.com\\@invalid/")) {
            assertFalse(address, trustedMapPage(address))
        }
    }

    @Test fun onlyTheOriginalOfficialListCanBringResultsBack() {
        val root = "https://map.baidu.com/mobile/webapp/place/list/"
        val link = root + "qt=s&wd=A%2FB%20%26%20%2B&c=0/"
        assertTrue(originalPlacePage(link, "A/B & +"))
        assertFalse(originalPlacePage(link, "B"))
        assertFalse(originalPlacePage(link + "#place/detail", "A/B & +"))
        assertFalse(originalPlacePage(root + "wd=a&wd=a", "a"))
        assertFalse(originalPlacePage("https://map.baidu.com/search/?wd=a", "a"))
        assertEquals(link, httpsMapRedirect(link.replace("https:", "http:")))
        assertNull(httpsMapRedirect("http://map.baidu.com:443/"))
        assertNull(httpsMapRedirect("http://map.baidu.com.evil.example/"))
        assertNull(httpsMapRedirect("http://map.baidu.com@evil.example/"))
    }
}
