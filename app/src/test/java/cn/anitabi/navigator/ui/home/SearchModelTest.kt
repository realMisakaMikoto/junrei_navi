package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.SearchCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryCity
import cn.anitabi.navigator.ui.discovery.DiscoverySearchResults
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.search.BangumiSearch
import cn.anitabi.navigator.ui.search.BangumiStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic works, places and cities only; no real titles or coordinates. */
class SearchModelTest {
    private val work = subject(1, "Harbour", city = "CityA", points = 2)
    private val other = subject(2, "Lighthouse", city = "CityB", points = 1)
    private val subjects = listOf(work, other).associateBy { it.id }

    /** Everything is there: the index, and the details of every place. */
    private val loaded = DiscoveryState(snapshot(work, other), initialized = true)
    private val home = DiscoveryUiState(data = loaded, recentSubjectIds = listOf(2, 9))

    @Test fun beforeAnythingIsTypedTheWorksSeenLastAndTheCitiesStandThere() {
        val page = searchStartPage(home, subjects)
        assertEquals(listOf(HomeCopy.RECENT, "Lighthouse", HomeCopy.CITIES, "CityA CityB"), page.texts())
        assertEquals("", page.query)
        assertEquals("nothing was looked for", "", page.spoken)
        // The same work may be found as well, so its row here has a key of its own.
        assertEquals("recent:2", page.rows[1].key)
        assertEquals("1 个镜头", workLine((page.rows[1] as SearchRow.Work).subject))
        assertTrue(searchStartPage(DiscoveryUiState(data = DiscoveryState(snapshot(), initialized = true)), emptyMap()).rows.isEmpty())
    }

    @Test fun aCityWrittenInTwoWaysIsOneChip() {
        val works = listOf(subject(1, "A", city = "青沢市"), subject(2, "B", city = "青泽市"), subject(3, "C", city = "青沢市"))
        assertEquals(listOf("青沢市" to 3), citiesToVisit(works).map { it.name to it.workCount })
    }

    @Test fun withoutAMapNoCityLeadsAnywhere() {
        val noMap = home.copy(listMode = true)
        assertEquals(listOf(HomeCopy.RECENT, "Lighthouse"), searchStartPage(noMap, subjects).texts())

        val city = found("city", cities = listOf(DiscoveryCity("CityA", setOf("1::0"), workCount = 1)))
        assertEquals(listOf("城市 · 1", "CityA", ask("city")), page("city", city).texts())
        assertEquals(listOf(SearchCopy.empty("city"), ask("city")), page("city", city, noMap).texts())
    }

    @Test fun whileThePlacesAreMissingThePageSaysWhy() {
        val loading = home.copy(data = DiscoveryState())
        assertEquals(CommonCopy.LOADING, searchStartPage(loading, emptyMap()).texts().first())
        assertEquals(CommonCopy.LOADING, searchStartPage(loading, emptyMap()).spoken)
        assertEquals(listOf(CommonCopy.LOADING, ask("abc")), page("abc", DiscoverySearchResults(), loading).texts())

        val failed = home.copy(data = DiscoveryState(initialized = true, error = DiscoveryError.NETWORK))
        listOf(searchStartPage(failed, emptyMap()), page("abc", DiscoverySearchResults(), failed)).forEach { page ->
            val note = page.rows.first() as SearchRow.Note
            assertEquals(WorkCopy.COULD_NOT_LOAD, note.text)
            assertEquals(SearchRetry.PLACES, note.retry)
            assertEquals(WorkCopy.COULD_NOT_LOAD, page.spoken)
        }
    }

    @Test fun theFirstAnswerIsWaitedForInSilenceAndThenSaidToBeComing() {
        val nothingYet = DiscoverySearchResults()
        assertEquals(listOf(ask("abc")), page("abc", nothingYet).texts())
        assertEquals("", page("abc", nothingYet).spoken)
        val late = page("abc", nothingYet, overdue = true)
        assertEquals(listOf(CommonCopy.LOADING, ask("abc")), late.texts())
        assertEquals(CommonCopy.LOADING, late.spoken)
    }

