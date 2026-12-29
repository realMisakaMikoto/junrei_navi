package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.data.network.web.MapFailure
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val BAIDU_HOST = "map.baidu.com"

/** This value is scoped to the coroutine that started the lookup. It is never persisted. */
internal class BaiduTask(val page: HttpUrl) {
    companion object {
        fun place(term: String) = BaiduTask(
            "https://api.map.baidu.com/place/search".toHttpUrl().newBuilder()
                .addQueryParameter("query", term)
                .addQueryParameter("region", "全国")
                .addQueryParameter("output", "html")
                .addQueryParameter("src", "webapp.anitabi.navigator")
                .build(),
        )
    }
}

internal sealed interface CheckDecision {
    class PlaceList(val rows: String) : CheckDecision
    data object Cancel : CheckDecision
}

internal class StopBaidu : CancellationException("The map request was cancelled")

internal class PendingCheck(
    val task: BaiduTask,
    val resumeUrl: HttpUrl?,
    private val valid: () -> Boolean = { true },
) {
    private val decision = CompletableDeferred<CheckDecision>()
    private val started = AtomicBoolean()

    fun startOnce(): Boolean {
        if (!valid()) {
            finish(CheckDecision.Cancel)
            return false
        }
        return decision.isActive && resumeUrl != null && started.compareAndSet(false, true)
    }
    fun finish(answer: CheckDecision): Boolean {
        if ((answer is CheckDecision.PlaceList) && !started.get()) return false
        return decision.complete(answer)
    }
    fun failPlace(kind: MapFailure.Kind) {
        decision.completeExceptionally(MapFailure(kind))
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
