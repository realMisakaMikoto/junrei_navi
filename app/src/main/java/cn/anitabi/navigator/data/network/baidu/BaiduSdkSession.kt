package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.data.network.ApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Network location has its own SDK, privacy switch and lifetime. */
internal enum class BaiduUse { ROUTE, STREET }

internal interface BaiduInitializer {
    suspend fun authenticate(): Int?
    fun revoke()
}

/** Main thread only. One shared SDKInitializer, with independently revocable uses. */
internal class BaiduSdkSession(
    private val initializer: BaiduInitializer,
    private val permitted: (BaiduUse) -> Boolean,
) {
    private val serial = Mutex()
    private val users = mutableMapOf<BaiduUse, CompletableDeferred<Unit>>()
    private var authenticated = false
    private var searchReady = false

    fun withdraw(use: BaiduUse) {
        val revoked = users.remove(use) ?: return
        revoked.complete(Unit)
        if (users.isEmpty()) {
            invalidateAuth()
            initializer.revoke()
        }
    }

    fun invalidateAuth() {
        authenticated = false
        searchReady = false
    }

    /** A search can succeed after a missing auth callback. That is not proof of map entitlement. */
    fun searchSucceeded() {
        if (BaiduUse.ROUTE in users) searchReady = true
    }

    suspend fun <T> use(use: BaiduUse, status: ((String) -> Unit)? = null, operation: suspend (Int?) -> T): T {
        fun denied(): Nothing = throw ApiException.BaiduUnavailable(BaiduProblem.CONSENT)
        if (!permitted(use)) denied()
        val revoked = users.getOrPut(use) { CompletableDeferred() }
        fun checkConsent() {
            if (users[use] !== revoked || !permitted(use)) denied()
        }
        return coroutineScope {
            val work = async {
                val code = serial.withLock {
                    checkConsent()
                    if (authenticated || use == BaiduUse.ROUTE && searchReady) return@withLock 0
                    val result = initializer.authenticate()
                    checkConsent()
                    status?.invoke("auth=$result")
                    authenticated = result == 0
                    if (!authenticated && (use == BaiduUse.STREET || result in AUTH_ERRORS)) {
                        throw ApiException.BaiduUnavailable(BaiduProblem.AUTH)
                    }
                    result
                }
                checkConsent()
                val value = operation(code)
                checkConsent()
                value
            }
            select {
                revoked.onAwait {
                    work.cancel()
                    denied()
                }
                work.onAwait { it }
            }
        }
    }

    private companion object {
        val AUTH_ERRORS = setOf(101, 102, 200, 201, 202, 203, 210, 211, 220, 230, 240)
    }
}