    @Test fun nothingFoundIsSaidOnlyOfTheTextInTheField() {
        assertEquals(listOf(SearchCopy.empty("abc"), ask("abc")), page("abc", found("abc")).texts())
        assertEquals(SearchCopy.empty("abc"), page("abc", found("abc")).spoken)
        // One letter more, and what was found for the text before says nothing about it.
        assertEquals(listOf(ask("abcd")), page("abcd", found("abc")).texts())
        assertEquals("", page("abcd", found("abc")).spoken)
    }

    @Test fun nothingFoundIsNotSaidWhileBangumiIsAsked() {
        fun rows(status: BangumiStatus, vararg works: Anime) =
            page("abc", found("abc"), bangumi = BangumiSearch("abc", status, works.toList())).texts()
        assertEquals(listOf(SearchCopy.BANGUMI_RESULTS, CommonCopy.LOADING), rows(BangumiStatus.ASKING))
        assertEquals(listOf(SearchCopy.empty("abc"), SearchCopy.BANGUMI_FAILED), rows(BangumiStatus.FAILED))
        assertEquals("it is said once", listOf(SearchCopy.bangumiEmpty("abc")), rows(BangumiStatus.ANSWERED))
        assertEquals(listOf("Bangumi 结果 · 1", "Bridge"), rows(BangumiStatus.ANSWERED, Anime(7, "Bridge")))
    }

    @Test fun whatWasFoundIsListedInGroupsWithTheirNumbers() {
        val results = found("h", listOf(work, other), listOf(place(1, "0", "Pier")), listOf(DiscoveryCity("CityA", setOf("1::0"), workCount = 1)))
        val page = page("h", results)
        assertEquals(
            listOf("作品 · 2", "Harbour", "Lighthouse", "城市 · 1", "CityA", "地点 · 1", "Pier", ask("h")),
            page.texts(),
        )
        assertEquals("h", page.query)
        assertEquals("找到 2 部作品，1 个城市，1 个地点", page.spoken)
        assertEquals("Harbour", (page.rows.first { it is SearchRow.Place } as SearchRow.Place).subtitle)
        assertEquals("找到 1 个地点", page("h", found("h", points = listOf(place(1, "0", "Pier")))).spoken)
        assertEquals("the results of the text before stay, but are not read out again", "", page("ha", results).spoken)
    }

    @Test fun manyResultsOfOneKindDoNotBuryTheOthers() {
        val works = (1L..23L).map { subject(it, "W$it") }
        val places = (1..SEARCH_GROUP_LIMIT + 1).map { place(1, "$it", "P$it") }
        val results = found("x", works, places)
        val short = page("x", results)
        val shown = works.take(SEARCH_GROUP_LIMIT).map { it.name }
        // One place more than the limit takes the room its own "show all" would take.
        val whole = listOf("地点 · ${places.size}") + places.map { it.displayName } + ask("x")
        assertEquals(listOf("作品 · 23") + shown + "显示全部 23 部作品" + whole, short.texts())
        assertEquals("all of them were found", "找到 23 部作品，9 个地点", short.spoken)

        val full = page("x", results, unfolded = setOf(SearchGroup.WORKS))
        assertEquals(listOf("作品 · 23") + works.map { it.name } + whole, full.texts())
        assertEquals("every row that was there keeps its key", short.keys() - "more:WORKS", short.keys().filter { it in full.keys() })
    }

    @Test fun aSharedVenueCountsOnceInSearchButEveryShotCountsInTheSelection() {
        val shots = (1..12).map { place(1, "$it", "SHELTER").copy(detailsVersion = "v1") }
        val result = page("shelter", found("shelter", points = shots))
        assertEquals("找到 1 个地点，12 个镜头", result.spoken)
        assertEquals("已加入 11 个镜头", WorkCopy.addedAll(11))
        assertEquals("已移出 12 个镜头", WorkCopy.removedAll(12))
    }

