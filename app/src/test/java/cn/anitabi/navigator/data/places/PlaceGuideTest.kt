package cn.anitabi.navigator.data.places

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.ui.discovery.PointAreas
import cn.anitabi.navigator.ui.journal.courtesy
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlaceGuideTest {
    private val path = File("src/main/assets/places/jp")
    private val guide = PlaceGuide { path.parentFile!!.resolve(it).inputStream() }
    private val station = GeoPoint(35.331419, 139.620210)
    private val stage = GeoPoint(35.6619, 139.6698)

    @Test fun shotsAreLocatedIndividuallyAndNeverInheritTheFilingCity() {
        val index = AreaIndex.read(path.resolve("areas.bin").inputStream())
        val work = DiscoverySubject(Anime(1, "Fixture"), city = "世田谷区")
        val shots = listOf(station, stage, GeoPoint(10.0, 11.0)).mapIndexed { i, at -> DiscoveryPoint(1, "$i", at) }
        assertNull(shots.first().asScene(work).city)
        val labels = PointAreas.from(shots, index)
        assertEquals("横滨市金泽区", labels.byId["1::0"])
        assertEquals("世田谷区", labels.byId["1::1"])
        assertFalse(labels.byId.containsKey("1::2"))
        assertEquals(setOf("1::1"), labels.cities.single { it.name == "世田谷区" }.pointIds)
        assertNull(index.city(GeoPoint(0.0, 0.0)))
    }

    @Test fun nameAndProximityAreBothRequiredForHours() = runBlocking {
        val museum = GeoPoint(35.71904, 139.77597)
        val details = requireNotNull(guide.facts("東京国立博物館", museum))
        assertFalse(details.hours.isNullOrBlank())
        assertTrue(details.link!!.startsWith("https://www.openstreetmap.org/way/"))
        assertNull(guide.facts("別の店", museum))
        assertNull(guide.facts("東京国立博物館", station))
        assertNull(details.photo)
        assertFalse(details.stale(LocalDate.parse(GUIDE_DATE)))
        assertTrue(details.stale(LocalDate.parse(GUIDE_DATE).plusYears(1)))
        assertTrue(courtesy("中学校前").contains("学生"))
        assertTrue(courtesy("市立図書館").contains("阅览区"))
    }

    @Test fun nearbyNamesAreApproximateAndNeverBecomeAddresses() {
        val nearby = NearbyNames.read(path.parentFile!!.resolve("world/nearby.bin").inputStream())
        val index = AreaIndex.read(path.resolve("areas.bin").inputStream(), nearby)
        val london = GeoPoint(51.507, -0.128)
        assertNull(index.city(london))
        assertTrue(index.label(london)!!.endsWith("附近"))
        assertEquals("横滨市金泽区", index.label(station))
        assertNull(index.label(GeoPoint(0.0, 0.0)))
    }

    @Test fun nearbyHotelsAndStationsCanBeSelectedSeparately() = runBlocking {
        val shinjuku = GeoPoint(35.690, 139.700)
        val hotels = guide.search("", shinjuku, DestinationType.LODGING, limit = 6)
        assertEquals(6, hotels.size)
        assertTrue(hotels.none { it.station })
        val rail = guide.search("", shinjuku, DestinationType.STATION)
        assertTrue(rail.all { it.station })
        assertTrue(rail.any { it.label == "新宿駅" })
        assertTrue(guide.search("", station, DestinationType.STATION).any { it.label == "金沢八景駅" })
    }

    @Test fun labelsAreSearchableInChineseAndJapanese() = runBlocking {
        for (query in listOf("金泽八景站", "金沢八景駅", "Kanazawa Hakkei", "かなざわはっけい")) {
            val result = guide.search(query, station, DestinationType.STATION)
            assertEquals("金沢八景駅", result.first().label)
            assertTrue(result.all { it.station })
        }
        assertEquals("新宿駅", guide.search("Shinjuku Station", null).first().label)
        val companies = guide.search("新宿", station, DestinationType.STATION).filter { it.label == "新宿駅" }.mapNotNull { it.operator }
        assertTrue(companies.size >= 3)
        assertEquals(companies.distinct(), companies)
        assertEquals("東京駅", guide.search("Tokyo", station, DestinationType.STATION).first().label)
        assertTrue(guide.search("新宿站", station).all { it.station })
        assertTrue(guide.search("", GeoPoint(51.507, -0.128), DestinationType.STATION).any { it.key.startsWith("g") })
        assertTrue(guide.search("", station, limit = 0).isEmpty())
        assertTrue(guide.search("", GeoPoint(0.0, 0.0)).isEmpty())
        assertTrue(PlaceGuide { error("missing") }.search("unknown", null).isEmpty())
    }
}
