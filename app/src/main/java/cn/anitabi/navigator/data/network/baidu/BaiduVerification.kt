package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import cn.anitabi.navigator.data.network.web.timedOut
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** The navigation service owns the lifetime of a reroute, even while a map page is open. */
internal class RerouteCheck(private val valid: () -> Boolean) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<RerouteCheck>
    @Volatile private var waitingForUser = false

    fun pause() { waitingForUser = true }
    fun stillCurrent(): Boolean = !waitingForUser || valid()
}

/** This value is scoped to the coroutine that started the lookup. It is never persisted. */
internal class BaiduTask(val page: HttpUrl, val route: Boolean, val navigation: Boolean = false) {
    companion object {
        fun place(term: String) = BaiduTask(
            "https://api.map.baidu.com/place/search".toHttpUrl().newBuilder()
                .addQueryParameter("query", term)
                .addQueryParameter("region", "全国")
                .addQueryParameter("output", "html")
                .addQueryParameter("src", "webapp.anitabi.navigator")
                .build(), false,
        )

        fun route(mode: TravelMode, from: GeoPoint, to: GeoPoint, navigation: Boolean = false): BaiduTask {
            val kind = when (mode) {
                TravelMode.TRANSIT -> "transit"
                TravelMode.DRIVE -> "driving"
                TravelMode.WALK -> "walking"
                // The public direction page does not offer a cycling parameter.
                TravelMode.BIKE -> return BaiduTask("https://map.baidu.com/".toHttpUrl(), true, navigation)
            }
            val page = "https://api.map.baidu.com/direction".toHttpUrl().newBuilder()
                .addQueryParameter("origin", "${from.latitude},${from.longitude}")
                .addQueryParameter("destination", "${to.latitude},${to.longitude}")
                .addQueryParameter("mode", kind).addQueryParameter("output", "html")
                .addQueryParameter("coord_type", "wgs84").addQueryParameter("src", "webapp.anitabi.navigator")
                .build()
            return BaiduTask(page, true, navigation)
        }
    }
}

internal sealed interface CheckDecision {
    class Answer(val body: String) : CheckDecision
    class PlaceList(val rows: String) : CheckDecision
    data object UseAmap : CheckDecision
    data object Cancel : CheckDecision
    data object CouldNotResume : CheckDecision
}

internal class StopBaidu : CancellationException("The map request was cancelled")
internal class ChoseAmap : Exception("The user chose AMap")

internal class PendingCheck(
    val task: BaiduTask,
    val resumeUrl: HttpUrl?,
    private val valid: () -> Boolean = { true },
) {
    private val decision = CompletableDeferred<CheckDecision>()
    private val started = AtomicBoolean()

    fun cancelIfNavigationChanged() {
        if (task.navigation && !valid()) finish(CheckDecision.Cancel)
    }

    fun startOnce(): Boolean {
        if (!valid()) {
            finish(CheckDecision.Cancel)
            return false
        }
        return decision.isActive && resumeUrl != null && started.compareAndSet(false, true)
    }
    fun finish(answer: CheckDecision): Boolean {
        if ((answer is CheckDecision.Answer || answer is CheckDecision.PlaceList) && !started.get()) return false
        if (answer is CheckDecision.PlaceList && task.route || answer is CheckDecision.Answer && !task.route) return false
        if (answer === CheckDecision.UseAmap && !task.route) return false
        return decision.complete(answer)
    }
    fun failPlace(kind: MapFailure.Kind) {
        if (!task.route) decision.completeExceptionally(MapFailure(kind))
    }
    suspend fun await() = decision.await()
    fun close() = decision.cancel()
}

/** One visible prompt at a time. Each caller keeps its own completion and may disappear at any point. */
internal class BaiduVerification {
    private val display = Mutex()
    private val current = MutableStateFlow<PendingCheck?>(null)
    val pending = current.asStateFlow()

