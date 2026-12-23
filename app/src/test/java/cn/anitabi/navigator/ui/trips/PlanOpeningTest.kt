package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.ui.copy.SavedTripCopy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** From the page of a saved trip to the planner. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanOpeningTest {
    private val dispatcher = StandardTestDispatcher()
    private val opened = mutableListOf<String>()
    private var isOnTop = true
    private val opening = PlanOpening(CoroutineScope(dispatcher), isOnTop = { isOnTop }) { opened += it }

    @Test
    fun `a trip that gives no draft says so on its page, until the next try`() = runTest(dispatcher) {
        val failures = listOf<suspend () -> String?>({ error("TEST_ONLY") }, { throw IllegalArgumentException("TEST_ONLY") }, { null })
        for (prepare in failures) {
            opening.start(prepare)
            advanceUntilIdle()
            assertEquals(SavedTripCopy.CANNOT_PLAN, opening.failure)
            assertEquals(emptyList<String>(), opened)
        }

        opening.start { "draft" }
        assertNull(opening.failure)
        advanceUntilIdle()
        assertEquals(listOf("draft"), opened)
        assertNull(opening.failure)
    }

    @Test
    fun `a second tap changes nothing while the first is answered`() = runTest(dispatcher) {
        val written = CompletableDeferred<Unit>()
        opening.start { written.await(); "first" }
        runCurrent()
        opening.start { error("The first draft would be lost") }
        written.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("first"), opened)
        assertNull(opening.failure)

        opening.start { "after coming back" }
        advanceUntilIdle()
        assertEquals(listOf("first", "after coming back"), opened)
    }

    @Test
    fun `a page that gives way to another one opens nothing`() = runTest(dispatcher) {
        val written = CompletableDeferred<Unit>()
        opening.start { written.await(); "draft" }
        runCurrent()
        isOnTop = false
        written.complete(Unit)
        advanceUntilIdle()
        assertEquals("The user went back while the draft was written", emptyList<String>(), opened)

        opening.start { error("A page on its way out prepares nothing") }
        advanceUntilIdle()
        assertEquals(emptyList<String>(), opened)
        assertNull(opening.failure)
    }
}
