package cn.anitabi.navigator.data.auth

/**
 * The nameless account this phone has with the official route service, as far as the app needs it.
 * What to do when that account is gone can be tried out without Firebase this way.
 */
internal interface AnonymousAccount {
    val isSignedIn: Boolean

    suspend fun signIn()

    fun signOut()

    /**
     * A token of the account that is signed in. The one that is kept is good for as long as the
     * phone's clock says so, unless a [fresh] one is asked for.
     *
     * @throws AccountGoneException when the account was deleted or its sign-in revoked.
     * @throws AccountSwitchedOffException when somebody switched the account off.
     */
    suspend fun token(fresh: Boolean = false): String
}

internal class AccountGoneException(cause: Throwable? = null) : Exception("The anonymous account is gone", cause)

internal class AccountSwitchedOffException(cause: Throwable? = null) :
    Exception("The anonymous account was switched off", cause)

/**
 * What a code of Firebase's `FirebaseAuthInvalidUserException` means here. Deleted and revoked are as
 * good as signed out: accounts older than 30 days can be cleaned up without anybody's doing, and
 * nothing hangs on a nameless account. One that is disabled was disabled on purpose.
 */
internal fun accountFailure(errorCode: String, failure: Exception): Exception = when (errorCode) {
    "ERROR_USER_NOT_FOUND", "ERROR_USER_TOKEN_EXPIRED" -> AccountGoneException(failure)
    "ERROR_USER_DISABLED" -> AccountSwitchedOffException(failure)
    else -> failure
}
