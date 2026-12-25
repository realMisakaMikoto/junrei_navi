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
    fun `the cover of the work a trip is named after stands for it`() {
        val both = places("2::x" to "《TEST_ONLY_B》· Place x", "1::a" to "《TEST_ONLY_FIRST》· Place a")
        val named = StoredTourV2.from(trip(jointWorkOf(listOf(planned, added)), both), null)
        assertEquals("the way begins with the other work", listOf(2L, 1L), named.selectedAnimes.map { it.subjectId })
        assertEquals(1L, named.namesakeId())

        assertEquals("older trips only say how many works they are of", 2L, StoredTourV2.from(trip(joint, both), null).namesakeId())
        assertEquals(1L, StoredTourV2.from(trip(planned, places("1::a" to "Place a")), null).namesakeId())
        assertEquals(null, StoredTourV2.from(trip(joint, places("a" to "Place a")), null).namesakeId())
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

    @Test
    fun `a trip of several works says how many are left when one is taken out on the way`() {
        val all = places("1::a" to "《TEST_ONLY_A》· a", "2::b" to "《TEST_ONLY_B》· b", "3::c" to "《TEST_ONLY_C》· c")
        val named = jointWorkOf(listOf(Anime(2, "TEST_ONLY_B", imageUrl = COVER), Anime(1, "TEST_ONLY_A"), Anime(3, "TEST_ONLY_C")))
        val before = trip(named, all)
        assertEquals("《TEST_ONLY_B》等 3 部作品", named.nameCn)

        fun nameWith(vararg kept: Int) = before.copy(selectedPoints = kept.map(all::get)).namedAfterItsWorks(before).anime

        assertEquals("nothing is taken out", named, nameWith(2, 1, 0))
        val two = nameWith(0, 1)
        assertEquals("it stays named after the same work", "《TEST_ONLY_B》等 2 部作品", two.nameCn)
        assertEquals(COVER, two.imageUrl)
        assertEquals("《TEST_ONLY_A》等 2 部作品", nameWith(0, 2).nameCn)
        assertEquals("a place stands for a work whose cover is not known", all[0].imageUrl, nameWith(0, 2).imageUrl)
        assertEquals("the last one left names it alone", Anime(2, "TEST_ONLY_B", imageUrl = COVER), nameWith(1))
    }

    @Test
    fun `a stop of one more work counts, and a trip planned with one work keeps its name`() {
        val both = places("1::a" to "《TEST_ONLY_FIRST》· a", "2::b" to "《TEST_ONLY_B》· b")
        val more = both + places("3::c" to "《TEST_ONLY_C》· c")
        val ofBoth = trip(jointWorkOf(listOf(planned, added)), both)

        assertEquals("《TEST_ONLY_FIRST》等 3 部作品", ofBoth.copy(selectedPoints = more).namedAfterItsWorks(ofBoth).anime.nameCn)
        val ofOne = trip(planned, both.take(1))
        assertEquals(planned, ofOne.copy(selectedPoints = both).namedAfterItsWorks(ofOne).anime)
        val older = ofBoth.copy(anime = joint.copy(nameCn = "2 部作品联合巡礼"))
        assertEquals("《TEST_ONLY_FIRST》等 3 部作品", older.copy(selectedPoints = more).namedAfterItsWorks(older).anime.nameCn)
    }

    private fun places(vararg named: Pair<String, String>) =
        named.mapIndexed { index, (id, name) ->
            PilgrimagePoint(id, name, GeoPoint(35.0 + index / 100.0, 139.0), imageUrl = "https://image.anitabi.cn/points/$index/synthetic.jpg")
        }

    private fun trip(shown: Anime, places: List<PilgrimagePoint>) = TourPlan(
        id = "TEST_ONLY_TRIP", anime = shown, selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(),
    )

    private companion object {
        const val COVER = "https://image.anitabi.cn/bangumi/synthetic.jpg"
    }
}
