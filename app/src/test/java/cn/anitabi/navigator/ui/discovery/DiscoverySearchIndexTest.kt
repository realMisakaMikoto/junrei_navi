package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverySearchIndexTest {
    @Test
    fun matchesLocalizedOriginalAndEnglishSubjectNamesWithoutChangingCategories() {
        val index = DiscoverySearchIndex(snapshot())

        listOf(" LOCAL ALPHA ", "original alpha", "ENGLISH ALPHA").forEach { query ->
            val result = index.search(query)
            assertEquals(listOf(101L), result.subjects.map { it.id })
            assertTrue(result.points.isEmpty())
            assertTrue(result.cities.isEmpty())
            assertTrue(result.complete)
        }
    }

    @Test
    fun pointNamesKeepCompositeIdentityWhenRawIdsAreSharedAcrossSubjects() {
        val index = DiscoverySearchIndex(snapshot())

        val result = index.search("synthetic point")
        assertEquals(setOf("101::shared", "102::shared"), result.points.map { it.id }.toSet())
        assertTrue(result.subjects.isEmpty())
        assertTrue(result.cities.isEmpty())
        assertEquals("101::shared", index.search("localized point").points.single().id)
    }

    @Test
    fun pickerUsesLocalizedWorksAndJapaneseStationSpellingWithoutEditingTheHomeQuery() {
        val source = snapshot()
        val station = source.points.first().copy(name = "金沢八景駅内", nameCn = null)
        val index = DiscoverySearchIndex(source.copy(points = listOf(station) + source.points.drop(1)))
        for (query in listOf("金沢八景駅", "金泽八景站", "金澤八景驛")) {
            assertEquals(setOf(station.id), index.pickIds(query))
            assertEquals(station.id, index.search(query).points.single().id)
        }
        assertEquals(setOf(station.id), index.pickIds("english alpha"))
        assertEquals(2, index.pickIds("Test City").size)
        assertTrue(index.pickIds("!?").isEmpty())
    }

    @Test
    fun cityResultsCollectAllAssociatedSubjectPointsWithoutInventingBoundaries() {
        val result = DiscoverySearchIndex(snapshot()).search(" TEST CITY ")

        assertEquals("Test City", result.cities.single().name)
        assertEquals(setOf("101::shared", "102::shared"), result.cities.single().pointIds)
        assertTrue(result.subjects.isEmpty())
        assertTrue(result.points.isEmpty())
    }

    @Test
    fun unloadedPointDetailsAreExcludedAndAnEmptyResultDoesNotClaimCompleteness() {
        val data = snapshot().let { it.copy(
            points = it.points.map { point -> point.copy(detailsVersion = null) },
            loadedPages = emptySet(),
            endVersionVerified = false,
        ) }
        val index = DiscoverySearchIndex(data)

        val result = index.search("synthetic point")
        assertTrue(result.isEmpty)
        assertFalse(result.complete)
        assertEquals(1, index.search("local alpha").subjects.size)
        assertEquals(2, index.search("test city").cities.single().pointIds.size)
    }

    @Test
    fun staleDetailsRemainSearchableButCannotAnnounceACompleteCurrentSearch() {
        val data = snapshot().let { it.copy(
            points = it.points.map { point -> point.copy(detailsVersion = "previous") },
        ) }

        val result = DiscoverySearchIndex(data).search("synthetic point")
        assertEquals(2, result.points.size)
        assertFalse(result.complete)
    }

    @Test
    fun missingPageOrUnverifiedEndVersionKeepsSearchIncomplete() {
        val data = snapshot()
        listOf(data.copy(loadedPages = emptySet()), data.copy(endVersionVerified = false)).forEach {
            val result = DiscoverySearchIndex(it).search("no synthetic match")
            assertTrue(result.isEmpty)
            assertFalse(result.complete)
        }
        assertTrue(DiscoverySearchIndex(data).search("no synthetic match").complete)
    }

    @Test
    fun completenessFollowsTheSnapshotWhoseNamesWereTakenOver() {
        val unverified = snapshot().copy(endVersionVerified = false)
        val index = DiscoverySearchIndex(unverified)

        assertFalse(index.search("alpha").complete)
        val current = DiscoverySearchIndex(unverified.copy(endVersionVerified = true), index).search("alpha")
        assertTrue(current.complete)
        assertEquals(listOf(101L), current.subjects.map { it.id })
    }

    @Test
    fun blankQueryDoesNotDumpEveryCategoryAndRetainsCompleteness() {
        val index = DiscoverySearchIndex(snapshot())

        val result = index.search(" \n\t ")
        assertTrue(result.isEmpty)
        assertTrue(result.complete)
        assertFalse(DiscoverySearchIndex(snapshot().copy(endVersionVerified = false)).search("").complete)
    }

    @Test(expected = CancellationException::class)
    fun cancelledSearchStopsBeforePublishingPartialResults() {
        DiscoverySearchIndex(snapshot()).search("synthetic") { throw CancellationException() }
    }

    @Test(expected = CancellationException::class)
    fun cancelledIndexBuildStopsBeforePublishingSearchEntries() {
        DiscoverySearchIndex(snapshot()) { throw CancellationException() }
    }

    @Test
    fun theNameThatWasTypedComesFirstThenNamesThatBeginWithIt() {
        val index = DiscoverySearchIndex(works(
            work(1, "Twilight Harbor", places = 9),
            work(2, "The Light Harbor", places = 1),
            work(3, "Lighthouse", places = 2),
            work(4, "Light", places = 1),
            work(5, "Light Town", places = 5),
        ))

        assertEquals(listOf(4L, 5L, 3L, 2L, 1L), index.search("light").subjects.map { it.id })
    }

    @Test
    fun citiesFollowTheSameOrderAndAreOneRowHoweverTheyAreWritten() {
        val index = DiscoverySearchIndex(works(
            work(1, "A", city = "西青沢市", places = 9),
            work(2, "B", city = "青沢市", places = 2),
            work(3, "C", city = "青泽市", places = 3),
            work(4, "D", city = "青沢市", places = 1),
            work(5, "E", city = "青澤", places = 1),
        ))

        val cities = index.search("青泽").cities

        assertEquals(listOf("青澤", "青沢市", "西青沢市"), cities.map { it.name })
        assertEquals(6, cities[1].pointIds.size)
    }

    /** Its row says how many works it has, so the order goes by the same number. */
    @Test
    fun amongEqualCitiesTheOneWithMoreWorksComesFirst() {
        val index = DiscoverySearchIndex(works(
            work(1, "A", places = 9, city = "青沢北"),
            work(2, "B", places = 1, city = "青沢南"),
            work(3, "C", places = 1, city = "青沢南"),
        ))

        assertEquals(listOf("青沢南" to 2, "青沢北" to 1), index.search("青沢").cities.map { it.name to it.workCount })
    }

    @Test
    fun aCityIsOnlyFoundWhenThereIsAPlaceToShowInIt() {
        val index = DiscoverySearchIndex(works(work(1, "A", city = " 青沢市 ", places = 1), work(2, "B", city = "青浜市", places = 0)))

        assertEquals(listOf("青沢市"), index.search("青").cities.map { it.name })
    }

    @Test
    fun amongEqualPlacesTheNearestToTheMiddleOfTheMapComesFirst() {
        val index = DiscoverySearchIndex(places("North Bridge" to 40.0, "Bridge B" to 10.0, "Bridge C" to 30.0, "Bridge D" to 21.0))

        val nearest = index.search("bridge", near = GeoPoint(20.0, 0.0)).points.map { it.name }

        assertEquals(listOf("Bridge D", "Bridge B", "Bridge C", "North Bridge"), nearest)
        // Without a map to go by they stay in the order of the data.
        assertEquals(listOf("Bridge B", "Bridge C", "Bridge D", "North Bridge"), index.search("bridge").points.map { it.name })
    }

    @Test
    fun everyWayToWriteANameFindsIt() {
        val index = DiscoverySearchIndex(places("青ヶ沢駅・北口" to 0.0))

        listOf("青泽驿", "青之澤驛", "青が沢駅 北口", "青ヶ沢駅(北口)", "北 口").forEach { assertEquals(it, 1, index.search(it).points.size) }
        assertTrue(index.search("青沢橋").isEmpty)
    }

    @Test
    fun marksAloneFindNothing() {
        val index = DiscoverySearchIndex(places("★ ・ ★" to 0.0, "Bridge・A" to 0.0))

        listOf("・", "★", "...", "\uD83D\uDE00").forEach { assertTrue(it, index.search(it).isEmpty) }
    }

    @Test
    fun resultsNameTheTextTheyBelongTo() {
        val index = DiscoverySearchIndex(snapshot())

        assertEquals("local alpha", index.search(" local alpha ").query)
        assertEquals("nothing like it", index.search("nothing like it").query)
        assertEquals("・", index.search("・").query)
    }

    @Test
    fun namesFoldedForAnEarlierPageAreTakenOverAndNewOnesAdded() {
        val whole = places("Bridge A" to 0.0, "Bridge B" to 0.0, "Bridge C" to 0.0)
        val bare = whole.points.map { it.copy(name = null, detailsVersion = null) }
        val first = whole.copy(points = listOf(whole.points[0], bare[1], bare[2]))
        val second = first.copy(points = listOf(first.points[0], whole.points[1], first.points[2]))

        val before = DiscoverySearchIndex(first)
        val after = DiscoverySearchIndex(second, before)

        assertEquals(listOf("Bridge A"), before.search("bridge").points.map { it.name })
        assertEquals(listOf("Bridge A", "Bridge B"), after.search("bridge").points.map { it.name })
        // A list that got shorter or changed its order must not leave a name with the wrong place.
        val shuffled = DiscoverySearchIndex(whole.copy(points = whole.points.reversed().drop(1)), DiscoverySearchIndex(whole))
        assertEquals(listOf("Bridge B", "Bridge A"), shuffled.search("bridge").points.map { it.name })
        assertEquals("Bridge B", shuffled.search("bridge b").points.single().name)
    }

    private fun work(id: Long, name: String, places: Int, city: String? = null) =
        DiscoverySubject(Anime(id, name), city = city, pointIds = List(places) { "$id::p$it" })

    private fun works(vararg works: DiscoverySubject) =
        DiscoverySnapshot(version = "fixture", modified = 1, pageSize = 100, subjects = works.toList(), points = emptyList())

    /** Places of one work, each with its latitude. */
    private fun places(vararg places: Pair<String, Double>) = works(work(1, "Work", places.size)).copy(
        points = places.mapIndexed { index, (name, latitude) ->
            DiscoveryPoint(1, "p$index", GeoPoint(latitude, 0.0), name = name, detailsVersion = "fixture")
        },
    )

    private fun snapshot(): DiscoverySnapshot {
        // Entirely synthetic names, coordinates, IDs, and city membership.
        val points = listOf(
            DiscoveryPoint(101, "shared", GeoPoint(0.0, 0.0), name = "Synthetic Point A",
                nameCn = "Localized Point A", detailsVersion = "fixture"),
            DiscoveryPoint(102, "shared", GeoPoint(0.0, 1.0), name = "Synthetic Point B",
                detailsVersion = "fixture"),
        )
        return DiscoverySnapshot(
            version = "fixture", modified = 1, pageSize = 2,
            subjects = listOf(
                DiscoverySubject(Anime(101, "Original Alpha", "Local Alpha"),
                    city = "Test City", pointIds = listOf("101::shared"), englishName = "English Alpha"),
                DiscoverySubject(Anime(102, "Original Beta"), city = "Test City",
                    pointIds = listOf("102::shared", "102::shared")),
            ),
            points = points, loadedPages = setOf(0), endVersionVerified = true,
        )
    }

    @Test
    fun bangumiWorkSelectionUsesExactIndexCoordinatesAndRawIds() {
        val data = snapshot()
        val selected = requireNotNull(data.subjectSelection(101))
        assertEquals("shared", selected.points.single().id)
        assertEquals(data.points.first().coordinate, selected.points.single().coordinate)
        assertEquals(101L, selected.anime.subjectId)
        assertEquals(1, selected.expectedPointCount)
        assertTrue(data.subjectSelection(999) == null)
    }
}
