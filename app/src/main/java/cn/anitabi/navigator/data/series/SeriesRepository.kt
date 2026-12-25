package cn.anitabi.navigator.data.series

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.bangumi.BangumiApi
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Bangumi's public API as the walk reads it. A walk asks for up to a dozen lists, and one that got
 * lost on the way would end it, so what failed for no reason of its own is asked for once more.
 */
internal class BangumiSeriesSource(private val api: BangumiApi) : SeriesSource {
    override suspend fun entry(id: Long): SeriesEntry? =
        twice { api.subject(id) }?.let { SeriesEntry(it.id, it.type, namesOf(it.name, it.nameCn)) }

    override suspend fun links(id: Long): List<SeriesLink>? = twice { api.relatedSubjects(id) }?.map {
        SeriesLink(SeriesEntry(it.id, it.type, namesOf(it.name, it.nameCn)), it.relation)
    }

    private suspend fun <T> twice(ask: suspend () -> T): T {
        try {
            return ask()
        } catch (failure: ApiException) {
            if (failure !is ApiException.Network && failure !is ApiException.Server) throw failure
        }
        delay(SECOND_TRY_MILLIS)
        return ask()
    }

    private fun namesOf(name: String, nameCn: String): List<String> = listOf(name, nameCn).filter(String::isNotBlank)

    private companion object {
        const val SECOND_TRY_MILLIS = 500L
    }
}

/**
 * Answers which works belong together, asking Bangumi only for what this phone does not know.
 * An answer is kept for every work of the same story line, so opening any one of them gives the
 * same series. The same work in another medium is asked about on its own.
 */
class SeriesRepository internal constructor(
    private val source: SeriesSource,
    private val cache: SeriesCache,
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SeriesLookup {
    /** One walk at a time: Bangumi is asked one thing after another, never in bursts. */
    private val walking = Mutex()
    private val loading = Mutex()
    private var groupByMember: Map<Long, SeriesGroup>? = null

    override suspend fun remembered(subjectId: Long): SeriesGroup? = groups()[subjectId]?.takeIf(::isFresh)

    override suspend fun find(subjectId: Long, catalogue: SeriesCatalogue): SeriesResult = walking.withLock {
        val groups = groups()
        groups[subjectId]?.takeIf(::isFresh)?.let { return@withLock SeriesResult.Found(it) }
        val walk = SeriesWalk(source, catalogue, known = { id -> groups[id]?.takeIf(::isFresh) })
        val finished = try {
            withTimeoutOrNull(WALK_TIMEOUT_MILLIS) { walk.run(subjectId) } != null
        } catch (_: ApiException) {
            false
        }
        val found = walk.group(now())
        if (finished) {
            if (subjectId in found.members) keep(found)
            return@withLock SeriesResult.Found(found)
        }
        // Cut short: an old complete answer beats a new partial one, and only complete ones are kept.
        val fallback = groups[subjectId] ?: found.takeIf { it.members.size > 1 || it.related.isNotEmpty() }
        if (fallback != null) SeriesResult.Found(fallback) else SeriesResult.Failed
    }

    private fun isFresh(group: SeriesGroup): Boolean = now() - group.checkedAtMillis in 0 until KEEP_MILLIS

    private suspend fun groups(): Map<Long, SeriesGroup> = loading.withLock {
        groupByMember ?: withContext(dispatcher) { cache.read() }
            .sortedBy { it.checkedAtMillis }
            .flatMap { group -> group.story.map { it to group } }
            .toMap()
            .also { groupByMember = it }
    }

    private suspend fun keep(group: SeriesGroup) {
        val updated = groups() + group.story.map { it to group }
        loading.withLock { groupByMember = updated }
        try {
            withContext(dispatcher) { cache.write(updated.values.distinct()) }
        } catch (_: IOException) {
            // The answer still serves until the app closes; the next one writes the file again.
        } catch (_: SecurityException) {
            // As above.
        }
    }

    private companion object {
        const val KEEP_MILLIS = 14L * 24 * 60 * 60 * 1000
        const val WALK_TIMEOUT_MILLIS = 15_000L
    }
}
