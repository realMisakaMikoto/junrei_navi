package cn.anitabi.navigator.data.auth

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import java.net.SocketTimeoutException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Firebase's anonymous sign-in. */
internal class FirebaseAnonymousAccount(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) : AnonymousAccount {
    override val isSignedIn: Boolean
        get() = auth.currentUser?.isAnonymous == true

    private var pending: Task<com.google.firebase.auth.AuthResult>? = null

    override suspend fun signIn() {
        // Waiters have a deadline, but never start a second SDK login while one is outstanding.
        val task = pending?.takeUnless { it.isComplete } ?: run {
            if (auth.currentUser != null) auth.signOut()
            auth.signInAnonymously().also { pending = it }
        }
        checkNotNull(task.awaitCredential(8_000L).user) { "Anonymous login unavailable" }
    }

    override fun signOut() = auth.signOut()

    override suspend fun token(fresh: Boolean): String {
        val user = checkNotNull(auth.currentUser) { "Nobody is signed in to Firebase" }
        val token = try {
            user.getIdToken(fresh).awaitCredential().token
        } catch (refused: FirebaseAuthInvalidUserException) {
            throw accountFailure(refused.errorCode, refused)
        }
        return checkNotNull(token?.takeIf(String::isNotBlank)) { "Firebase returned no ID token" }
    }
}

/** A cached SDK credential is immediately available. Put a deadline on pending network work.
 * Parent cancellation and explicit Firebase errors must propagate unchanged. */
internal suspend fun <T : Any> Task<T>.awaitCredential(timeoutMillis: Long = 2_000L): T =
    withTimeoutOrNull(timeoutMillis) { await() } ?: throw SocketTimeoutException("Anonymous login timed out")

/** Waits for Firebase. It cannot be called off, but whoever gives up need not wait for its answer. */
internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener(Executor(Runnable::run)) { task ->
        if (task.isSuccessful) {
            continuation.resume(task.result)
        } else {
            continuation.resumeWithException(task.exception ?: IllegalStateException("Firebase task failed"))
        }
    }
}
