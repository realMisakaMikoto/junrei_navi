package cn.anitabi.navigator.data.auth

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendApi
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialSessionTest {
    @Test fun signedBuildsWithAPathUseTheSameOfficialSessionButOtherOriginsDoNot() {
        val official = BackendApi.PRODUCTION_BASE_URL
        assertTrue(usesOfficialOrigin(official))
        assertTrue(usesOfficialOrigin("$official:443/example/routes"))
        for (other in listOf(
            "$official.invalid", "$official:8443", "$official@invalid.test", "https://invalid.test/path",
            official.replace("https://", "http://"), official.replace("https://", "https://user@"),
            "$official?query", "$official#fragment", "bad",
        )) assertFalse(usesOfficialOrigin(other))
    }

    @Test fun validOldAccountKeepsItsIdentityUntilANetworkTimeout() = runTest {
        var calls = 0
        val sdk = object : IdTokenProvider {
            override suspend fun idToken() = "old"
            override suspend fun tokenAfter(refused: String): String {
                throw ApiException.Unauthenticated(SocketTimeoutException())
            }
        }
        val guest = OfficialSession({ null }, { true }, {
            calls++
            yield()
            SessionResponse("guest", "credential", 3600)
        })
        val access = LegacyRouteAccess(sdk, guest, { false }, { error("unexpected disable") })
        assertEquals("old", access.idToken())
        assertEquals(0, calls)
        val renewals = List(3) { async { access.tokenAfter("old") } }.awaitAll()
        assertEquals(List(3) { "guest" }, renewals)
        assertEquals("guest", access.idToken())
        assertEquals(1, calls)
    }

    @Test fun disabledIdentityCannotStartAGuestSessionEvenAfterRestart() = runTest {
        var disabled = false
        var attempts = 0
        val sdk = IdTokenProvider {
            attempts++
            throw ApiException.Unauthenticated(AccountSwitchedOffException(SocketTimeoutException()))
        }
        repeat(2) {
            val access = LegacyRouteAccess(sdk, { error("unexpected creation") }, { disabled }, { disabled = true })
            assertTrue(runCatching { access.idToken() }.exceptionOrNull() is ApiException.Unauthenticated)
        }
        assertTrue(disabled)
        assertEquals(1, attempts)
    }

    @Test fun refusalsQuotaErrorsAndCancellationsDoNotStartNewSessions() = runTest {
        for (failure in listOf(
            ApiException.Unauthenticated(), ApiException.RateLimited(), ApiException.QuotaExhausted(),
            ApiException.Unauthenticated(IOException()), CancellationException(),
        )) {
            val access = LegacyRouteAccess({ throw failure }, { error("unexpected creation") }, { false }, {})
            assertTrue(runCatching { access.idToken() }.exceptionOrNull() === failure)
        }
    }

    @Test fun aFailedCredentialWriteNeverYieldsAToken() = runTest {
        val session = OfficialSession({ null }, { false }, { SessionResponse("token", "refresh", 3600) })
        assertTrue(runCatching { session.idToken() }.exceptionOrNull() is ApiException.Unauthenticated)
    }

    @Test fun concurrentRenewalsUseOneRefreshAndKeepTheSameIdentity() = runTest {
        var stored: String? = null
        val seen = mutableListOf<String?>()
        var now = 0L
        val session = OfficialSession({ stored }, { stored = it; true }, {
            seen.add(it)
            yield()
            SessionResponse("token${seen.size}", "refresh${seen.size}", 3600)
        }, { now })
        assertEquals("token1", session.idToken())
        assertEquals("token1", session.idToken())
        assertEquals(listOf("token2", "token2"), List(2) { async { session.tokenAfter("token1") } }.awaitAll())
        now = 3600_000_000_000L
        assertEquals("token3", session.idToken())
        assertEquals(listOf(null, "refresh1", "refresh2"), seen)
    }

    @Test fun refusedRefreshDoesNotCreateAnotherAccount() = runTest {
        val session = OfficialSession({ "old" }, { error("unexpected save") }, {
            assertEquals("old", it)
            throw ApiException.Unauthenticated()
        })
        repeat(2) { assertTrue(runCatching { session.idToken() }.exceptionOrNull() is ApiException.Unauthenticated) }
    }

    @Test fun interruptedRenewalRetriesWithTheVerySameCredentialOnce() = runTest {
        val seen = mutableListOf<String?>()
        val session = OfficialSession({ "saved" }, { true }, {
            seen += it
            if (seen.size == 1) throw ApiException.Network(SocketTimeoutException())
            SessionResponse("token", "next", 3600)
        })
        assertEquals("token", session.idToken())
        assertEquals("token", session.idToken())
        assertEquals(listOf("saved", "saved"), seen)
    }

    @Test fun aLostSignupReplyCannotCreateTwoAccountsAndRenewalRetriesAreBounded() = runTest {
        for (credential in listOf(null, "saved")) {
            var attempts = 0
            val session = OfficialSession({ credential }, { error("unexpected save") }, {
                attempts++
                assertEquals(credential, it)
                throw ApiException.Network(IOException())
            })
            assertTrue(runCatching { session.idToken() }.exceptionOrNull() is ApiException.Network)
            assertEquals(if (credential == null) 1 else 2, attempts)
        }
    }

    @Test fun aServerLimitOrCancellationIsNeverRetried() = runTest {
        for (failure in listOf(ApiException.RateLimited(30_000), CancellationException())) {
            var attempts = 0
            val session = OfficialSession({ "saved" }, { error("unexpected save") }, {
                attempts++
                throw failure
            })
            assertTrue(runCatching { session.idToken() }.exceptionOrNull() === failure)
            assertEquals(1, attempts)
        }
    }
}
