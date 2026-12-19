package cn.anitabi.navigator.data.series

import cn.anitabi.navigator.data.network.ApiException
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic entries in the shapes Bangumi has them. */
class SeriesWalkTest {
    private val source = FakeSeriesSource()

    private suspend fun walk(
        start: Long,
        catalogue: SeriesCatalogue = source.catalogue(),
        known: (Long) -> SeriesGroup? = { null },
    ): SeriesGroup = SeriesWalk(source, catalogue, known).apply { run(start) }.group(nowMillis = 1_000)

    private fun chain(ids: Iterable<Long>) = ids.zipWithNext().forEach { (a, b) ->
        source.link(a, "续集", b)
        source.link(b, "前传", a)
    }

    private fun works(vararg ids: Long) = ids.forEach { source.work(it) }

    @Test fun seasonsAreFoundFromAnyOfThem() = runTest {
        works(1, 2, 3)
        chain(1L..3L)
        for (start in 1L..3L) assertEquals(listOf(1L, 2L, 3L), walk(start).members)
    }

    @Test fun aSeasonWithoutPlacesIsPassedThrough() = runTest {
        works(1, 2, 3)
        chain(1L..3L)
        assertEquals(listOf(1L, 3L), walk(1, source.catalogue(2)).members)
    }

    @Test fun aWorkWithoutRelationsStandsAlone() = runTest {
        works(1)
        assertEquals(SeriesGroup(listOf(1), emptyList(), 1_000), walk(1))
        assertEquals(listOf(1L), source.asked)
    }

    @Test fun aWorkWithoutAPublicPageHasNoSeries() = runTest {
        val catalogue = SeriesCatalogue(mapOf(1L to listOf("海边的故事")))
        assertEquals(listOf(1L), walk(1, catalogue).members)
    }

    @Test fun sideStoriesJoinWithoutBeingAskedAbout() = runTest {
        works(1, 2, 3)
        source.link(1, "番外篇", 2)
        source.link(1, "总集篇", 3)
        assertEquals(listOf(1L, 2L, 3L), walk(1).members)
        assertEquals(listOf(1L), source.asked)
    }

    @Test fun aFilmFindsItsSeriesThroughTheMainStory() = runTest {
        works(1, 2, 3)
        source.link(1, "主线故事", 2)
        source.link(2, "番外篇", 1)
        source.link(2, "续集", 3)
        source.link(3, "前传", 2)
        assertEquals(listOf(1L, 2L, 3L), walk(1).members)
    }

    /** The spin-off names its origin "主线故事", and the origin names it "衍生". */
    @Test fun aSpinOffAndItsOriginAreOnlyRelatedFromBothSides() = runTest {
        works(10, 11, 20, 21)
        chain(10L..11L)
        chain(20L..21L)
        source.link(10, "衍生", 20)
        source.link(20, "主线故事", 10)

        val origin = walk(10)
        assertEquals(listOf(10L, 11L), origin.members)
        assertEquals(listOf(20L), origin.related)
        val spinOff = walk(20)
        assertEquals(listOf(20L, 21L), spinOff.members)
        assertEquals(listOf(10L, 11L), spinOff.related)
    }

    @Test fun worksThatShareACrossoverStayApart() = runTest {
        source.work(1, "海边的故事")
        source.work(2, "山里的故事")
        source.work(3, "大乱斗", FakeSeriesSource.GAME)
        source.link(1, "游戏", 3)
        source.link(3, "动画", 1)
        source.link(3, "动画", 2)
        val group = walk(1)
        assertEquals(listOf(1L), group.members)
        assertEquals(listOf(3L), group.related)
        // The title settles it, so the crossover is never asked about.
        assertEquals(listOf(1L), source.asked)
    }

    @Test fun theSameWorkInAnotherMediumJoinsWithItsOwnStoryLine() = runTest {
        source.work(1, "海边的故事")
        source.work(2, "海边的故事（漫画）", FakeSeriesSource.BOOK)
        source.work(3, "海边的故事 续", FakeSeriesSource.BOOK)
        source.link(1, "书籍", 2)
        source.link(2, "动画", 1)
        source.link(2, "续集", 3)
        assertEquals(listOf(1L, 2L, 3L), walk(1).members)
    }

    @Test fun aSpinOffAnimeReachedThroughTheBookIsOnlyRelated() = runTest {
        source.work(1, "海边的故事")
        source.work(2, "海边的故事", FakeSeriesSource.BOOK)
        source.work(3, "海边的故事 灯塔篇")
        source.link(1, "书籍", 2)
        source.link(2, "动画", 1)
        source.link(2, "动画", 3)
        val group = walk(1)
        assertEquals(listOf(1L, 2L), group.members)
        assertEquals(listOf(3L), group.related)
    }

    @Test fun namesTheMapKnowsHelpToRecogniseAnAdaptation() = runTest {
        source.work(1, "うみべのはなし")
        source.work(2, "海边的故事", FakeSeriesSource.BOOK)
        source.link(1, "书籍", 2)
        assertEquals(listOf(2L), walk(1).related)
        val named = SeriesCatalogue(mapOf(1L to listOf("海边的故事 TV"), 2L to emptyList()))
        assertEquals(listOf(1L, 2L), walk(1, named).members)
    }

    @Test fun aLongStoryStopsAtItsShareOfRequests() = runTest {
        works(*LongArray(30) { it + 1L })
        chain(1L..30L)
        val group = walk(1)
        assertEquals(8, source.asked.size)
        // The last list still names one more part.
        assertEquals((1L..9L).toList(), group.members)
    }

    @Test fun allMediaTogetherStopAtTheTotal() = runTest {
        source.work(1, "海边的故事")
        for (first in 100L..900L step 100) {
            (first..first + 4).forEach { source.work(it, "海边的故事 $it", FakeSeriesSource.BOOK) }
            chain(first..first + 4)
            source.link(1, "书籍", first)
        }
        walk(1)
        assertEquals(12, source.asked.size)
    }

    @Test fun aKnownGroupIsTakenOverWithItsAge() = runTest {
        works(1, 2, 3, 4)
        chain(1L..2L)
        val known = SeriesGroup(listOf(2, 3), related = listOf(4), checkedAtMillis = 400)
        val group = walk(1, known = { id -> known.takeIf { id in it.members } })
        assertEquals(SeriesGroup(listOf(1, 2, 3), listOf(4), 400), group)
        assertEquals(listOf(1L), source.asked)
    }

    @Test fun aWalkThatFailsKeepsWhatItHadFound() = runTest {
        works(1, 2, 3)
        chain(1L..3L)
        source.beforeLinks = { if (it == 2L) throw ApiException.Network(IOException("offline")) }
        val walk = SeriesWalk(source, source.catalogue())
        assertTrue(runCatching { walk.run(1) }.exceptionOrNull() is ApiException)
        assertEquals(listOf(1L, 2L), walk.group(1).members)
    }

    @Test fun relationsThatRunInACircleEnd() = runTest {
        works(1, 2, 3)
        source.link(1, "续集", 2)
        source.link(2, "续集", 3)
        source.link(3, "续集", 1)
        source.link(1, "主线故事", 3)
        assertEquals(listOf(1L, 2L, 3L), walk(1).members)
        assertEquals(3, source.asked.size)
    }
}
