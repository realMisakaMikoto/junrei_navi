package cn.anitabi.navigator.core.model

import cn.anitabi.navigator.ui.copy.TripCopy
import org.junit.Assert.assertEquals
import org.junit.Test

class TripWorksTest {
    private val planned = Anime(1, "TEST_ONLY_A", nameCn = "TEST_ONLY_FIRST")
    private val added = Anime(2, "TEST_ONLY_B")
    private val joint = Anime(0, "TEST_ONLY_A + TEST_ONLY_B")

    @Test
    fun `a trip of one work has that one`() =
        assertEquals(listOf(planned), worksOf(planned, places("1::a" to "Place a", "b" to "Place b")))

    @Test
    fun `a stop of another work brings it along, named as any of its places says`() = assertEquals(
        listOf(planned, added),
        worksOf(planned, places("1::a" to "Place a", "2::x" to "Place x", "2::y" to "《TEST_ONLY_B》· Place y")),
    )

    @Test
    fun `a work that none of its places names is another one`() = assertEquals(
        listOf(planned, Anime(2, TripCopy.OTHER_WORK)),
        worksOf(planned, places("1::a" to "Place a", "2::x" to "Place x")),
    )

    @Test
    fun `a trip planned with several works has those of its places in their order`() = assertEquals(
        listOf(added, Anime(1, "TEST_ONLY_FIRST")),
        worksOf(joint, places("2::x" to "《TEST_ONLY_B》· Place x", "1::a" to "《TEST_ONLY_FIRST》· Place a")),
    )

    @Test
    fun `places that tell nothing leave the trip with what it is shown as`() =
        assertEquals(listOf(joint), worksOf(joint, places("a" to "Place a", "TEST_ONLY::b" to "Place b")))

    @Test
    fun `a stored trip names every work, also when its record does not`() {
        val stored = StoredTourV2.from(trip(planned, places("1::a" to "Place a", "2::x" to "《TEST_ONLY_B》· Place x")), null)

        assertEquals(listOf(planned, added), stored.selectedAnimes)
        assertEquals(stored, stored.copy(selectedAnimes = listOf(planned)).withAllWorks())
    }

    @Test
    fun `later stops say their work where the trip goes through more than that one`() {
        val chosen = places("2::x" to "Place x")
        val named = places("2::x" to "《TEST_ONLY_B》· Place x")
        val ofOneWork = trip(planned, places("1::a" to "Place a"))
        val ofBoth = trip(joint, places("1::a" to "《TEST_ONLY_FIRST》· Place a", "2::y" to "《TEST_ONLY_B》· Place y"))

        assertEquals(named, laterStopsOf(added, chosen, ofOneWork))
        assertEquals(named, laterStopsOf(added, chosen, ofBoth))
        assertEquals("they are of the same work", chosen, laterStopsOf(added, chosen, trip(added, places("2::y" to "Place y"))))
        assertEquals("they say it already", named, laterStopsOf(joint, named, ofOneWork))
        assertEquals(chosen, laterStopsOf(added, chosen, trip = null))
    }

    private fun places(vararg named: Pair<String, String>) =
        named.mapIndexed { index, (id, name) -> PilgrimagePoint(id, name, GeoPoint(35.0 + index / 100.0, 139.0)) }

    private fun trip(shown: Anime, places: List<PilgrimagePoint>) = TourPlan(
        id = "TEST_ONLY_TRIP", anime = shown, selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(),
    )
}
