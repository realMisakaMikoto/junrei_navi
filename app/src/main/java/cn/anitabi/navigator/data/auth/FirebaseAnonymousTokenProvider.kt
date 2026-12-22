package cn.anitabi.navigator.data.auth

import cn.anitabi.navigator.data.network.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun interface IdTokenProvider {
    suspend fun idToken(): String
}

/** Signs this phone in without a name, as the official route service asks for, and keeps it signed in. */
class FirebaseAnonymousTokenProvider internal constructor(
    private val account: AnonymousAccount,
) : IdTokenProvider {
    constructor() : this(FirebaseAnonymousAccount())

    /** One request at a time, so that two that find the account gone do not make two new ones. */
    private val mutex = Mutex()
    private var isSwitchedOff = false

    override suspend fun idToken(): String = try {
        mutex.withLock { currentToken() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (exception: Exception) {
        throw ApiException.Unauthenticated(exception)
    }

    private suspend fun currentToken(): String {
        // Firebase signs a switched-off account out by itself. Signing in anew would undo the decision.
        if (isSwitchedOff) throw AccountSwitchedOffException()
        if (!account.isSignedIn) account.signIn()
        return try {
            account.token()
        } catch (switchedOff: AccountSwitchedOffException) {
            isSwitchedOff = true
            throw switchedOff
        } catch (_: AccountGoneException) {
            account.signOut()
            account.signIn()
            account.token()
        }
    }
}
