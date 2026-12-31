package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.data.network.ApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class BaiduSdkSessionTest {
    private val route = BaiduUse.ROUTE
    private val street = BaiduUse.STREET
    private class Fake : BaiduInitializer {
        var calls = 0
        var withdrawals = 0
        var result: Int? = 0
        var barrier: CompletableDeferred<Int>? = null
        val started = CompletableDeferred<Unit>()
        override suspend fun authenticate(): Int? {
            calls++
            started.complete(Unit)
            return barrier?.await() ?: result
        }
        override fun revoke() { withdrawals++ }
    }

    @Test fun eitherOrderAndConcurrentStartsShareOneInitializationUntilTheLastWithdrawal() = runTest {
        for (first in BaiduUse.entries) {
            val other = BaiduUse.entries.first { it != first }
            val fake = Fake()
            val barrier = CompletableDeferred<Int>()
            fake.barrier = barrier
            val sdk = BaiduSdkSession(fake) { true }
            val a = async { sdk.use(first) { 10 } }
            fake.started.await()
            val b = async { sdk.use(other) { 20 } }
            barrier.complete(0)
            assertEquals(10, a.await())
            assertEquals(20, b.await())
            sdk.withdraw(first)
            sdk.withdraw(first)
            assertEquals(0, fake.withdrawals)
            assertEquals(0, sdk.use(other) { it })
            assertEquals(1, fake.calls)
            sdk.withdraw(other)
            assertEquals(1, fake.withdrawals)
            sdk.use(first) {}
            assertEquals(2, fake.calls)
        }
    }

    @Test fun deniedPurposeNeverStartsAndCannotInheritAnExistingGrantOrSoftSearchResult() = runTest {
        val fake = Fake()
        var map = false
        val sdk = BaiduSdkSession(fake) { it == route || map }
        suspend fun failure() = (runCatching { sdk.use(street) { error("unauthorized view") } }
            .exceptionOrNull() as ApiException.BaiduUnavailable).reason
        assertEquals(BaiduProblem.CONSENT, failure())
        assertEquals(0, fake.calls)
        fake.result = null
        sdk.use(route) { sdk.searchSucceeded() }
        sdk.use(route) {}
        assertEquals(1, fake.calls)
        assertEquals(BaiduProblem.CONSENT, failure())
        map = true
        assertEquals(BaiduProblem.AUTH, failure())
        fake.result = 240
        assertEquals(BaiduProblem.AUTH, failure())
        fake.result = 0
        sdk.use(street) {}
        assertEquals(4, fake.calls)
        sdk.invalidateAuth()
        fake.result = 101
        assertTrue(runCatching { sdk.use(route) {} }.exceptionOrNull() is ApiException.BaiduUnavailable)
        fake.result = 0
        sdk.use(route) {}
        assertEquals(6, fake.calls)
    }

    @Test fun withdrawalDuringAuthenticationRetiresTheExactAttemptEvenIfGrantedAgain() = runTest {
        val fake = Fake()
        val old = CompletableDeferred<Int>()
        fake.barrier = old
        val sdk = BaiduSdkSession(fake) { true }
        var opened = 0
        val work = async { runCatching { sdk.use(street) { opened++ } } }
        fake.started.await()
        sdk.withdraw(street)
        fake.barrier = null
        sdk.use(street) { opened++ }
        old.complete(0)
        assertEquals(BaiduProblem.CONSENT, (work.await().exceptionOrNull() as ApiException.BaiduUnavailable).reason)
        assertEquals(1, opened)
        assertEquals(2, fake.calls)
    }

    @Test fun revokingMapCancelsOnlyItsOwnWorkAndLocationIsNotAnSdkInitializerUse() = runTest {
        val fake = Fake()
        val sdk = BaiduSdkSession(fake) { true }
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        sdk.use(route) {}
        val map = async {
            runCatching {
                sdk.use(street) {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped.complete(Unit) }
                }
            }
        }
        started.await()
        sdk.withdraw(street)
        assertTrue(map.await().isFailure)
        assertTrue(stopped.isCompleted)
        assertEquals(0, fake.withdrawals)
        sdk.use(route) {}
        assertEquals(1, fake.calls)
        sdk.withdraw(route)
        assertEquals(1, fake.withdrawals)
        assertEquals(setOf("ROUTE", "STREET"), BaiduUse.entries.map { it.name }.toSet())
    }

    @Test fun anOldRouteGrantAndRefusalDoNotDecideTheNewPurpose() = runTest {
        val known = BaiduPurposeConsent(true, { true }, {})
        var saves = 0
        var revoked = 0
        val map = BaiduPurposeConsent(null, { saves++; true }, { revoked++ })
        assertNull(map.agreed.value)
        assertTrue(map.change(false))
        map.canAsk = true
        assertTrue(runCatching { map.authorized {} }.isFailure)
        assertNull(map.pending.value)
        assertTrue(map.change(true))
        map.authorized {}
        assertTrue(map.change(false))
        assertEquals(1, revoked)
        assertEquals(3, saves)
        assertEquals(true, known.agreed.value)
    }
}
