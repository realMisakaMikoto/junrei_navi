package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.ui.copy.SavedTripCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** From the page of a saved trip to the planner. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanOpeningTest {
    private val dispatcher = StandardTestDispatcher()
    private val opened = mutableListOf<String>()
    private val opening = PlanOpening(CoroutineScope(dispatcher)) { opened += it }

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
}
