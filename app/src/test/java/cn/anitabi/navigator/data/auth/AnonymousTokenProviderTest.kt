package cn.anitabi.navigator.data.auth

import cn.anitabi.navigator.data.network.ApiException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnonymousTokenProviderTest {
    @Test
    fun `the first request signs in and later ones use the same account`() = runTest {
        val account = FakeAccount(signedIn = false)
        val provider = FirebaseAnonymousTokenProvider(account)

        assertEquals(listOf("token-1", "token-1"), List(2) { provider.idToken() })
        assertEquals(1, account.signIns)
    }

    @Test
    fun `an account that no longer exists is replaced once and the request goes on`() = runTest {
        val account = FakeAccount(refusals = mapOf(0 to AccountGoneException()))
        val provider = FirebaseAnonymousTokenProvider(account)

        assertEquals("token-1", provider.idToken())
        assertEquals(1, account.signIns)
        assertEquals(1, account.signOuts)
    }

    @Test
    fun `two requests at once that find the account gone share the new one`() = runTest {
        val account = FakeAccount(refusals = mapOf(0 to AccountGoneException()), pauses = true)
        val provider = FirebaseAnonymousTokenProvider(account)

        val tokens = listOf(async { provider.idToken() }, async { provider.idToken() }).awaitAll()

        assertEquals(listOf("token-1", "token-1"), tokens)
        assertEquals(1, account.signIns)
    }

    @Test
    fun `an account that was switched off is not replaced, not even at the next request`() = runTest {
        val account = FakeAccount(refusals = mapOf(0 to AccountSwitchedOffException()))
        val provider = FirebaseAnonymousTokenProvider(account)

        repeat(2) {
            assertTrue(runCatching { provider.idToken() }.exceptionOrNull() is ApiException.Unauthenticated)
            // This is what Firebase does by itself with an account that was switched off.
            account.signOut()
        }
        assertEquals(0, account.signIns)
    }

    @Test
    fun `any other failure is handed on and leaves the account alone`() = runTest {
        val offline = IOException("no network")
        val account = FakeAccount(refusals = mapOf(0 to offline))
        val provider = FirebaseAnonymousTokenProvider(account)

        val failure = runCatching { provider.idToken() }.exceptionOrNull()

        assertTrue(failure is ApiException.Unauthenticated)
        assertSame(offline, failure?.cause)
        assertEquals(0, account.signIns + account.signOuts)
        assertTrue(account.isSignedIn)
    }

    @Test
    fun `a new account that is refused as well is not followed by a third`() = runTest {
        val account = FakeAccount(refusals = mapOf(0 to AccountGoneException(), 1 to AccountGoneException()))
        val provider = FirebaseAnonymousTokenProvider(account)

        assertTrue(runCatching { provider.idToken() }.exceptionOrNull() is ApiException.Unauthenticated)
        assertEquals(1, account.signIns)
    }

    @Test
    fun `a request that is given up is not reported as a failed sign-in`() = runTest {
        val account = FakeAccount(pauses = true)
        val provider = FirebaseAnonymousTokenProvider(account)
        var failure: Throwable? = null

        val job = launch { failure = runCatching { provider.idToken() }.exceptionOrNull() }
        runCurrent()
        job.cancel()
        job.join()

        assertTrue(failure.toString(), failure is CancellationException)
    }

    @Test
    fun `a request that is given up while it waits for its token lets the next one through at once`() = runTest {
        val account = FakeAccount(pauses = true)
        val provider = FirebaseAnonymousTokenProvider(account)

        val givenUp = launch { provider.idToken() }
        runCurrent()
        givenUp.cancel()

        assertEquals("token-0", provider.idToken())
        assertEquals(PAUSE_MILLIS, currentTime)
    }

    @Test
    fun `a sign-in outlives the request that began it, and the next one does not start another`() = runTest {
        val account = FakeAccount(signedIn = false, pauses = true)
        val provider = FirebaseAnonymousTokenProvider(account)

        val givenUp = launch { provider.idToken() }
        runCurrent()
        givenUp.cancel()

        assertEquals("token-1", provider.idToken())
        assertEquals(1, account.signIns)
    }

    @Test
    fun `a token the server turned down is renewed once for all who were turned down with it`() = runTest {
        val account = FakeAccount(pauses = true)
        val provider = FirebaseAnonymousTokenProvider(account)
        val refused = provider.idToken()

        val renewed = List(2) { async { provider.tokenAfter(refused) } }.awaitAll()

        assertEquals(listOf("token-0-renewed-1", "token-0-renewed-1"), renewed)
        assertEquals("the next request starts with it", "token-0-renewed-1", provider.idToken())
        assertEquals(1, account.renewals)
        assertEquals(0, account.signIns + account.signOuts)
    }

    @Test
    fun `an account found gone when its token is renewed is replaced`() = runTest {
        val account = FakeAccount(refusals = mapOf(0 to AccountGoneException()), keepsToken = true)
        val provider = FirebaseAnonymousTokenProvider(account)

        assertEquals("token-1", provider.tokenAfter(provider.idToken()))
        assertEquals(1, account.signIns)
    }

    @Test
    fun `an account found switched off when its token is renewed is not replaced`() = runTest {
        val account = FakeAccount(refusals = mapOf(0 to AccountSwitchedOffException()), keepsToken = true)
        val provider = FirebaseAnonymousTokenProvider(account)
        val refused = provider.idToken()

        repeat(2) {
            assertTrue(runCatching { provider.tokenAfter(refused) }.exceptionOrNull() is ApiException.Unauthenticated)
        }
        assertEquals(0, account.signIns)
        assertEquals("nobody asks again about an account that was switched off", 1, account.renewals)
    }

    @Test
    fun `a token that cannot be renewed says why and leaves the account alone`() = runTest {
        val offline = IOException("no network")
        val account = FakeAccount(refusals = mapOf(0 to offline), keepsToken = true)
        val provider = FirebaseAnonymousTokenProvider(account)

        val failure = runCatching { provider.tokenAfter(provider.idToken()) }.exceptionOrNull()

        assertTrue(failure is ApiException.Unauthenticated)
        assertSame(offline, failure?.cause)
        assertEquals(0, account.signIns + account.signOuts)
    }

    @Test
    fun `only deleted and revoked accounts count as gone`() {
        val failure = IOException()

        assertTrue(accountFailure("ERROR_USER_NOT_FOUND", failure) is AccountGoneException)
        assertTrue(accountFailure("ERROR_USER_TOKEN_EXPIRED", failure) is AccountGoneException)
        assertTrue(accountFailure("ERROR_USER_DISABLED", failure) is AccountSwitchedOffException)
        assertSame(failure, accountFailure("ERROR_INVALID_USER_TOKEN", failure))
    }

    /**
     * Accounts are numbered from the one the test starts with; [refusals] are by that number. With
     * [keepsToken] only a fresh token asks the account, as with one that is still valid by the clock.
     */
    private class FakeAccount(
        signedIn: Boolean = true,
        private val refusals: Map<Int, Exception> = emptyMap(),
        private val pauses: Boolean = false,
        private val keepsToken: Boolean = false,
    ) : AnonymousAccount {
        private var number = 0
        var renewals = 0
            private set
        var signIns = 0
            private set
        var signOuts = 0
            private set
        override var isSignedIn = signedIn
            private set

        override suspend fun signIn() {
            signIns++
            pause()
            number++
            isSignedIn = true
        }

        override fun signOut() {
            signOuts++
            isSignedIn = false
        }

        override suspend fun token(fresh: Boolean): String {
            val asked = number
            if (fresh) renewals++
            pause()
            check(isSignedIn) { "Asked for the token of nobody" }
            if (fresh || !keepsToken) refusals[asked]?.let { throw it }
            return if (renewals == 0 || asked > 0) "token-$asked" else "token-$asked-renewed-$renewals"
        }

        private suspend fun pause() {
            if (pauses) delay(PAUSE_MILLIS)
        }
    }

    private companion object {
        const val PAUSE_MILLIS = 100L
    }
}
