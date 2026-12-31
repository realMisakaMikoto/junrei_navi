package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.data.network.ApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal typealias BaiduRouteConsent = BaiduPurposeConsent

/** One decision and cancellation signal per purpose. Neither one authorizes network location. */
internal class BaiduPurposeConsent(
    initial: Boolean?,
    private val save: (Boolean) -> Boolean,
    private val withdraw: () -> Unit,
    private val dispatcher: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
) {
    private val decision = MutableStateFlow(initial)
    val agreed = decision.asStateFlow()
    private val question = MutableStateFlow<CompletableDeferred<Boolean>?>(null)
    val pending = question.asStateFlow()
    private val promptLock = Mutex()
    private var revoked = CompletableDeferred<Unit>()
    var canAsk = false

    /** Runs on the main thread, as do the SDK calls. A refusal always takes effect immediately. */
    fun change(agree: Boolean): Boolean {
        val saved = save(agree)
        if (!agree || saved) {
            val previouslyAgreed = decision.value == true
            decision.value = agree
            if (!agree && previouslyAgreed) {
                revoked.complete(Unit)
                revoked = CompletableDeferred()
                withdraw()
            }
        }
        return saved
    }

    suspend fun <T> authorized(block: suspend () -> T): T = kotlinx.coroutines.withContext(dispatcher) {
        promptLock.withLock {
            if (decision.value == null && canAsk) {
                val result = CompletableDeferred<Boolean>()
                question.value = result
                try {
                    if (!change(result.await())) throw ApiException.BaiduUnavailable(BaiduProblem.CONSENT)
                } finally {
                    question.value = null
                }
            }
        }
        if (decision.value != true) throw ApiException.BaiduUnavailable(BaiduProblem.CONSENT)
        val stop = revoked
        coroutineScope {
            val request = async { block() }
            select {
                stop.onAwait {
                    request.cancel()
                    throw ApiException.BaiduUnavailable(BaiduProblem.CONSENT)
                }
                request.onAwait { it }
            }
        }
    }
}

internal enum class BaiduProblem { NO_KEY, CONSENT, AUTH, SDK, TIMEOUT }
