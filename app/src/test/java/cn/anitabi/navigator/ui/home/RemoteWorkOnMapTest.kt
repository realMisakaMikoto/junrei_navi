package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.discovery.DiscoveryParser
import cn.anitabi.navigator.data.discovery.indexFixture
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.search.RemoteWork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteWorkOnMapTest {
    private val snapshot = DiscoveryParser.index(indexFixture(count = 3))
    private val anime = Anime(2, "Synthetic 2")

    @Test
    fun `a card without places gives way to the work once the map knows it`() {
        val empty = RemoteWork(anime, data = PilgrimageData(anime, emptyList(), expectedPointCount = 0))
        for (card in listOf(RemoteWork(anime, loading = true), RemoteWork(anime, failed = true), empty)) {
            assertNull("The map data is not there yet", workNowOnMap(DiscoveryPanel.RemoteWork(2), mapOf(2L to card), null))
            assertEquals(2L, workNowOnMap(DiscoveryPanel.RemoteWork(2), mapOf(2L to card), snapshot))
        }
    }

    @Test
    fun `a card stays while the user may be choosing from it, and when the map does not know its work`() {
        val place = PilgrimagePoint("a", "Synthetic place", GeoPoint(35.0, 135.0))
        val listed = RemoteWork(anime, data = PilgrimageData(anime, listOf(place), expectedPointCount = 1))
        assertNull(workNowOnMap(DiscoveryPanel.RemoteWork(2), mapOf(2L to listed), snapshot))

        val unknown = RemoteWork(Anime(9, "Synthetic 9"), failed = true)
        assertNull(workNowOnMap(DiscoveryPanel.RemoteWork(9), mapOf(9L to unknown), snapshot))
    }

    @Test
    fun `other cards are left alone`() {
        val failed = mapOf(2L to RemoteWork(anime, failed = true))
        assertNull(workNowOnMap(DiscoveryPanel.Subject(2), failed, snapshot))
        assertNull(workNowOnMap(DiscoveryPanel.Search, failed, snapshot))
        assertNull("A card without its work is closed elsewhere", workNowOnMap(DiscoveryPanel.RemoteWork(2), emptyMap(), snapshot))
    }
}