    suspend fun ask(task: BaiduTask, resumeUrl: HttpUrl?, valid: () -> Boolean = { true }): CheckDecision = display.withLock {
        currentCoroutineContext().ensureActive()
        if (!valid()) throw StopBaidu()
        val prompt = PendingCheck(task, resumeUrl, valid)
        current.value = prompt
        try {
            prompt.await()
        } finally {
            current.compareAndSet(prompt, null)
            prompt.close()
        }
    }
}

private const val LINE_DETAILS_MILLIS = 2_500L
private const val RETRY_DELAY_MILLIS = 400L
private const val MIN_RETRY_MILLIS = 1_000L

/** The network budget is charged for work, never for the time a person takes on the map page. */
internal class BaiduSession(
    private val task: BaiduTask,
    private val transport: MapTransport,
    private val limit: MapLimit,
    private val verification: BaiduVerification,
    val active: () -> Boolean,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val promptLock = Mutex()
    private val retried = AtomicBoolean()
    @Volatile private var alreadyPrompted = false
    private var lineDeadline: Long? = null
    private val started = clock()
    @Volatile private var waitingSince: Long? = null
    @Volatile private var waitMillis = 0L

    fun elapsed(): Long = ((waitingSince ?: clock()) - started - waitMillis).coerceAtLeast(0)
    var budget = 12_000L
    fun remaining(): Long = budget - elapsed()

    fun checkActive() {
        if (!active()) throw StopBaidu()
    }

    suspend fun get(url: HttpUrl): BaiduAnswer {
        // Timetables and intermediate stops share one small allowance, within the transit budget.
        // Keep the human verification wait outside both deadlines.
        if (url.queryParameter("qt") == "bsl") {
            val end = lineDeadline ?: minOf(budget, elapsed() + LINE_DETAILS_MILLIS).also { lineDeadline = it }
            return request(url, end)
        }
        try {
            return request(url, budget)
        } catch (failure: MapFailure) {
            // At most one extra start across all required requests, including concurrent road legs.
            if (failure.kind != MapFailure.Kind.UNAVAILABLE || !failure.transientConnection || alreadyPrompted ||
                remaining() < RETRY_DELAY_MILLIS + MIN_RETRY_MILLIS ||
                !retried.compareAndSet(false, true)
            ) throw failure
            delay(RETRY_DELAY_MILLIS)
            if (alreadyPrompted) throw failure
        }
        return request(url, budget)
    }

    private suspend fun request(url: HttpUrl, deadline: Long): BaiduAnswer {
        currentCoroutineContext().ensureActive()
        checkActive()
        val timeout = deadline - elapsed()
        if (timeout <= 0) timedOut()
        try {
            return limit.run(timeout) {
                checkActive()
                baiduAnswer(transport.get(url))
            }
        } catch (failure: MapFailure) {
            if (failure.kind != MapFailure.Kind.CHECK) throw failure
        }
        currentCoroutineContext()[RerouteCheck]?.pause()
        return promptLock.withLock {
            currentCoroutineContext().ensureActive()
            checkActive()
            val start = clock()
            waitingSince = start
            try {
                if (alreadyPrompted) return@withLock cannotResume()
                alreadyPrompted = true
                val response = ask(url)
                checkActive()
                if (response != null) {
                    try {
                        return@withLock baiduAnswer(response)
                    } catch (error: MapFailure) {
                        if (error.kind == MapFailure.Kind.NO_ROUTE) throw error
                    }
                }
                cannotResume()
            } finally {
                waitMillis += (clock() - start).coerceAtLeast(0)
                waitingSince = null
            }
        }
    }

    private suspend fun ask(url: HttpUrl?): String? {
        val decision = verification.ask(task, url, active)
        currentCoroutineContext().ensureActive()
        return when (decision) {
            is CheckDecision.Answer -> decision.body
            is CheckDecision.PlaceList -> throw StopBaidu()
            CheckDecision.Cancel -> throw StopBaidu()
            CheckDecision.UseAmap -> throw ChoseAmap()
            CheckDecision.CouldNotResume -> null
        }
    }

    private suspend fun cannotResume(): Nothing {
        if (task.route) ask(null)
        throw StopBaidu()
    }
}
