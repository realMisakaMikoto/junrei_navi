package cn.anitabi.navigator.data.series

import cn.anitabi.navigator.data.network.ApiException
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeriesRepositoryTest {
    private val source = FakeSeriesSource().apply {
        (1L..3L).forEach { work(it) }
        link(1, "续集", 2)
        link(2, "前传", 1)
        link(2, "衍生", 3)
    }
    private val cache = MemoryCache()
    private var now = DAY
    private val complete = SeriesGroup(listOf(1, 2), listOf(3), DAY)

    private class MemoryCache(var groups: List<SeriesGroup> = emptyList(), var failing: Boolean = false) : SeriesCache {
        override fun read() = groups
        override fun write(groups: List<SeriesGroup>) {
            if (failing) throw IOException("disk full")
            this.groups = groups
        }
    }

    private fun TestScope.repository() =
        SeriesRepository(source, cache, now = { now }, dispatcher = StandardTestDispatcher(testScheduler))

    private fun offline() { source.beforeLinks = { throw ApiException.Network(IOException("offline")) } }

    @Test fun anAnswerServesEveryMemberWithoutAskingAgain() = runTest {
        val repository = repository()
        assertNull(repository.remembered(1))
        assertEquals(SeriesResult.Found(complete), repository.find(1, source.catalogue()))
        val requests = source.asked.size
        assertEquals(complete, repository.remembered(2))
        assertEquals(SeriesResult.Found(complete), repository.find(2, source.catalogue()))
        assertEquals(requests, source.asked.size)
        assertEquals(listOf(complete), cache.groups)
        // A related work has its own series, which nobody has looked up.
        assertNull(repository.remembered(3))
    }

    @Test fun aGameTwoWorksShareDoesNotJoinThem() = runTest {
        source.work(10, "海边的故事与山里的故事", FakeSeriesSource.GAME)
        source.work(11, "海边的故事")
        source.work(12, "山里的故事")
        source.link(10, "动画", 11)
        source.link(10, "动画", 12)
        source.link(11, "游戏", 10)
        source.link(12, "游戏", 10)
        val repository = repository()
        val fromGame = (repository.find(10, source.catalogue()) as SeriesResult.Found).group
        assertEquals(listOf(10L, 11L, 12L), fromGame.members)
        assertNull(repository.remembered(11))
        val expected = SeriesGroup(listOf(10, 11), related = listOf(12), checkedAtMillis = DAY, story = listOf(11))
        assertEquals(SeriesResult.Found(expected), repository.find(11, source.catalogue()))
        // The same after a restart, read back from the cache.
        val restarted = repository()
        assertEquals(expected, restarted.remembered(11))
        assertEquals(fromGame, restarted.remembered(10))
        assertNull(restarted.remembered(12))
    }

    @Test fun theAnswerOutlivesTheApp() = runTest {
        repository().find(1, source.catalogue())
        assertEquals(complete, repository().remembered(1))
    }

    @Test fun anAnswerExpiresAfterTwoWeeks() = runTest {
        val repository = repository()
        repository.find(1, source.catalogue())
        now += 14 * DAY - 1
        assertEquals(complete, repository.remembered(1))
        now += 1
        assertNull(repository.remembered(1))
        assertEquals(SeriesResult.Found(complete.copy(checkedAtMillis = now)), repository.find(1, source.catalogue()))
    }

    @Test fun anAnswerFromTheFutureIsNotTrusted() = runTest {
        cache.groups = listOf(complete.copy(checkedAtMillis = now + DAY))
        assertNull(repository().remembered(1))
    }

    @Test fun offlineFallsBackToTheOldAnswer() = runTest {
        cache.groups = listOf(complete)
        now += 30 * DAY
        offline()
        assertEquals(SeriesResult.Found(complete), repository().find(1, source.catalogue()))
        assertEquals(listOf(complete), cache.groups)
    }

    @Test fun offlineWithoutAnyAnswerFailsAndIsNotRemembered() = runTest {
        offline()
        val repository = repository()
        assertEquals(SeriesResult.Failed, repository.find(1, source.catalogue()))
        assertEquals(emptyList<SeriesGroup>(), cache.groups)
        source.beforeLinks = {}
        assertEquals(SeriesResult.Found(complete), repository.find(1, source.catalogue()))
    }

    @Test fun aPartialAnswerServesOnceAndIsNotKept() = runTest {
        source.beforeLinks = { if (it == 2L) throw ApiException.Network(IOException("offline")) }
        val partial = SeriesGroup(listOf(1, 2), checkedAtMillis = DAY)
        assertEquals(SeriesResult.Found(partial), repository().find(1, source.catalogue()))
        assertEquals(emptyList<SeriesGroup>(), cache.groups)
    }

    @Test fun aSilentServerIsGivenUpAfterFifteenSeconds() = runTest {
        source.beforeLinks = { awaitCancellation() }
        assertEquals(SeriesResult.Failed, repository().find(1, source.catalogue()))
        assertEquals(15_000L, currentTime)
    }

    @Test fun aFullDiskDoesNotLoseTheAnswer() = runTest {
        cache.failing = true
        val repository = repository()
        repository.find(1, source.catalogue())
        assertEquals(complete, repository.remembered(1))
    }

    @Test fun oneWorkIsLookedUpAtATime() = runTest {
        val gate = CompletableDeferred<Unit>()
        source.beforeLinks = { gate.await() }
        val repository = repository()
        val first = async { repository.find(1, source.catalogue()) }
        val second = async { repository.find(3, source.catalogue()) }
        runCurrent()
        assertEquals(listOf(1L), source.asked)
        gate.complete(Unit)
        assertEquals(SeriesResult.Found(complete), first.await())
        assertEquals(listOf(3L), (second.await() as SeriesResult.Found).group.members)
    }

    @Test fun aCancelledLookupMakesWayForTheNext() = runTest {
        source.beforeLinks = { if (it == 1L) awaitCancellation() }
        val repository = repository()
        val abandoned = launch { repository.find(1, source.catalogue()) }
        runCurrent()
        abandoned.cancelAndJoin()
        assertEquals(listOf(3L), (repository.find(3, source.catalogue()) as SeriesResult.Found).group.members)
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
    }
}
