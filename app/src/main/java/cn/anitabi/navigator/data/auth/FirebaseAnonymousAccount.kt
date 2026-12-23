package cn.anitabi.navigator.data.auth

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Firebase's anonymous sign-in. */
internal class FirebaseAnonymousAccount(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) : AnonymousAccount {
    override val isSignedIn: Boolean
        get() = auth.currentUser?.isAnonymous == true

    override suspend fun signIn() {
        if (auth.currentUser != null) auth.signOut()
        checkNotNull(auth.signInAnonymously().await().user) { "Firebase returned no anonymous user" }
    }

    override fun signOut() = auth.signOut()

    override suspend fun token(fresh: Boolean): String {
        val user = checkNotNull(auth.currentUser) { "Nobody is signed in to Firebase" }
        val token = try {
            user.getIdToken(fresh).await().token
        } catch (refused: FirebaseAuthInvalidUserException) {
            throw accountFailure(refused.errorCode, refused)
        }
        return checkNotNull(token?.takeIf(String::isNotBlank)) { "Firebase returned no ID token" }
    }
}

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
