package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search on virtual time; every name is invented. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverySearchTest {
    private val snapshots = MutableStateFlow<DiscoverySnapshot?>(null)
    private var middle = GeoPoint(0.0, 0.0)

    @Test
    fun namesAreOnlyFoldedOnceSomeoneSearches() = runTest {
        snapshots.value = snapshot("Bridge A")
        val search = search()
        runCurrent()
        assertEquals(0, snapshots.subscriptionCount.value)

        search.prepare()
        runCurrent()
        assertEquals(1, snapshots.subscriptionCount.value)
    }

    @Test
    fun onlyTheTextThatIsLeftWhenTypingRestsIsLookedFor() = runTest {
        snapshots.value = snapshot("Bridge A", "Bright B")
        val search = search()
        val seen = mutableListOf<String>()
        backgroundScope.launch { search.results.collect { seen += it.query } }

        listOf("b", "br", "bri", "brid").forEach { search.updateQuery(it); advanceTimeBy(50) }
        advanceTimeBy(200)

        assertEquals(listOf("", "brid"), seen)
        assertEquals(listOf("Bridge A"), search.results.value.names())
    }

    @Test
    fun nothingFoundIsOnlySaidWhenNoLetterFollows() = runTest {
        snapshots.value = snapshot("Bridge A")
        val search = search()
        search.updateQuery("bridge")
        advanceTimeBy(200)

        // Letters that are on their way to a character: the list of before stays where it is.
        search.updateQuery("bridge qiao")
        advanceTimeBy(400)
        assertEquals("bridge", search.results.value.query)
        search.updateQuery("bridge a")
        advanceTimeBy(200)
        assertEquals("bridge a", search.results.value.query)

        search.updateQuery("bridge z")
        advanceTimeBy(700)
        assertEquals("bridge z", search.results.value.query)
        assertTrue(search.results.value.isEmpty)
    }

    @Test
    fun anEmptyFieldLeavesNoResultsBehind() = runTest {
        snapshots.value = snapshot("Bridge A")
        val search = search()
        search.updateQuery("bridge")
        advanceTimeBy(200)
        assertEquals(1, search.results.value.points.size)

        search.updateQuery("  ")
        runCurrent()

        assertEquals(DiscoverySearchResults(), search.results.value)
    }

    @Test
    fun placesThatArriveLaterJoinTheResultsOfTheSameText() = runTest {
        val search = search()
        search.updateQuery("bridge")
        advanceTimeBy(1_000)
        // Without any data nobody can say that there is no such place.
        assertEquals("", search.results.value.query)

        snapshots.value = snapshot("Bridge A")
        advanceTimeBy(200)
        assertEquals(listOf("Bridge A"), search.results.value.names())

        snapshots.value = snapshot("Bridge A", "Bridge B")
        advanceTimeBy(200)
        assertEquals("bridge", search.results.value.query)
        assertEquals(listOf("Bridge A", "Bridge B"), search.results.value.names())
    }

    @Test
    fun movingTheMapDoesNotSortTheResultsAgain() = runTest {
        snapshots.value = snapshot("Bridge A", "Bridge B")
        val search = search()
        search.updateQuery("bridge")
        advanceTimeBy(200)
        assertEquals(listOf("Bridge A", "Bridge B"), search.results.value.names())

        // Opening Bridge B moved the map to it, and another place of its work came in.
        middle = GeoPoint(1.0, 0.0)
        search.updateQuery("bridge ")
        snapshots.value = snapshot("Bridge A", "Bridge B", "Bridge C")
        advanceTimeBy(1_000)
        assertEquals(listOf("Bridge A", "Bridge B", "Bridge C"), search.results.value.names())

        search.updateQuery("bridg")
        advanceTimeBy(200)
        assertEquals("Bridge B", search.results.value.names().first())
    }

    private fun TestScope.search() =
        DiscoverySearch(backgroundScope, snapshots, dispatcher = StandardTestDispatcher(testScheduler)) { middle }

    private fun DiscoverySearchResults.names() = points.map { it.name }

    /** One work whose places lie one degree of latitude apart. */
    private fun snapshot(vararg places: String): DiscoverySnapshot {
        val points = places.mapIndexed { index, name ->
            DiscoveryPoint(1, "p$index", GeoPoint(index.toDouble(), 0.0), name = name, detailsVersion = "fixture")
        }
        return DiscoverySnapshot("fixture", 1, 1, listOf(DiscoverySubject(Anime(1, "Work"), pointIds = points.map { it.id })), points)
    }
}
