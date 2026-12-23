package cn.anitabi.navigator.data.auth

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the app waits for what it asked of Firebase. */
@OptIn(ExperimentalCoroutinesApi::class)
class FirebaseTaskTest {
    @Test
    fun `an answer and a failure reach the one who waits`() = runTest {
        assertEquals("token", Tasks.forResult("token").await())

        val failure = runCatching { Tasks.forException<String>(IOException("no network")).await() }.exceptionOrNull()
        assertTrue(failure.toString(), failure is IOException)
        assertEquals("no network", failure?.message)
    }

    @Test
    fun `who gives up does not wait for Firebase, and a late answer does no harm`() = runTest {
        val slow = TaskCompletionSource<String>()
        val waiting = launch { slow.task.await() }
        runCurrent()

        waiting.cancel()
        runCurrent()

        assertTrue(waiting.isCompleted)
        slow.setResult("too late")
    }
}
