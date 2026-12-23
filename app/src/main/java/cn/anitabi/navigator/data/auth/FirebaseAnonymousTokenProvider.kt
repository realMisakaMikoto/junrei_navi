package cn.anitabi.navigator.data.auth

import cn.anitabi.navigator.data.network.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Knows what a server has to be shown before it lets a request in. */
fun interface IdTokenProvider {
    suspend fun idToken(): String

    /**
     * What to show after the server turned down [refused], or null when there is nothing else: an
     * access code is the same however often it is asked for.
     */
    suspend fun tokenAfter(refused: String): String? = null
}

/** Signs this phone in without a name, as the official route service asks for, and keeps it signed in. */
class FirebaseAnonymousTokenProvider internal constructor(
    private val account: AnonymousAccount,
) : IdTokenProvider {
    constructor() : this(FirebaseAnonymousAccount())

    /** One request at a time, so that two that find the account gone do not make two new ones. */
    private val mutex = Mutex()
    private var isSwitchedOff = false

    override suspend fun idToken(): String = oneAtATime { currentToken() }

    /**
     * Firebase goes by this phone's clock. Once that was set back, it gives out a token as valid
     * that the server has long given up on, for as long as the clock was set back.
     */
    override suspend fun tokenAfter(refused: String): String = oneAtATime {
        // Somebody who was turned down with the same token may have renewed it in the meantime.
        currentToken().takeIf { it != refused } ?: currentToken(fresh = true)
    }

    private suspend fun oneAtATime(token: suspend () -> String): String = try {
        mutex.withLock { token() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (exception: Exception) {
        throw ApiException.Unauthenticated(exception)
    }

    private suspend fun currentToken(fresh: Boolean = false): String {
        // Firebase signs a switched-off account out by itself. Signing in anew would undo the decision.
        if (isSwitchedOff) throw AccountSwitchedOffException()
        if (!account.isSignedIn) signIn()
        return try {
            account.token(fresh)
        } catch (switchedOff: AccountSwitchedOffException) {
            isSwitchedOff = true
            throw switchedOff
        } catch (_: AccountGoneException) {
            account.signOut()
            signIn()
            account.token()
        }
    }

    /**
     * Runs to its end also for a request that was given up: a sign-in under way cannot be called off,
     * and the next request must not start a second one beside it.
     */
    private suspend fun signIn() = withContext(NonCancellable) { account.signIn() }
}
