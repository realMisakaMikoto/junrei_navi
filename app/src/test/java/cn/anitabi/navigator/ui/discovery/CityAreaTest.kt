package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class CityAreaTest {
    /** A film of one of the works goes abroad, and another work has its last part at the other end of the country. */
    @Test
    fun `what the works of a city show elsewhere is no part of it`() {
        val inTown = work(1, TOWN, 6) + work(2, TOWN, 4) + work(3, TOWN, 3)
        val abroad = work(2, GeoPoint(51.5, -0.1), 5, from = 100)
        val farAway = work(3, GeoPoint(43.0, 141.3), 2, from = 100)

        assertEquals(inTown.ids(), placesInCity(abroad + inTown + farAway).ids())
    }

    /** Works count the same, whether they have three places or three hundred. */
    @Test
    fun `a work with very many places somewhere else does not move the city there`() {
        val inTown = work(1, TOWN, 3) + work(2, TOWN, 3) + work(3, TOWN, 2)
        val elsewhere = work(3, GeoPoint(34.0, 131.0), 300, from = 100)

        assertEquals(inTown.ids(), placesInCity(elsewhere + inTown).ids())
    }

    /** "北海道" stands among the cities as well. */
    @Test
    fun `a region whose works are spread all over it is framed as a whole`() {
        val region = (0 until 5).flatMap { row -> (0 until 5).map { column -> GeoPoint(42.0 + row * 0.5, 141.0 + column * 0.6) } }
        val spread = region.mapIndexed { index, coordinate -> DiscoveryPoint(index % 5L + 1, "$index", coordinate) }
        val abroad = work(1, GeoPoint(48.9, 2.3), 2, from = 100)

        assertEquals(spread.ids(), placesInCity(spread + abroad).ids())
    }

    @Test
    fun `places close together are shown with what is around them`() {
        val corner = work(1, TOWN, 9)
        val nextQuarter = work(1, GeoPoint(TOWN.latitude + 0.02, TOWN.longitude), 1, from = 100)

        assertEquals((corner + nextQuarter).ids(), placesInCity(corner + nextQuarter).ids())
    }

    @Test
    fun `few places are all shown`() {
        val apart = listOf(DiscoveryPoint(1, "a", GeoPoint(35.0, 135.0)), DiscoveryPoint(2, "a", GeoPoint(35.4, 136.2)))

        assertEquals(apart, placesInCity(apart))
        assertEquals(apart.take(1), placesInCity(apart.take(1)))
        assertEquals(emptyList<DiscoveryPoint>(), placesInCity(emptyList()))
    }

    @Test
    fun `a city at the date line is one city`() {
        val both = listOf(179.99, -179.99, 179.98, -179.98).mapIndexed { index, longitude ->
            DiscoveryPoint(1, "$index", GeoPoint(-16.8, longitude))
        }

        assertEquals(both, placesInCity(both))
    }

    /** [count] places of the work [subjectId], a few streets around [middle]. */
    private fun work(subjectId: Long, middle: GeoPoint, count: Int, from: Int = 0): List<DiscoveryPoint> = List(count) { index ->
        val coordinate = GeoPoint(middle.latitude + index % 7 * 0.004, middle.longitude + index % 5 * 0.004)
        DiscoveryPoint(subjectId, "${from + index}", coordinate)
    }

    private fun List<DiscoveryPoint>.ids() = map { it.id }.toSet()

    private companion object {
        val TOWN = GeoPoint(35.0, 135.75)
    }
}
