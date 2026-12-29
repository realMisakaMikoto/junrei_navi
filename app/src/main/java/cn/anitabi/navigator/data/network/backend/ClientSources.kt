package cn.anitabi.navigator.data.network.backend

import android.content.SharedPreferences
import androidx.core.content.edit
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.baidu.StopBaidu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/**
 * Only switches for phone web queries. baiduRoutes is retained for wire compatibility with
 * older clients and does not control the independently authorized Android route SDK.
 */
@Serializable
data class ClientSources(val baiduPlaces: Boolean, val baiduRoutes: Boolean, val chelaile: Boolean)

/** Scoped to the official service. An older server, outage or partial answer never clears a prior stop. */
internal class SourcePolicy(
    private val preferences: SharedPreferences,
    private val load: suspend () -> ClientSources?,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    @Volatile var current = ClientSources(
        preferences.getBoolean("baiduPlaces", true),
        preferences.getBoolean("baiduRoutes", true),
        preferences.getBoolean("chelaile", true),
    )
        private set
    private var checkedAt: Long? = null

    suspend fun watch(source: StateFlow<RouteSource>) {
        source.collectLatest { selected ->
            if (selected == RouteSource.OFFICIAL) {
                while (source.value == selected) {
                    val delayMillis = checkedAt?.let { REFRESH - (elapsed() - it) } ?: 0L
                    if (delayMillis > 0) delay(delayMillis)
                    val latest = try {
                        withTimeoutOrNull(6_000L) { load() }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    checkedAt = elapsed()
                    if (latest != null && source.value == selected && current != latest) {
                        preferences.edit {
                            putBoolean("baiduPlaces", latest.baiduPlaces)
                            putBoolean("baiduRoutes", latest.baiduRoutes)
                            putBoolean("chelaile", latest.chelaile)
                        }
                        current = latest
                    }
                }
            }
        }
    }

    private companion object { const val REFRESH = 15 * 60_000L }
}

/** In particular, don't keep waiting for a map verification after the user has switched services. */
internal suspend fun <T> StateFlow<RouteSource>.whileOfficial(block: suspend () -> T): T = coroutineScope {
    if (value != RouteSource.OFFICIAL) throw StopBaidu()
    val owner = this
    val changes = launch(start = CoroutineStart.UNDISPATCHED) {
        first { it != RouteSource.OFFICIAL }
        owner.coroutineContext[kotlinx.coroutines.Job]?.cancel(StopBaidu())
    }
    try {
        block()
    } finally {
        changes.cancel()
    }
}
