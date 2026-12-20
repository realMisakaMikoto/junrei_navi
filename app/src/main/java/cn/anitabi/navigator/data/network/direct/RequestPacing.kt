package cn.anitabi.navigator.data.network.direct

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val WINDOW_MILLIS = 1_000L
private const val NANOS_PER_MILLI = 1_000_000L

/** Spaces request starts so that at most [maximumStarts] begin in any one-second window. */
internal class StartLimiter(
    private val maximumStarts: Int,
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val turns = Mutex()
    private var recentStarts = emptyList<Long>()

    init {
        require(maximumStarts > 0) { "At least one start a second is needed" }
    }

    suspend fun awaitTurn() = turns.withLock {
        while (true) {
            val now = clock()
            recentStarts = recentStarts.filter { now - it < WINDOW_MILLIS }
            if (recentStarts.size < maximumStarts) {
                recentStarts = recentStarts + now
                return@withLock
            }
            pause((recentStarts.first() + WINDOW_MILLIS - now).coerceAtLeast(1L))
        }
    }
}

/** All at once, in order; the first failure cancels the rest. The client decides how many really run. */
internal suspend fun <T, R> List<T>.mapTogether(transform: suspend (T) -> R): List<R> = coroutineScope {
    map { value -> async { transform(value) } }.awaitAll()
}
