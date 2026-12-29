package cn.anitabi.navigator.data.network

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import cn.anitabi.navigator.core.model.QueryPause
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.backend.ClientSources
import cn.anitabi.navigator.data.network.backend.SourcePolicy
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class ClientSourcesInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun aMissingPolicyCannotClearAnIndependentStopAndOwnServicesDoNotContactTheProject() = runBlocking {
        val preferences = context.getSharedPreferences("test_policy", Context.MODE_PRIVATE)
        preferences.edit { clear() }
        val disabled = ClientSources(false, true, false)
        var attempts = 0
        val source = MutableStateFlow(RouteSource.OWN_SERVER)
        val first = SourcePolicy(preferences, load = { attempts++; disabled })
        val job = launch { first.watch(source) }
        try {
            delay(150)
            assertEquals(0, attempts)
            source.value = RouteSource.OFFICIAL
            withTimeout(3_000) { while (first.current != disabled) delay(10) }
            assertEquals(1, attempts)
            job.cancelAndJoin()

            val second = SourcePolicy(preferences, load = { attempts++; null })
            assertEquals(disabled, second.current)
            val next = launch { second.watch(source) }
            withTimeout(3_000) { while (attempts != 2) delay(10) }
            assertEquals(disabled, second.current)
            next.cancelAndJoin()
        } finally {
            job.cancelAndJoin()
            preferences.edit { clear() }
        }
    }

    @Test fun theOnlySavedUsageIsAnAggregateCountAndCooldown() = runBlocking {
        val usage = context.getSharedPreferences("test_map_count", Context.MODE_PRIVATE)
        usage.edit { clear() }
        try {
            val first = MapLimit(2, 60, usage = usage)
            runCatching { first.run(1_000) { throw MapFailure(MapFailure.Kind.REFUSED) } }
            val next = MapLimit(2, 60, usage = usage)
            val failure = runCatching { next.run(1_000) { "unexpected" } }.exceptionOrNull()
            assertEquals(MapFailure.Kind.PAUSED, (failure as MapFailure).kind)
            assertEquals(first.pause(), next.pause())
            assertEquals(setOf("starts", "day", "until", "pauseCause"), usage.all.keys)
            usage.edit { remove("pauseCause") }
            val legacy = MapLimit(2, 60, usage = usage)
            assertEquals(next.pause()?.copy(cause = QueryPause.Cause.UNKNOWN), legacy.pause())
        } finally {
            usage.edit { clear() }
        }
    }
}