    @Test fun placesWithOneNameSayWhichShotTheyAre() {
        val places = listOf(
            place(1, "a", "Pier", episode = "3", time = 492.0),
            place(1, "b", "Pier", episode = "3", time = 510.0),
            place(1, "c", "Pier", episode = "OVA"),
            place(1, "d", "Pier", episode = " ", time = 65.0),
            place(1, "e", "Pier", group = "Opening"),
            place(1, "f", "Pier", episode = " ", group = " "),
            // Another work has a pier as well, and another place of this one has a time.
            place(2, "a", "Pier", episode = "1"),
            place(1, "g", "Bench", episode = "2", time = 5.0),
        )
        val lines = page("pier", found("pier", points = places)).rows.filterIsInstance<SearchRow.Place>()
            .associate { it.point.id to it.subtitle }
        assertEquals("第 3 话 · 08:12 · Harbour", lines["1::a"])
        assertEquals("第 3 话 · 08:30 · Harbour", lines["1::b"])
        assertEquals("OVA · Harbour", lines["1::c"])
        assertEquals("01:05 · Harbour", lines["1::d"])
        assertEquals("Opening · Harbour", lines["1::e"])
        assertEquals("Harbour", lines["1::f"])
        assertEquals("Lighthouse", lines["2::a"])
        assertEquals(null, page("bench", found("bench", points = listOf(place(5, "a", "Bench")))).place().subtitle)
    }

    @Test fun aPlaceWhoseNamesakeIsNotShownYetIsStillToldApart() {
        val places = (1..20).map { place(1, "$it", if (it == 1 || it == 20) "Pier" else "Pier $it", episode = "$it") }
        assertEquals("第 1 话 · Harbour", page("pier", found("pier", points = places)).place().subtitle)
    }

    @Test fun whatMayBeMissingIsSaidWithTheReason() {
        val results = found("h", listOf(work), complete = false)
        fun note(data: DiscoveryState) = page("h", results, home.copy(data = data)).rows.first() as? SearchRow.Note
        val part = DiscoveryState(snapshot(work, detailsLoaded = false), initialized = true)

        assertEquals(HomeCopy.PARTIAL, note(part.copy(refreshing = true))?.text)
        assertEquals("they come by themselves", null, note(part.copy(refreshing = true))?.retry)
        assertEquals(SearchCopy.OFFLINE, note(part.copy(error = DiscoveryError.NETWORK))?.text)
        assertEquals(SearchRetry.PLACES, note(part.copy(error = DiscoveryError.NETWORK))?.retry)
        assertEquals(SearchCopy.INCOMPLETE, note(part.copy(error = DiscoveryError.SERVICE))?.text)
        assertEquals(SearchRetry.PLACES, note(part.copy(error = DiscoveryError.SERVICE))?.retry)
        // The last places have just arrived, and in a moment they are among the results.
        assertEquals(null, note(loaded))
        // An update that failed takes nothing from results that are whole.
        val stale = page("h", results.copy(complete = true), home.copy(data = loaded.copy(error = DiscoveryError.NETWORK)))
        assertTrue(stale.rows.none { it is SearchRow.Note })
    }

    @Test fun bangumiAnswersBelowWhatThePhoneFound() {
        val results = found("h", listOf(work))
        val local = listOf("作品 · 1", "Harbour")
        fun page(status: BangumiStatus, vararg works: Anime) = page("h", results, bangumi = BangumiSearch("h", status, works.toList()))

        assertEquals(local + ask("h"), page("h", results).texts())
        val asking = page(BangumiStatus.ASKING)
        assertEquals(local + SearchCopy.BANGUMI_RESULTS + CommonCopy.LOADING, asking.texts())
        assertEquals(CommonCopy.LOADING, asking.spoken)

        val answered = page(BangumiStatus.ANSWERED, Anime(1, "Harbour"), Anime(7, "Bridge", nameCn = "桥"), Anime(8, "Tower"))
        assertEquals(local + listOf("Bangumi 结果 · 3", "Harbour", "桥", "Tower"), answered.texts())
        assertEquals("Bangumi 找到 3 部作品", answered.spoken)
        assertEquals("the title stays where the list was sent", BANGUMI_TITLE_KEY, answered.rows[local.size].key)
        assertEquals("the work shot count or its other name", listOf("2 个镜头", "Bridge", null),
            answered.rows.filterIsInstance<SearchRow.BangumiWork>().map { it.subtitle })

        val none = page(BangumiStatus.ANSWERED)
        assertEquals(local + SearchCopy.bangumiEmpty("h"), none.texts())
        assertEquals(SearchCopy.bangumiEmpty("h"), none.spoken)
    }

