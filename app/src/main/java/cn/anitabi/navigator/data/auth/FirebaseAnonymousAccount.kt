package cn.anitabi.navigator.data.auth

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Firebase's anonymous sign-in. */
internal class FirebaseAnonymousAccount(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) : AnonymousAccount {
    override val isSignedIn: Boolean
        get() = auth.currentUser?.isAnonymous == true

    override suspend fun signIn() {
        if (auth.currentUser != null) auth.signOut()
        checkNotNull(auth.signInAnonymously().awaitResult().user) { "Firebase returned no anonymous user" }
    }

    override fun signOut() = auth.signOut()

    override suspend fun token(): String {
        val user = checkNotNull(auth.currentUser) { "Nobody is signed in to Firebase" }
        val token = try {
            user.getIdToken(false).awaitResult().token
        } catch (refused: FirebaseAuthInvalidUserException) {
            throw accountFailure(refused.errorCode, refused)
        }
        return checkNotNull(token?.takeIf(String::isNotBlank)) { "Firebase returned no ID token" }
    }
}

/**
 * Waits for Firebase, also when the caller has been cancelled: a task of Firebase cannot be called off,
 * and whoever comes next must not start a second sign-in while the first is still under way.
 */
private suspend fun <T> Task<T>.awaitResult(): T = suspendCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (task.isSuccessful) {
            continuation.resume(task.result)
        } else {
            continuation.resumeWithException(
                task.exception ?: IllegalStateException("Firebase task failed"),
            )
        }
    }
}