    @Test fun aBangumiThatDidNotAnswerCanBeAskedAgain() {
        val reasons = mapOf(BangumiStatus.FAILED to SearchCopy.BANGUMI_FAILED, BangumiStatus.OFFLINE to SearchCopy.BANGUMI_OFFLINE)
        reasons.forEach { (status, text) ->
            val page = page("h", found("h", listOf(work)), bangumi = BangumiSearch("h", status))
            val note = page.rows.last() as SearchRow.Note
            assertEquals(text, note.text)
            assertEquals(SearchRetry.BANGUMI, note.retry)
            assertTrue(note.warning)
            assertEquals(text, page.spoken)
        }
    }

    @Test fun bangumiIsOfferedAgainForAnotherText() {
        val asked = BangumiSearch("h", BangumiStatus.ANSWERED, listOf(Anime(7, "Bridge")))
        val page = page("ha", found("ha", listOf(work)), bangumi = asked)
        assertEquals(listOf("作品 · 1", "Harbour", ask("ha")), page.texts())
        assertEquals("找到 1 部作品", page.spoken)
    }

    @Test fun noTwoRowsHaveOneKey() {
        val works = (1L..12L).map { subject(it, "W$it") }
        val places = (1..12).map { place(1, "$it", "P") }
        val results = found("x", works, places, listOf(DiscoveryCity("bangumi", emptySet(), workCount = 1)), complete = false)
        val part = home.copy(data = DiscoveryState(snapshot(work, detailsLoaded = false), initialized = true, refreshing = true))
        listOf(null, BangumiSearch("x", BangumiStatus.ANSWERED, works.map { it.anime }), BangumiSearch("x")).forEach { bangumi ->
            val keys = page("x", results, part, bangumi).keys()
            assertEquals(keys.distinct(), keys)
        }
        assertFalse(page("x", found("x")).keys().isEmpty())
    }

    private fun page(
        typed: String,
        results: DiscoverySearchResults,
        discovery: DiscoveryUiState = home,
        bangumi: BangumiSearch? = null,
        unfolded: Set<SearchGroup> = emptySet(),
        overdue: Boolean = false,
    ) = searchResultPage(typed, discovery, results, bangumi, subjects, unfolded, overdue)

    private fun ask(query: String) = SearchCopy.searchBangumi(query)

    private fun found(
        query: String,
        works: List<DiscoverySubject> = emptyList(),
        points: List<DiscoveryPoint> = emptyList(),
        cities: List<DiscoveryCity> = emptyList(),
        complete: Boolean = true,
    ) = DiscoverySearchResults(works, points, cities, complete, query)

    private fun subject(id: Long, name: String, city: String? = null, points: Int = 1) =
        DiscoverySubject(Anime(id, name), city = city, pointIds = List(points) { "$id::$it" })

    private fun place(
        subject: Long, id: String, name: String, episode: String? = null, time: Double? = null, group: String? = null,
    ) = DiscoveryPoint(subject, id, GeoPoint(1.0, 2.0), name = name, episode = episode, timecodeSeconds = time, groupName = group)

    private fun snapshot(vararg works: DiscoverySubject, detailsLoaded: Boolean = true) = DiscoverySnapshot(
        "v1", 1, 10, works.toList(),
        works.flatMap { work ->
            work.pointIds.indices.map { place(work.id, "$it", "P$it").copy(detailsVersion = "v1".takeIf { detailsLoaded }) }
        },
        loadedPages = if (detailsLoaded && works.isNotEmpty()) setOf(0) else emptySet(),
        endVersionVerified = detailsLoaded,
    )

    private fun SearchPage.keys(): List<String> = rows.map { it.key }

    private fun SearchPage.place(): SearchRow.Place = rows.filterIsInstance<SearchRow.Place>().first()

    /** The words of every row, as someone reads them down the page. */
    private fun SearchPage.texts(): List<String> = rows.map { row ->
        when (row) {
            is SearchRow.Title -> row.text
            is SearchRow.Note -> row.text
            is SearchRow.NotFound -> row.text
            is SearchRow.Work -> row.subject.name
            is SearchRow.City -> row.city.name
            is SearchRow.CityChips -> row.cities.joinToString(" ") { it.name }
            is SearchRow.Place -> row.point.displayName
            is SearchRow.More -> row.text
            is SearchRow.AskBangumi -> row.text
            is SearchRow.BangumiWork -> row.anime.nameCn ?: row.anime.name
        }
    }
}
